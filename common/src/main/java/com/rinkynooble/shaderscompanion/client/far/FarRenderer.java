package com.rinkynooble.shaderscompanion.client.far;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.client.game.ClientCalls;
import com.rinkynooble.shaderscompanion.client.game.Frame;
import com.rinkynooble.shaderscompanion.client.gl.Gl;
import com.rinkynooble.shaderscompanion.client.gl.GlState;
import com.rinkynooble.shaderscompanion.client.gl.GpuReadback;
import com.rinkynooble.shaderscompanion.client.gl.Program;
import com.rinkynooble.shaderscompanion.client.settings.Config;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL31C;

/**
 * Draws the far terrain on screen (render thread only) while it has a mode this frame ({@link FarTerrain#drawMode}): for
 * the shader pack, which binds its textures ({@link FarTextures}, API.md "Far terrain"), or for the debug view when the
 * pack doesn't. While the GPU path stays on for the views alone, the layers and the far shadow map are freed after
 * {@link #IDLE_FRAMES} frames not drawn.
 * <ol>
 * <li>In the frame hook before the world ({@link #render}): the selection ({@link FarCommands}, {@link FarSelection})
 * writes the frame's draw commands from the node records in {@link FarGpuBuffers}, then one indirect draw per pass and
 * kind (opaque, then water and glass; each for the nodes clear of the chunk terrain and those reaching into it or into
 * the far edge's fade) draws them with vertex pulling ({@code far_terrain.vsh}) into the two {@link FarLayers}, with
 * the main camera and this frame's projection, jittered as the pack jitters its gbuffers when it binds
 * {@code far_info}. The hardware depth is for the depth test only; the pack's depth is a colour output. Then the info
 * texture says what was drawn.</li>
 * <li>After the world ({@link #overlay}), only while the pack doesn't read the layers: the debug view
 * ({@link FarOverlay}).</li>
 * </ol>
 * Every GL binding and setting touched is read first and put back ({@link FarGlState}).
 */
public final class FarRenderer {
    /** The far layer's near plane, in blocks (reverse Z keeps its precision even from here to 30,000 blocks). */
    private static final float NEAR = 0.5F;
    /** The far edge's fade starts at this share of the far range. */
    private static final float FADE_FROM = 0.9F;
    /** Frames in a row not drawn (the GPU path on) after which the layers and the far shadow map are freed. */
    private static final int IDLE_FRAMES = 10;
    // The frame's timestamps
    private static final int SELECTION = 0;
    private static final int DRAW = 1;
    private static final int DRAWN = 2;
    private static final int OVERLAY = 3;
    private static final int OVERLAID = 4;

    /** For nodes clear of the chunk terrain and the fade, and for those with fragments to leave out; made when first drawn. */
    private static final Program[] programs = new Program[2];
    private static FarGpuBuffers buffers;
    /** What draws into the opaque layer with the far terrain (null for nothing). */
    public static LayerGuest guest;
    /** Regions: opaque, opaque with fragments to leave out, translucent, translucent with some to leave out. */
    static final FarCommands commands = new FarCommands("the far terrain", 1, 4, 6, 5);
    static final FarLayers layers = new FarLayers();

    // This frame
    private static boolean drewThisFrame;
    /** Frames in a row the hook drew nothing while the GPU's buffers were kept (see {@link #IDLE_FRAMES}). */
    private static int idleFrames;
    /** The layers were drawn for the pack, not for the debug view. */
    private static boolean drawnForPack;
    static final Matrix4f projection = new Matrix4f();
    private static FarCamera drawnFrom;
    /** The shader loader's frame counter this frame, as worked out before the world (its frameCounter uniform's value to come). */
    private static int frameCounter;

    // Statistics
    private static long jitterFrames;
    private static long jitterMismatches;
    private static long selectNanos = -1;
    private static long drawNanos = -1;
    private static long overlayNanos = -1;
    private static long nodesDrawn;
    private static long quadsDrawn;
    private static long cpuNanos;

    private FarRenderer() {
    }

    // Buffers (FarTerrain's uploads)

    /** The GPU buffers, made on first use (render thread; not while {@link FarGl#unsupported}). */
    static FarGpuBuffers buffers() {
        if (buffers == null) {
            int savedWrite = GL11C.glGetInteger(GL31C.GL_COPY_WRITE_BUFFER);
            int savedRead = GL11C.glGetInteger(GL31C.GL_COPY_READ_BUFFER);
            buffers = new FarGpuBuffers(StateColors.table());
            GL15C.glBindBuffer(GL31C.GL_COPY_WRITE_BUFFER, savedWrite);
            GL15C.glBindBuffer(GL31C.GL_COPY_READ_BUFFER, savedRead);
        }
        return buffers;
    }

    static boolean hasBuffers() {
        return buffers != null;
    }

    /** The geometry the GPU has room for, in {@link GeometryRuns} units. */
    static long room() {
        return (buffers != null ? buffers.mostGeometryBytes() : (long) Config.FAR_GPU_MB.get() << 20) / GeometryRuns.UNIT_BYTES;
    }

    /** Frees every buffer and texture (the far terrain went off). */
    static void release() {
        if (buffers != null) {
            buffers.delete();
            buffers = null;
        }
        commands.delete();
        releaseLayers();
        FarOverlay.release();
        FarViews.feature.stop("the far terrain isn't drawn");
        selectNanos = drawNanos = overlayNanos = -1;
        nodesDrawn = 0;
        quadsDrawn = 0;
        drewThisFrame = false;
        idleFrames = 0;
    }

    /**
     * Frees the far layers (FarTextures' back to 1 x 1: a pack binding them never gets the missing texture) and the far
     * shadow map, keeping the GPU's buffers for the views; the next frame drawn makes them again.
     */
    private static void releaseLayers() {
        layers.delete();
        FarTextures.release();
        FarShadow.feature.stop("the far terrain isn't drawn on screen");
    }

    /** Video memory of everything drawn into and the draw commands, in bytes. */
    private static long drawBytes() {
        return FarTextures.layerBytes() + (long) layers.width() * layers.height() * 4 + commands.bytes() + FarShadow.bytes();
    }

    // The frame

    /**
     * Draws the far terrain into the far layers (the frame hook, before the world) and writes the info texture; without a
     * mode for this frame only says in the info texture that nothing was drawn, if the pack binds it and it says
     * otherwise, and frees the layers once that has lasted {@link #IDLE_FRAMES} frames (the views keep the GPU path on).
     *
     * @param camera the main camera
     * @param view   the frame's view rotation (the pose the world is drawn with)
     */
    public static void render(Camera camera, Matrix4f view) {
        drewThisFrame = false;
        int mode = FarTerrain.drawMode();
        RenderTarget main = ClientCalls.screen();
        if (mode == FarTerrain.MODE_NONE || main.width <= 0 || main.height <= 0) {
            notDrawn();
            if (buffers != null && ++idleFrames == IDLE_FRAMES) {
                releaseLayers();
            }
            return;
        }
        idleFrames = 0;
        FarTerrain.feature.run(() -> draw(camera, view, FarTerrain.frameView(), mode, main));
    }

    private static void draw(Camera camera, Matrix4f view, FarCamera from, int mode, RenderTarget main) {
        long start = System.nanoTime();
        FarGlState saved = FarGlState.capture();
        try {
            commands.poll(FarRenderer::read);
            layers.ensure(main.width, main.height);
            commands.ensure(1, buffers.recordCapacity);
            frameCounter = ShaderLoader.frameToCome();
            int index = frameCounter % 16;
            float jitterX = 0.0F;
            float jitterY = 0.0F;
            float fadeStart = 0.0F;
            if (mode == FarTerrain.MODE_PACK) {
                // The pack's taaOffset (Sundial's R2 sequence, shaders.properties), in clip space per unit of w
                jitterX = (fract(0.5F + index * 0.7548776269F) * 2.0F - 1.0F) / main.width;
                jitterY = (fract(0.5F + index * 0.5698402524F) * 2.0F - 1.0F) / main.height;
                fadeStart = Config.FAR_EDGE_FADE.get() ? from.farRange() * FADE_FROM : 0.0F;
            }
            projection.set(Frame.projection());
            drawnFrom = from;
            drawLayers(view, from, jitterX, jitterY, fadeStart, index);
            drawnForPack = mode != FarTerrain.MODE_OVERLAY;
            if (drawnForPack) {
                // The far shadow map while the pack binds it (a cascade redrawn when due), then the info with its texels
                float[] shadow = FarShadow.frame(ClientCalls.position(camera), from, buffers);
                FarTextures.writeDrawn(frameCounter, depthNear(from), depthFar(from), from.farRange(), from.chunkRadius(), projection.m00(), projection.m11(),
                        jitterX, jitterY, layers.width(), layers.height(), shadow);
            } else {
                FarShadow.feature.stop("the shader pack doesn't draw the far terrain");
                FarTextures.writeNotDrawn();
            }
            drewThisFrame = true;
        } finally {
            saved.restore();
        }
        cpuNanos = System.nanoTime() - start;
    }

    /** The info texture says nothing was drawn this frame (written only when the pack binds it and it said otherwise). */
    static void notDrawn() {
        if (!FarTextures.notDrawnPending()) {
            return;
        }
        GlState saved = GlState.capture();
        try {
            FarTextures.writeNotDrawn();
        } finally {
            saved.restore();
        }
    }

    private static float fract(float x) {
        return x - (float) Math.floor(x);
    }

    /** The far depth's near plane N (API.md): about an eighth of the chunk terrain's radius, which far fragments never come nearer than. */
    static float depthNear(FarCamera from) {
        return Math.max(2.0F, from.chunkRadius() / 8.0F);
    }

    /** The far depth's far plane F: four times the far range, at least 1,024 blocks. */
    static float depthFar(FarCamera from) {
        return Math.max(1024.0F, from.farRange() * 4.0F);
    }

    private static void ensurePrograms() {
        if (programs[1] != null) {
            return;
        }
        long start = System.nanoTime();
        String depth = FarGl.hasClipControl() ? "" : "#define LOG_DEPTH\n";
        programs[0] = FarTerrainProgram.compile("", "far_terrain.fsh", depth);
        programs[1] = FarTerrainProgram.compile("", "far_terrain.fsh", depth + "#define CLIP\n");
        ShadersCompanion.LOGGER.info("Shaders Companion far terrain: drawing with {}; programs compiled in {} ms", FarGl.describe(), (System.nanoTime() - start) / 1_000_000);
    }

    /** Draws the layers with their buffers made and the GL state saved, as {@link #draw} sees to. */
    static void drawLayers(Matrix4f view, FarCamera from, float jitterX, float jitterY, float fadeStart, int frameIndex) {
        ensurePrograms();
        GpuReadback times = commands.readback;
        times.begin(1);
        times.stamp(SELECTION);
        commands.select(0, FarSelection.screen(from, new Matrix4f(projection).mul(view), fadeStart), buffers);
        times.stamp(DRAW);
        // The far layer's projection: the frame's with its depth row replaced (the view bobbing is affine, so the depth
        // row only needs the near plane): reverse Z, depth n / -z, or an infinite far plane for the log depth
        Matrix4f layerProjection = new Matrix4f(projection);
        if (FarGl.hasClipControl()) {
            layerProjection.m02(0.0F).m12(0.0F).m22(0.0F).m32(NEAR);
        } else {
            layerProjection.m02(projection.m03()).m12(projection.m13()).m22(projection.m23()).m32(projection.m33() - 2.0F * NEAR);
        }
        float[] matrix = layerProjection.mul(view).get(new float[16]);
        float near = depthNear(from);
        float far = depthFar(from);
        float logDepth = (float) (1.0 / (Math.log(Math.max(from.farRange() * 4.0, 1024.0) / NEAR) / Math.log(2.0)));
        for (Program program : programs) {
            FarTerrainProgram.use(program, from, buffers, seaLevel());
            program.setMatrix("u_ViewProjection", matrix);
            program.set("u_LogDepth", logDepth);
            program.set("u_Near", NEAR);
            program.set("u_Jitter", jitterX, jitterY);
            // The view's z row (gbufferModelView's third row): the protocol's depth is of this z, not the bobbed one
            program.set("u_ViewZ", view.m02(), view.m12(), view.m22(), view.m32());
            program.set("u_DepthMapping", (far + near) / (far - near), 2.0F * far * near / (far - near));
            program.set("u_FarNear", near);
            program.set("u_FadeStart", fadeStart);
            program.set("u_FarRange", (float) from.farRange());
            program.set("u_FrameIndex", frameIndex);
        }
        layers.beginOpaque();
        buffers.bind();
        for (int pass = 0; pass < 2; pass++) {
            if (pass == 1) {
                if (guest != null) {
                    guest.draw(new LayerGuest.Layers(matrix, new float[]{view.m02(), view.m12(), view.m22(), view.m32()}, jitterX, jitterY, NEAR,
                            FarGl.hasClipControl() ? 0.0F : logDepth, (far + near) / (far - near), 2.0F * far * near / (far - near), near, from.x(), from.y(), from.z(),
                            (float) from.k(), (x, y, z) -> 1 << FarRings.levelAt(from, x, y, z), from.chunkRadius(), layers.height() * projection.m11() / 2.0F));
                    // The guest leaves its own program, vertex array and culling
                    buffers.bind();
                    Gl.enableCull();
                    Gl.depthFunc(FarGl.hasClipControl() ? GL11C.GL_GREATER : GL11C.GL_LESS);
                }
                layers.beginTranslucent();
            }
            for (int variant = 0; variant < 2; variant++) {
                programs[variant].use();
                programs[variant].set("u_Translucent", pass);
                commands.draw(0, pass * 2 + variant);
            }
        }
        times.stamp(DRAWN);
        commands.readCounters();
    }

    /** The level's sea level for the far water's surface (far_terrain.vsh), vanilla's overworld one without a level. */
    static int seaLevel() {
        Minecraft mc = Minecraft.getInstance();
        return mc.level != null ? mc.level.getSeaLevel() : 63;
    }

    /** A frame the GPU is done with. */
    private static void read(GpuReadback.Frame frame) {
        nodesDrawn = FarCommands.counted(frame, 0, FarCommands.NODES);
        quadsDrawn = FarCommands.counted(frame, 0, FarCommands.QUADS);
        selectNanos = frame.nanos(SELECTION, DRAW);
        drawNanos = frame.nanos(DRAW, DRAWN);
        overlayNanos = frame.nanos(OVERLAY, OVERLAID);
    }

    /**
     * After the world, before the hand and the GUI: the debug view over the finished frame, if the far layers were drawn
     * for it this frame.
     */
    public static void overlay() {
        if (!drewThisFrame) {
            return;
        }
        drewThisFrame = false;
        if (drawnForPack) {
            // No overlay. The shader loader has counted this frame by now: the info texture's frame counter (and the jitter)
            // should be the one it used
            jitterFrames++;
            if (ShaderLoader.frame() != frameCounter) {
                jitterMismatches++;
            }
        } else {
            RenderTarget main = ClientCalls.screen();
            if (main.width == layers.width() && main.height == layers.height()) {
                FarTerrain.feature.run(() -> {
                    commands.readback.stamp(OVERLAY);
                    FarOverlay.draw(main, projection, drawnFrom);
                    commands.readback.stamp(OVERLAID);
                });
            }
        }
        commands.readback.end();
    }

    /** The status line's GPU part. */
    static String status() {
        FarGpuBuffers b = buffers;
        String jitter = jitterFrames == 0 ? "" : String.format("; the frame counter was %s's in %d of %d frames drawn for the pack", ShaderLoader.NAME,
                jitterFrames - jitterMismatches, jitterFrames);
        return String.format("%d meshes on the GPU (%.1f MB of %.0f MB%s), %d nodes drawn (%d quads), GPU: selection %s, draw %s%s; uploads %.1f MB a second%s, "
                        + "render thread %.0f us a frame for the draw; %.0f MB of video memory in all%s%s%s", b.meshesOnGpu(), b.geometryBytesUsed() / 1048576.0,
                b.geometryBytes / 1048576.0, b.dirtyCount() > 0 ? ", " + b.dirtyCount() + " waiting to upload" : "", nodesDrawn, quadsDrawn, ms(selectNanos), ms(drawNanos),
                drawnForPack ? "" : ", overlay " + ms(overlayNanos), b.lastSecondBytes / 1048576.0,
                b.waiting() > 0 ? ", " + b.waiting() + " meshes waiting for a place in the geometry buffer" : "", cpuNanos / 1.0e3,
                (b.bytesAllocated() + drawBytes()) / 1048576.0, jitter, FarOverlay.alone ? "; shown alone" : "", FarShadow.status());
    }

    static String ms(long nanos) {
        return nanos < 0 ? "n/a" : String.format("%.2f ms", nanos / 1.0e6);
    }
}
