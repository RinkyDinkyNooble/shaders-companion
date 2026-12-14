package com.rinkynooble.shaderscompanion.client.far;

import com.rinkynooble.shaderscompanion.client.gl.GpuReadback;
import com.rinkynooble.shaderscompanion.client.gl.Program;
import com.rinkynooble.shaderscompanion.client.pack.Feature;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL30C;

/**
 * The far terrain in the mod's own views (API.md, "What is drawn in the cube" and "Mirror view"; render thread only).
 * Each cube face and mirror plane drawn this frame gets the far terrain the main view's ring rule picks from the camera
 * (the views draw what is resident; they choose no levels of their own), culled to the view's frustum and, for a
 * mirror, its cut plane, with the face directions the view's eye sees ({@link #select}). {@code ViewRenderer} then draws
 * the opaque commands after the chunk terrain's opaque surfaces and the translucent ones after its water and glass
 * ({@link #draw}), where the stencil says the chunk terrain drew nothing, into the views' fields with their logarithmic
 * depth ({@code far_terrain.vsh} with VIEW, {@code far_view.fsh}). A mirror's cut plane is a clip distance; far water
 * within a voxel above a level mirror plane is cut with it (it is the mirror's own water, raised to its voxel's top).
 * <p>
 * Each view of a frame has its own slice of the draw commands ({@link FarCommands}). Every GL binding the far work
 * touches is read in {@link #beginFrame} and put back in {@link #endFrame}. An error here takes the far terrain out of
 * the views alone ({@link #feature}).
 */
public final class FarViews {
    static final Feature feature = new Feature("Horizon Terrain in reflections", FarViews::release);
    /** Most views in a frame: six cube faces and four mirror planes. */
    private static final int MAX_VIEWS = 10;
    // Per view the timestamps of the selection and of each draw, start and end
    private static final int STAMPS = 6;
    private static final int SELECTION = 0;
    private static final int OPAQUE = 2;
    private static final int TRANSLUCENT = 4;
    private static final float[] NO_CUT = {0.0F, 0.0F, 0.0F, 1.0F};
    private static final FarCommands commands = new FarCommands("the far terrain in the views", MAX_VIEWS, 2, 3, MAX_VIEWS * STAMPS);

    /** A view selected this frame: its matrix for camera-relative positions, its eye, its cut plane (null: none). */
    private record View(float[] matrix, float eyeX, float eyeY, float eyeZ, float[] cut, boolean levelPlane) {
    }

    private static Program program;
    /** The shader pack reads the cube or the mirror view (CubeView, each frame): the far store keeps the far terrain for them. */
    private static boolean viewsRead;

    // This frame
    private static boolean active;
    private static boolean drewThisFrame;
    private static FarGlState saved;
    private static FarCamera from;
    private static final View[] views = new View[MAX_VIEWS];
    private static int used;
    /** A bit for each of them that is a mirror plane's. */
    private static int mirrors;

    // Statistics of the last frame that came back
    private static long nodes;
    private static long quads;
    private static int cubeViews;
    private static int mirrorViews;
    private static long cubeNanos;
    private static long mirrorNanos;

    private FarViews() {
    }

    /** CubeView, each frame: whether the shader pack reads the cube or the mirror view. */
    public static void viewsRead(boolean read) {
        viewsRead = read;
    }

    /** Whether the shader pack read the views last frame (the far store's switch for them). */
    static boolean viewsRead() {
        return viewsRead;
    }

    /** Whether the far terrain can be drawn into this frame's views (the far store has it on for them, on the GPU). */
    public static boolean wanted() {
        return !feature.failing() && FarTerrain.viewsDraw();
    }

    /** How far the far terrain reaches from the camera (blocks) while {@link #wanted}, 0 otherwise. */
    public static int range() {
        return wanted() ? FarTerrain.frameView().farRange() : 0;
    }

    /**
     * Starts the views' far terrain for a frame of at most {@code maxViews} views, after the views' own GL state is
     * saved: reads back finished frames, makes room, saves the GL state the far work touches. False when the far terrain
     * isn't drawn into the views this frame; then {@link #select} returns -1.
     */
    public static boolean beginFrame(int maxViews) {
        active = false;
        drewThisFrame = false;
        used = 0;
        mirrors = 0;
        if (!wanted() || maxViews <= 0) {
            return false;
        }
        from = FarTerrain.frameView();
        saved = FarGlState.capture();
        active = feature.run(() -> {
            feature.link();
            if (program == null) {
                program = FarTerrainProgram.compile("#define VIEW\n", "far_view.fsh", "");
            }
            commands.poll(FarViews::read);
            commands.ensure(maxViews, FarRenderer.buffers().recordCapacity);
            commands.readback.begin(0);
        });
        if (!active) {
            restore();
        }
        return active;
    }

    /**
     * Selects the far terrain for one view; returns its slice for {@link #draw}, or -1 when none.
     *
     * @param cull       the matrix the view is culled by, for camera-relative positions (a mirror's: its drawn part)
     * @param drawMatrix the view's matrix for camera-relative positions
     * @param eyeX       the view's eye (its origin) relative to the camera
     * @param cut        a mirror's cut plane for camera-relative positions (drawn where dot(xyz, p) + w >= 0), or null
     * @param levelPlane the cut plane is level (water or a glass floor): far water up to a voxel above it is cut too
     * @param mirror     a mirror plane's view (for the statistics; a cube face otherwise)
     */
    public static int select(Matrix4f cull, Matrix4f drawMatrix, float eyeX, float eyeY, float eyeZ, float[] cut, boolean levelPlane, boolean mirror) {
        if (!active || used >= commands.slices()) {
            return -1;
        }
        int slice = used;
        boolean selected = feature.run(() -> {
            views[slice] = new View(drawMatrix.get(new float[16]), eyeX, eyeY, eyeZ, cut == null ? null : cut.clone(), levelPlane);
            stamp(slice, SELECTION);
            commands.select(slice, FarSelection.view(from, cull, cut, eyeX, eyeY, eyeZ), FarRenderer.buffers());
            stamp(slice, SELECTION + 1);
        });
        if (!selected) {
            return -1;
        }
        used++;
        mirrors |= mirror ? 1 << slice : 0;
        return slice;
    }

    private static void stamp(int slice, int which) {
        commands.readback.stamp(slice * STAMPS + which);
    }

    /**
     * Draws a view's far terrain, its opaque or its translucent commands, into the bound view target with the view's
     * stencil and depth state as set (the views' program state, vertex array and storage bindings are the caller's to
     * set again).
     *
     * @param logDepth 1 / log2(far / near) of the views' depth
     * @param near     the views' near plane
     */
    public static void draw(int slice, boolean translucent, float logDepth, float near) {
        if (active && slice >= 0 && slice < used) {
            feature.run(() -> drawView(slice, translucent, logDepth, near));
        }
    }

    private static void drawView(int slice, boolean translucent, float logDepth, float near) {
        View view = views[slice];
        stamp(slice, translucent ? TRANSLUCENT : OPAQUE);
        FarTerrainProgram.use(program, from, FarRenderer.buffers(), FarRenderer.seaLevel());
        program.setMatrix("u_ViewProjection", view.matrix);
        program.set("u_Translucent", translucent ? 1 : 0);
        program.setVectors("u_ClipPlane", view.cut != null ? view.cut : NO_CUT);
        program.set("u_WaterCut", view.cut != null && view.levelPlane ? 1.0F : 0.0F);
        program.set("u_Origin", view.eyeX, view.eyeY, view.eyeZ);
        program.set("u_LogDepth", logDepth);
        program.set("u_Near", near);
        if (view.cut != null) {
            GL11C.glEnable(GL30C.GL_CLIP_DISTANCE0);
        }
        FarRenderer.buffers().bind();
        commands.draw(slice, translucent ? 1 : 0);
        if (view.cut != null) {
            GL11C.glDisable(GL30C.GL_CLIP_DISTANCE0);
        }
        stamp(slice, (translucent ? TRANSLUCENT : OPAQUE) + 1);
    }

    /** Ends the frame's views: the counters copied for reading back, the GL state put back. */
    public static void endFrame() {
        if (saved == null) {
            return;
        }
        if (active && feature.run(() -> {
            commands.readCounters();
            commands.readback.tag(used | mirrors << 8);
            commands.readback.end();
        })) {
            drewThisFrame = used > 0;
        }
        restore();
    }

    private static void restore() {
        saved.restore();
        saved = null;
        active = false;
    }

    /** Whether this frame's views drew far terrain (the info textures' far range). */
    public static boolean drewThisFrame() {
        return drewThisFrame;
    }

    /** A frame the GPU is done with. */
    private static void read(GpuReadback.Frame frame) {
        nodes = quads = cubeNanos = mirrorNanos = 0;
        cubeViews = mirrorViews = 0;
        for (int slice = 0; slice < (frame.tag & 0xFF); slice++) {
            nodes += FarCommands.counted(frame, slice, FarCommands.NODES);
            quads += FarCommands.counted(frame, slice, FarCommands.QUADS);
            int at = slice * STAMPS;
            long nanos = frame.nanos(at + SELECTION, at + SELECTION + 1) + frame.nanos(at + OPAQUE, at + OPAQUE + 1) + frame.nanos(at + TRANSLUCENT, at + TRANSLUCENT + 1);
            if ((frame.tag >> 8 + slice & 1) != 0) {
                mirrorViews++;
                mirrorNanos += nanos;
            } else {
                cubeViews++;
                cubeNanos += nanos;
            }
        }
    }

    /** Frees the buffers (the far terrain's GPU path went off, or an error: {@link #endFrame} still puts the GL state back). */
    private static void release() {
        active = false;
        drewThisFrame = false;
        commands.delete();
        cubeViews = mirrorViews = 0;
    }

    /** The status line's part for the views. */
    static String status() {
        if (feature.failing()) {
            return feature.off();
        }
        return String.format("%d views a frame, %d nodes and %d quads drawn; GPU %s a cube face (%d drawn), %s a mirror plane (%d drawn); %s", cubeViews + mirrorViews, nodes,
                quads, perView(cubeNanos, cubeViews), cubeViews, perView(mirrorNanos, mirrorViews), mirrorViews, commands.describe());
    }

    private static String perView(long nanos, int count) {
        return count == 0 ? "n/a" : FarRenderer.ms(nanos / count);
    }
}
