package com.rinkynooble.shaderscompanion.neoforge.verify;

import com.rinkynooble.shaderscompanion.verify.DevRun;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.client.ClientCommandHandler;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;

/**
 * Dev runs only (never shipped): NeoForge's events for the dev check ({@link DevRun}), registered by the mod's entry
 * point when this class is there ({@code ShadersCompanionNeoForge}).
 */
public final class NeoForgeDevEvents {
    static {
        DevRun.clientCommand = ClientCommandHandler::runCommand;
    }

    private NeoForgeDevEvents() {
    }

    @SubscribeEvent
    public static void onFrameStart(RenderFrameEvent.Pre event) {
        DevRun.frame(true);
    }

    @SubscribeEvent
    public static void onFrameEnd(RenderFrameEvent.Post event) {
        DevRun.frame(false);
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        DevRun.clientTick();
    }
}
