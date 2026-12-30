package com.rinkynooble.shaderscompanion.client;

import com.rinkynooble.shaderscompanion.client.cloud.Clouds;
import com.rinkynooble.shaderscompanion.client.far.FarRenderer;
import com.rinkynooble.shaderscompanion.client.far.FarStore;
import com.rinkynooble.shaderscompanion.client.fog.Fog;
import com.rinkynooble.shaderscompanion.client.game.Frame;
import com.rinkynooble.shaderscompanion.client.gl.Backend;
import com.rinkynooble.shaderscompanion.client.heat.Heat;
import com.rinkynooble.shaderscompanion.client.lamps.Lamps;
import com.rinkynooble.shaderscompanion.client.lattice.Lattice;
import com.rinkynooble.shaderscompanion.client.liquid.Fluids;
import com.rinkynooble.shaderscompanion.client.view.CubeView;
import com.rinkynooble.shaderscompanion.client.view.DistantView;
import com.rinkynooble.shaderscompanion.client.view.LampView;
import com.rinkynooble.shaderscompanion.client.world.RainCover;
import com.rinkynooble.shaderscompanion.client.world.WorldClock;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

/**
 * What the mod does around the world's render each frame, in this order on every Minecraft version. GameRendererMixin calls
 * it, one variant per version, since the call it hooks changes in each; before that it tells {@link Frame} what the version
 * keeps of the frame. Nothing runs off OpenGL ({@link Backend}).
 */
public final class FrameHook {
    private FrameHook() {
    }

    /**
     * Just before the world is drawn, outside Iris's world pass: updates what the mod keeps of the world for shader packs,
     * then draws the far terrain's layers, the cube and mirror views and the lamps' shadow maps.
     *
     * @param view the camera's rotation, which the world is drawn with
     */
    public static void before(Camera camera, float partialTick, Matrix4fc view) {
        if (!Backend.openGl()) {
            return;
        }
        ClientInit.setupIfPending();
        Minecraft mc = Minecraft.getInstance();
        WorldClock.frame(mc.level, mc.level == null ? 0L : mc.level.getGameTime(), partialTick, mc.isPaused());
        Lattice.update(camera);
        RainCover.update(camera);
        Clouds.frame(camera, partialTick);
        Fog.frame(camera, partialTick);
        Heat.frame(camera, partialTick);
        Fluids.update(camera);
        FarStore.frame(camera);
        FarRenderer.render(camera, new Matrix4f(view));
        CubeView.renderFrame(camera, partialTick, new Matrix4f(view));
        LampView.frame(camera, partialTick, view);
    }

    /** Just after the world is drawn: shows the far terrain's debug view and collects the entities for the next frame's views and far terrain. */
    public static void after(Camera camera, float partialTick) {
        if (!Backend.openGl()) {
            return;
        }
        Lamps.afterWorld();
        FarRenderer.overlay();
        CubeView.collectEntitiesAfterFrame(camera, partialTick);
        DistantView.collectAfterFrame(camera, partialTick);
    }
}
