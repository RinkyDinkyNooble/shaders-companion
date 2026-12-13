package com.rinkynooble.shaderscompanion.fabric.verify;

import com.rinkynooble.shaderscompanion.verify.DevRun;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;

/**
 * Dev runs only (the dev mod shaderscompanionverify, never shipped): Fabric's events for the dev check ({@link DevRun});
 * the frames come from this mod's own mixin, and Fabric API runs the mod's commands when they are sent.
 */
public final class FabricDevEvents implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(client -> DevRun.clientTick());
    }
}
