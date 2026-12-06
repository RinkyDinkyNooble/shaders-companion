package com.rinkynooble.shaderscompanion.client;

import com.rinkynooble.shaderscompanion.client.far.FarRenderer;
import com.rinkynooble.shaderscompanion.client.far.FarStore;
import net.minecraft.client.Camera;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector4fc;

/**
 * What the frame hook does around the world's render each frame (GameRendererMixin, one per Minecraft line, since the
 * call it wraps changes in each): just before the world is drawn, outside Iris's world pass, it updates the lattice,
 * the rain cover and the far store, draws the far terrain's layer and the cube and mirror views; just after, it shows
 * the far terrain's debug view and collects the entities for the next frame's views. The view matrix is the camera's
 * rotation the world is drawn with; the projection (view bobbing and nausea included) and the fog colour are the
 * world's too (since 1.21.5 Minecraft keeps them only in GPU buffers). Nothing runs off OpenGL ({@link Backend}).
 */
public final class FrameHook {
    private FrameHook() {
    }

    /** Just before the world is drawn; false when the mod stays out of this frame (not on OpenGL). */
    public static boolean before(Camera camera, float partialTick, Matrix4fc view, Matrix4f projection, Vector4fc fogColor) {
        if (!Backend.openGl()) {
            return false;
        }
        ClientInit.setupIfPending();
        Frame.set(projection, fogColor);
        Lattice.update(camera);
        RainCover.update(camera);
        FarStore.frame(camera);
        FarRenderer.render(camera, new Matrix4f(view));
        CubeView.renderFrame(camera, partialTick, new Matrix4f(view));
        return true;
    }

    /** Just after the world is drawn, when {@link #before} ran. */
    public static void after(Camera camera, float partialTick) {
        FarRenderer.overlay();
        CubeView.collectEntitiesAfterFrame(camera, partialTick);
    }
}
