package com.rinkynooble.shaderscompanion.client.far;

import com.rinkynooble.shaderscompanion.client.Config;
import com.rinkynooble.shaderscompanion.client.FarTextures;
import com.rinkynooble.shaderscompanion.client.Feature;
import com.rinkynooble.shaderscompanion.client.Gl;
import com.rinkynooble.shaderscompanion.client.GpuMemory;
import com.rinkynooble.shaderscompanion.client.Program;
import com.rinkynooble.shaderscompanion.client.Shaders;
import net.irisshaders.iris.shadows.ShadowRenderer;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL32C;

/**
 * The far shadow map (API.md, "Far terrain", "The far shadow map"; render thread only): the far terrain drawn depth only
 * from the light into {@code far_shadow}, while the shader pack binds it and the far terrain is drawn for the pack. The
 * light is the shader pack's own: the rotation of the shader loader's shadow model view (the sun by day, the moon by night, with
 * the pack's sun path rotation), so far shadows fall where the pack's shadow map puts the near ones.
 * <p>
 * Two square cascades side by side in one texture ({@link ShadowCascade}):
 * <ul>
 * <li>cascade 0 holds {@link #NEAR_REACH} blocks around the camera (0.56 blocks a texel at 2,048), where the far
 * terrain's voxels are 1 and 2 blocks;</li>
 * <li>cascade 1 the whole far range (4.45 blocks a texel at 4,052 blocks).</li>
 * </ul>
 * Each holds the opaque faces that look away from the light (back faces) of every node the main view's ring rule
 * draws, with no chunk terrain cut: the residency keeps the nodes inside the chunk terrain while the map is wanted, so
 * the hills around the camera shade far terrain too. Depth is clamped, not clipped: a caster beyond the depth range
 * along the light still casts (at the range's end). With back faces a receiver on a lit face is never behind a face of
 * its own block, so there is no acne, and a receiver inside a coarser voxel (a slab, snow, the chunk terrain's real
 * blocks under the far terrain's) is still lit.
 * <p>
 * At most one cascade a frame is redrawn, the one drawn longest ago of those due ({@link ShadowCascade#due}); otherwise
 * they are kept, and the info texture's matrices map this frame's player space into them. An error here takes only the
 * far shadow map away ({@link #feature}): the info texture then has none.
 */
final class FarShadow {
    static final Feature feature = new Feature("Horizon Terrain's shadows", FarShadow::release);
    /** Cascade 0's reach around the camera, in blocks (in the light's plane). */
    private static final double NEAR_REACH = 512.0;
    private static final ShadowCascade[] cascades = {new ShadowCascade(NEAR_REACH, 30), new ShadowCascade(Double.MAX_VALUE, 120)};
    /** Per cascade, since the far one draws many times as much. The face directions drawn are three at most, each with its own and its border range. */
    private static final FarCommands[] commands = {new FarCommands("the far shadow map", 1, 1, 6, 2), new FarCommands("the far shadow map", 1, 1, 6, 2)};

    private static Program program;
    private static int framebuffer;
    /** The framebuffer's depth attachment is the texture at this size (it keeps its GL name; a resize re-specifies it). */
    private static int framebufferSize;
    private static int mapSize;
    private static int mapRange;
    private static int buffersGeneration = -1;
    private static long frame;

    // Statistics, per cascade
    private static final long[] redraws = new long[2];
    private static final long[] lastNanos = {-1, -1};
    private static final long[] lastQuads = new long[2];
    private static String why = "";

    private FarShadow() {
    }

    /**
     * The frame's part, after the far terrain's own draw (in its saved GL state): nothing unless the pack binds the
     * shadow map; then redraws a cascade if one is due and returns the info texture's texels 4 to 11 for this frame, or
     * null while a cascade has nothing yet (or the light is unknown: no shadow pass has run).
     */
    static float[] frame(Vec3 at, FarCamera from, FarGpuBuffers buffers) {
        frame++;
        if (!FarTextures.shadowWanted()) {
            feature.stop("the shader pack doesn't read it");
            return null;
        }
        float[][] info = new float[1][];
        feature.run(() -> info[0] = update(at, from, buffers));
        return info[0];
    }

    private static float[] update(Vec3 at, FarCamera from, FarGpuBuffers buffers) {
        feature.link();
        for (int c = 0; c < cascades.length; c++) {
            int cascade = c;
            commands[c].poll(back -> {
                lastQuads[cascade] = FarCommands.counted(back, 0, FarCommands.QUADS);
                lastNanos[cascade] = back.nanos(0, 1);
                if (commands[cascade].cutShort(back, 0)) {
                    cascades[cascade].incomplete();
                }
            });
        }
        double[] light = light();
        if (light == null) {
            return null;
        }
        int size = Config.FAR_SHADOW_SIZE.get();
        int range = from.farRange();
        if (size != mapSize || range != mapRange || buffers.generation != buffersGeneration) {
            mapSize = size;
            mapRange = range;
            buffersGeneration = buffers.generation;
            forget();
        }
        ensureTarget(size);
        for (ShadowCascade cascade : cascades) {
            if (cascade.flipped(light)) {
                // The sun and the moon changed places: both anew, nothing shown until they are
                forget();
            }
        }
        int due = -1;
        for (int c = 0; c < cascades.length; c++) {
            String reason = cascades[c].due(light, at.x, at.y, at.z, range, size, frame, buffers.uploads);
            if (reason != null && (due < 0 || cascades[c].age(frame) > cascades[due].age(frame))) {
                due = c;
                why = reason;
            }
        }
        if (due >= 0) {
            cascades[due].place(light, at.x, at.y, at.z, range, size, frame, buffers.uploads);
            draw(due, from, buffers, size);
            redraws[due]++;
        }
        return cascades[0].valid() && cascades[1].valid() ? info(at, size) : null;
    }

    /** The shadow pass's light as rows (world to light space: x, y in the map's plane, z toward the light), or null while there is none. */
    private static double[] light() {
        Matrix4f modelView = ShadowRenderer.MODELVIEW;
        if (modelView == null) {
            why = "no shadow pass has run yet";
            return null;
        }
        double[] light = {modelView.m00(), modelView.m10(), modelView.m20(), modelView.m01(), modelView.m11(), modelView.m21(), modelView.m02(), modelView.m12(),
                modelView.m22()};
        for (int row = 0; row < 9; row += 3) {
            double length = FarCamera.distance(light[row], light[row + 1], light[row + 2]);
            if (length < 1e-6) {
                why = "the shadow pass's light is degenerate";
                return null;
            }
            for (int i = row; i < row + 3; i++) {
                light[i] /= length;
            }
        }
        return light;
    }

    private static void forget() {
        for (ShadowCascade cascade : cascades) {
            cascade.forget();
        }
    }

    /**
     * The info texture's texels 4 to 11 (API.md): (1, map size N, depth per block of cascade 0, of cascade 1); per
     * cascade three rows ({@link ShadowCascade#writeRows}); (texel size in blocks of cascade 0, of cascade 1, 0, 0).
     */
    private static float[] info(Vec3 at, int size) {
        float[] out = new float[FarTextures.SHADOW_INFO_FLOATS];
        out[0] = 1.0F;
        out[1] = size;
        for (int c = 0; c < cascades.length; c++) {
            out[2 + c] = (float) cascades[c].depthPerBlock();
            cascades[c].writeRows(out, 4 + c * 12, at.x, at.y, at.z);
            out[28 + c] = (float) cascades[c].texelBlocks(size);
        }
        return out;
    }

    /** Draws one cascade: the selection with its box and the light's back faces, then the depth-only draw into its square. */
    private static void draw(int c, FarCamera from, FarGpuBuffers buffers, int size) {
        if (program == null) {
            program = new Program("far shadow", Shaders.compile(GL20C.GL_VERTEX_SHADER, "far_shadow.vsh", FarGl.DEFINES),
                    Shaders.compile(GL20C.GL_FRAGMENT_SHADER, "far_shadow.fsh"));
        }
        FarCommands commands = FarShadow.commands[c];
        commands.ensure(1, buffers.recordCapacity);
        commands.readback.begin(1);
        commands.readback.stamp(0);
        commands.select(0, FarSelection.shadow(from, cascades[c].sides(), cascades[c].backFaces()), buffers);
        Gl.bindFramebuffer(GL30C.GL_FRAMEBUFFER, framebuffer);
        Gl.viewport(c * size, 0, size, size);
        Gl.enableScissorTest();
        Gl.scissorBox(c * size, 0, size, size);
        Gl.disableStencilTest();
        Gl.disableBlend();
        Gl.disableCull();
        Gl.depthMask(true);
        Gl.enableDepthTest();
        Gl.depthFunc(GL11C.GL_LESS);
        FarGl.depthMinusOneToOne();
        GL30C.glClearBufferfv(GL11C.GL_DEPTH, 0, new float[]{1.0F});
        program.use();
        from.set(program);
        program.setMatrix("u_LightProjection", cascades[c].matrix());
        buffers.bind();
        // Casters beyond the depth range along the light are clamped to its ends rather than clipped
        boolean clampBefore = GL11C.glIsEnabled(GL32C.GL_DEPTH_CLAMP);
        GL11C.glEnable(GL32C.GL_DEPTH_CLAMP);
        try {
            commands.draw(0, 0);
        } finally {
            if (!clampBefore) {
                GL11C.glDisable(GL32C.GL_DEPTH_CLAMP);
            }
        }
        commands.readback.stamp(1);
        commands.readCounters();
        commands.readback.end();
    }

    /** The texture at 2N x N and its depth-only framebuffer. */
    private static void ensureTarget(int size) {
        if (framebuffer != 0 && framebufferSize == size) {
            return;
        }
        GpuMemory.allocate("the distant shadows", 8L * size * size, () -> FarTextures.ensureShadowSize(size * 2, size));
        if (framebuffer == 0) {
            framebuffer = GL30C.glGenFramebuffers();
        }
        Gl.bindFramebuffer(GL30C.GL_FRAMEBUFFER, framebuffer);
        GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_DEPTH_ATTACHMENT, GL11C.GL_TEXTURE_2D, FarTextures.shadow(), 0);
        GL11C.glDrawBuffer(GL11C.GL_NONE);
        GL11C.glReadBuffer(GL11C.GL_NONE);
        int status = GL30C.glCheckFramebufferStatus(GL30C.GL_FRAMEBUFFER);
        if (status != GL30C.GL_FRAMEBUFFER_COMPLETE) {
            throw new IllegalStateException("far shadow map framebuffer incomplete: 0x" + Integer.toHexString(status));
        }
        framebufferSize = size;
        forget();
    }

    /** Frees the map, its framebuffer and buffers (the pack stopped binding it, far terrain went off, or an error). */
    private static void release() {
        if (framebuffer != 0) {
            GL30C.glDeleteFramebuffers(framebuffer);
            framebuffer = 0;
            framebufferSize = 0;
        }
        for (FarCommands each : commands) {
            each.delete();
        }
        FarTextures.ensureShadowSize(1, 1);
        forget();
    }

    /** Video memory of the map and the shadow pass's commands, in bytes. */
    static long bytes() {
        return FarTextures.shadowBytes() + commands[0].bytes() + commands[1].bytes();
    }

    /** The status line's part, or "" while the pack doesn't bind the map. */
    static String status() {
        if (feature.failing()) {
            return "; far shadow map: " + feature.off();
        }
        if (framebuffer == 0) {
            return "";
        }
        return String.format("; far shadow map %d x %d (%s), cascade 0 redrawn %d times (%s, %d quads), cascade 1 %d times (%s, %d quads), last for: %s",
                framebufferSize * 2, framebufferSize, cascades[0].valid() && cascades[1].valid() ? "in use" : "not ready", redraws[0], FarRenderer.ms(lastNanos[0]),
                lastQuads[0], redraws[1], FarRenderer.ms(lastNanos[1]), lastQuads[1], why);
    }
}
