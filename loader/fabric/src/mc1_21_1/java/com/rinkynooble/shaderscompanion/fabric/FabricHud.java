package com.rinkynooble.shaderscompanion.fabric;

import com.rinkynooble.shaderscompanion.client.hud.HudCanvas;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;

/** Drawing over the game's HUD, with Fabric API's callback for Minecraft 1.21.1. */
final class FabricHud {
    private FabricHud() {
    }

    /** Calls this each frame on top of the HUD. */
    static void onTop(Consumer<HudCanvas> drawing) {
        HudRenderCallback.EVENT.register((graphics, deltaTracker) -> drawing.accept(new HudCanvas(graphics)));
    }
}
