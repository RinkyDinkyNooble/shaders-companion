package com.rinkynooble.shaderscompanion.client.far;

import com.rinkynooble.shaderscompanion.client.gl.Program;
import com.rinkynooble.shaderscompanion.client.gl.Shaders;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL43C;

/**
 * What one view of the far terrain draws, for the selection pass ({@code far_select.csh}): which nodes the rings give
 * from the camera ({@link FarRings}), which of them the view sees and from which sides.
 *
 * @param camera      the camera the levels are chosen from, for every view
 * @param chunkRadius the chunk terrain left out, in blocks (0: none)
 * @param planes      six planes for camera-relative positions, inside where {@code dot(xyz, p) + w >= 0}
 * @param fadeStart   where the far edge's fade starts, in blocks (0: no fade)
 * @param shadowDirs  for a shadow map: a bit for each face direction drawn (opaque quads only); 0 otherwise
 * @param eyeX        the view's eye relative to the camera
 * @param twoRegions  one program draws the view: opaque commands in region 0, translucent ones in region 1; otherwise
 *                    each is split into nodes drawn as they are and nodes with fragments to leave out, 4 regions
 */
record FarSelection(FarCamera camera, float chunkRadius, float[] planes, float fadeStart, int shadowDirs, float eyeX, float eyeY, float eyeZ, boolean twoRegions) {
    private static final float[] NO_PLANE = {0.0F, 0.0F, 0.0F, 1.0F};
    private static Program program;

    /** The screen: the camera's frustum. */
    static FarSelection screen(FarCamera camera, Matrix4f viewProjection, float fadeStart) {
        return new FarSelection(camera, camera.chunkRadius(), frustum(viewProjection, null), fadeStart, 0, 0.0F, 0.0F, 0.0F, false);
    }

    /** One of the mod's views: its frustum and cut plane (null for none), and its eye. */
    static FarSelection view(FarCamera camera, Matrix4f cull, float[] cut, float eyeX, float eyeY, float eyeZ) {
        return new FarSelection(camera, camera.chunkRadius(), frustum(cull, cut), 0.0F, 0, eyeX, eyeY, eyeZ, true);
    }

    /** A cascade of the far shadow map: the four planes of its box, the faces it holds, the chunk terrain's nodes too. */
    static FarSelection shadow(FarCamera camera, float[] box, int directions) {
        float[] planes = java.util.Arrays.copyOf(box, 24);
        System.arraycopy(NO_PLANE, 0, planes, 16, 4);
        System.arraycopy(NO_PLANE, 0, planes, 20, 4);
        return new FarSelection(camera, 0.0F, planes, 0.0F, directions, 0.0F, 0.0F, 0.0F, false);
    }

    /** A matrix's frustum planes but the far one, then a cut plane. */
    private static float[] frustum(Matrix4f matrix, float[] cut) {
        float[] planes = new float[24];
        Vector4f plane = new Vector4f();
        for (int i = 0; i < 5; i++) {
            matrix.frustumPlane(i, plane);
            planes[i * 4] = plane.x;
            planes[i * 4 + 1] = plane.y;
            planes[i * 4 + 2] = plane.z;
            planes[i * 4 + 3] = plane.w;
        }
        System.arraycopy(cut != null ? cut : NO_PLANE, 0, planes, 20, 4);
        return planes;
    }

    /** Puts the selection program in use with this view's uniforms; compiles it the first time. */
    void use(int records, int regionCommands) {
        if (program == null) {
            program = new Program("far select", Shaders.compile(GL43C.GL_COMPUTE_SHADER, "far_select.csh", FarGl.DEFINES));
        }
        program.use();
        camera.set(program);
        program.set("u_K", (float) camera.k());
        program.set("u_Far", (float) camera.farRange());
        program.set("u_TopLevel", camera.topLevel());
        program.set("u_ChunkRadius", chunkRadius);
        program.setVectors("u_Planes", planes);
        program.set("u_RecordCount", records);
        program.set("u_Region", regionCommands);
        program.set("u_FadeStart", fadeStart);
        program.set("u_ShadowDirs", shadowDirs);
        program.set("u_Eye", eyeX, eyeY, eyeZ);
        program.set("u_ViewRegions", twoRegions ? 1 : 0);
    }
}
