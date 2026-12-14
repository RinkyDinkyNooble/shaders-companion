package com.rinkynooble.shaderscompanion.fabric;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.client.hud.HudCanvas;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.resources.Identifier;

/** Drawing over the game's HUD, with Fabric API's HUD elements, in Minecraft 1.21.11 and later. */
final class FabricHud {
    private FabricHud() {
    }

    /** Calls this each frame on top of the HUD. */
    static void onTop(Consumer<HudCanvas> drawing) {
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath(ShadersCompanion.MOD_ID, "cube_debug"),
                (graphics, deltaTracker) -> drawing.accept(new HudCanvas(graphics)));
    }
}
