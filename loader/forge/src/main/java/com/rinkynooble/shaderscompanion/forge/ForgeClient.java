package com.rinkynooble.shaderscompanion.forge;

import com.rinkynooble.shaderscompanion.client.ClientInit;
import com.rinkynooble.shaderscompanion.client.Clouds;
import com.rinkynooble.shaderscompanion.client.DebugOverlay;
import com.rinkynooble.shaderscompanion.client.Fluids;
import com.rinkynooble.shaderscompanion.client.Fog;
import com.rinkynooble.shaderscompanion.client.far.FarTerrain;
import net.minecraft.world.level.Level;
import net.minecraftforge.client.event.ModelEvent;
import net.minecraftforge.client.event.RegisterClientCommandsEvent;
import net.minecraftforge.client.event.RegisterGuiOverlaysEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.level.ChunkEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;

/** Forge's client events, wired to the shared client handlers ({@link ClientInit}). */
final class ForgeClient {
    private ForgeClient() {
    }

    static void init(IEventBus modBus) {
        modBus.addListener(ForgeClient::onClientSetup);
        modBus.addListener(ForgeClient::onRegisterOverlays);
        modBus.addListener(ForgeClient::onModelsBaked);
        MinecraftForge.EVENT_BUS.addListener(ForgeClient::onRegisterCommands);
        MinecraftForge.EVENT_BUS.addListener(ForgeClient::onLevelUnload);
        MinecraftForge.EVENT_BUS.addListener(ForgeClient::onChunkLoad);
        MinecraftForge.EVENT_BUS.addListener(ForgeClient::onChunkUnload);
        MinecraftForge.EVENT_BUS.addListener(ForgeClient::onClientTick);
        MinecraftForge.EVENT_BUS.addListener(FarTerrain::onRenderFog);
    }

    private static void onClientSetup(FMLClientSetupEvent event) {
        event.enqueueWork(ClientInit::clientSetup);
    }

    private static void onRegisterOverlays(RegisterGuiOverlaysEvent event) {
        event.registerAboveAll("cube_debug", DebugOverlay::render);
    }

    private static void onModelsBaked(ModelEvent.BakingCompleted event) {
        ClientInit.modelsBaked();
    }

    private static void onRegisterCommands(RegisterClientCommandsEvent event) {
        DebugOverlay.registerCommands(event.getDispatcher());
    }

    private static void onLevelUnload(LevelEvent.Unload event) {
        ClientInit.levelUnloaded(event.getLevel());
        if (event.getLevel().isClientSide()) {
            Fluids.forgetWorld();
            Clouds.forgetWorld();
            Fog.forgetWorld();
        }
    }

    private static void onChunkLoad(ChunkEvent.Load event) {
        if (event.getLevel() instanceof Level level) {
            ClientInit.chunkLoaded(level, event.getChunk());
        }
    }

    private static void onChunkUnload(ChunkEvent.Unload event) {
        if (event.getLevel() instanceof Level level) {
            ClientInit.chunkUnloaded(level, event.getChunk());
        }
    }

    private static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase == TickEvent.Phase.END) {
            ClientInit.clientTick();
            Clouds.clientTick();
            Fog.clientTick();
        }
    }
}
