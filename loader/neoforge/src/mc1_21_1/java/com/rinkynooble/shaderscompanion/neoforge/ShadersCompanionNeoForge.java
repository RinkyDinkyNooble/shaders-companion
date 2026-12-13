package com.rinkynooble.shaderscompanion.neoforge;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.far.net.FarNet;
import com.rinkynooble.shaderscompanion.far.net.FarPayload;
import com.rinkynooble.shaderscompanion.server.FarShare;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.HandlerThread;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/**
 * NeoForge's entry point: the shared start ({@link ShadersCompanion#init}), the far terrain channel, and NeoForge's
 * events wired to the shared handlers (the server's here, the client's in {@link NeoForgeClient}).
 */
@Mod(ShadersCompanion.MOD_ID)
public final class ShadersCompanionNeoForge {
    public ShadersCompanionNeoForge(IEventBus modBus, Dist dist) {
        ShadersCompanion.init();
        modBus.addListener(ShadersCompanionNeoForge::registerPayloads);
        NeoForge.EVENT_BUS.addListener((ServerStartedEvent event) -> FarShare.serverStarted(event.getServer()));
        NeoForge.EVENT_BUS.addListener((ServerStoppingEvent event) -> FarShare.serverStopping());
        NeoForge.EVENT_BUS.addListener((LevelEvent.Unload event) -> {
            if (event.getLevel() instanceof ServerLevel level) {
                FarShare.levelUnloaded(level);
            }
        });
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedInEvent event) -> {
            if (event.getEntity() instanceof ServerPlayer player) {
                FarShare.playerEnteredLevel(player);
            }
        });
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedOutEvent event) -> {
            if (event.getEntity() instanceof ServerPlayer player) {
                FarShare.playerLoggedOut(player);
            }
        });
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerChangedDimensionEvent event) -> {
            if (event.getEntity() instanceof ServerPlayer player) {
                FarShare.playerEnteredLevel(player);
            }
        });
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerRespawnEvent event) -> {
            if (event.getEntity() instanceof ServerPlayer player) {
                FarShare.playerEnteredLevel(player);
            }
        });
        NeoForge.EVENT_BUS.addListener((ServerTickEvent.Post event) -> ShadersCompanion.serverTick());
        NeoForge.EVENT_BUS.addListener((RegisterCommandsEvent event) -> FarShare.registerCommands(event.getDispatcher()));
        if (dist.isClient()) {
            NeoForgeClient.init(modBus);
            devChecks();
        }
    }

    /** The dev checks' events (src/verify, in dev runs only: the shipped jar has no such class). */
    private static void devChecks() {
        try {
            NeoForge.EVENT_BUS.register(Class.forName("com.rinkynooble.shaderscompanion.neoforge.verify.NeoForgeDevEvents"));
        } catch (ClassNotFoundException e) {
            // Not a dev run
        }
    }

    /**
     * The far terrain channel, both ways, optional (a game without the mod joins as before). Handled on the network
     * thread: a column goes to the far store's worker from there, every other message is passed to the main thread.
     */
    private static void registerPayloads(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar(Integer.toString(FarNet.PROTOCOL)).executesOn(HandlerThread.NETWORK).optional();
        registrar.playBidirectional(FarPayload.TYPE, FarPayload.CODEC, ShadersCompanionNeoForge::handle);
    }

    private static void handle(FarPayload payload, IPayloadContext context) {
        if (context.flow().isClientbound()) {
            if (FarNet.onNetworkThread(payload.message().getClass())) {
                FarNet.toClient(payload.message());
            } else {
                context.enqueueWork(() -> FarNet.toClient(payload.message()));
            }
        } else if (context.player() instanceof ServerPlayer player) {
            context.enqueueWork(() -> FarNet.toServer(player, payload.message()));
        }
    }
}
