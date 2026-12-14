package com.rinkynooble.shaderscompanion.neoforge;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.client.ClientCommands;
import com.rinkynooble.shaderscompanion.client.ClientInit;
import com.rinkynooble.shaderscompanion.client.DebugOverlay;
import com.rinkynooble.shaderscompanion.client.hud.HudCanvas;
import com.rinkynooble.shaderscompanion.far.net.FarNet;
import com.rinkynooble.shaderscompanion.far.net.FarPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.network.event.RegisterClientPayloadHandlersEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.TagsUpdatedEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.HandlerThread;

/** NeoForge's client events, wired to the shared client handlers ({@link ClientInit}). */
final class NeoForgeClient {
    private NeoForgeClient() {
    }

    static void init(IEventBus modBus) {
        modBus.addListener((FMLClientSetupEvent event) -> event.enqueueWork(ClientInit::clientSetup));
        modBus.addListener((RegisterClientPayloadHandlersEvent event) -> event.register(FarPayload.TYPE, HandlerThread.NETWORK, NeoForgeClient::handle));
        modBus.addListener((RegisterGuiLayersEvent event) -> event.registerAboveAll(Identifier.fromNamespaceAndPath(ShadersCompanion.MOD_ID, "cube_debug"),
                (graphics, deltaTracker) -> DebugOverlay.render(new HudCanvas(graphics))));
        NeoForge.EVENT_BUS.addListener((RegisterClientCommandsEvent event) -> ClientCommands.register(event.getDispatcher(),
                (source, message) -> source.sendSuccess(() -> message, false)));
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post event) -> ClientInit.clientTick());
        NeoForge.EVENT_BUS.addListener((TagsUpdatedEvent event) -> {
            if (event.shouldUpdateStaticData()) {
                ClientInit.tagsChanged();
            }
        });
        NeoForge.EVENT_BUS.addListener((LevelEvent.Unload event) -> ClientInit.levelUnloaded(event.getLevel()));
        NeoForge.EVENT_BUS.addListener((ChunkEvent.Load event) -> {
            if (event.getLevel() instanceof Level level) {
                ClientInit.chunkLoaded(level, event.getChunk());
            }
        });
        NeoForge.EVENT_BUS.addListener((ChunkEvent.Unload event) -> {
            if (event.getLevel() instanceof Level level) {
                ClientInit.chunkUnloaded(level, event.getChunk());
            }
        });
    }

    /** The far terrain channel's client side (network thread): a column goes to the far store's worker, the rest to the main thread. */
    static void handle(FarPayload payload, IPayloadContext context) {
        if (FarNet.onNetworkThread(payload.message().getClass())) {
            FarNet.toClient(payload.message());
        } else {
            context.enqueueWork(() -> FarNet.toClient(payload.message()));
        }
    }
}
