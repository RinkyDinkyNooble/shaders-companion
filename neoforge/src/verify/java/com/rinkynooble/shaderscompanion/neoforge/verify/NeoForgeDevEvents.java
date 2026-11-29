package com.rinkynooble.shaderscompanion.neoforge.verify;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.verify.DevRun;
import com.rinkynooble.shaderscompanion.verify.MultiplayerRun;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;

/** Dev runs only (src/verify, never shipped): NeoForge's events for the shared dev checks (DevRun, MultiplayerRun). */
@EventBusSubscriber(modid = ShadersCompanion.MOD_ID, value = Dist.CLIENT)
public final class NeoForgeDevEvents {
    private NeoForgeDevEvents() {
    }

    @SubscribeEvent
    public static void onScreenOpening(ScreenEvent.Opening event) {
        DevRun.onScreenOpening(event.getNewScreen());
        net.minecraft.client.gui.screens.Screen replacement = MultiplayerRun.onScreenOpening(event.getNewScreen());
        if (replacement != null) {
            event.setNewScreen(replacement);
        }
    }

    @SubscribeEvent
    public static void onFrameStart(RenderFrameEvent.Pre event) {
        DevRun.onRenderTick(true);
    }

    @SubscribeEvent
    public static void onFrameEnd(RenderFrameEvent.Post event) {
        DevRun.onRenderTick(false);
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        DevRun.onClientTick();
        MultiplayerRun.onClientTick();
    }
}
