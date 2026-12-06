package com.rinkynooble.shaderscompanion.fabric.verify;

import com.rinkynooble.shaderscompanion.verify.DevRun;
import com.rinkynooble.shaderscompanion.verify.MultiplayerRun;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;

/**
 * Dev runs only (src/verify, the dev mod shaderscompanionverify, never shipped): Fabric's events for the shared dev
 * checks (DevRun, MultiplayerRun); the screens and frames come from this mod's own mixins.
 */
public final class FabricDevEvents implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            DevRun.onClientTick();
            MultiplayerRun.onClientTick();
        });
    }
}
