package com.rinkynooble.shaderscompanion.forge.verify;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.verify.DevRun;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.ClientCommandHandler;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Dev runs only (never shipped): Forge's events for the dev check ({@link DevRun}). */
@Mod.EventBusSubscriber(modid = ShadersCompanion.MOD_ID, value = Dist.CLIENT)
public final class ForgeDevEvents {
    static {
        DevRun.clientCommand = ClientCommandHandler::runCommand;
    }

    private ForgeDevEvents() {
    }

    @SubscribeEvent
    public static void onFrame(TickEvent.RenderTickEvent event) {
        DevRun.frame(event.phase == TickEvent.Phase.START);
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase == TickEvent.Phase.END) {
            DevRun.clientTick();
        }
    }
}
