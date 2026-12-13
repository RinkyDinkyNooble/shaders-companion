package com.rinkynooble.shaderscompanion.fabric;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.far.net.FarNet;
import com.rinkynooble.shaderscompanion.far.net.FarPayload;
import com.rinkynooble.shaderscompanion.server.FarShare;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;

/**
 * Fabric's (and Quilt's) entry point on both sides: the shared start ({@link ShadersCompanion#init}), the far terrain
 * channel, and Fabric API's server events wired to the shared handlers (the client's in
 * {@link ShadersCompanionFabricClient}).
 */
public final class ShadersCompanionFabric implements ModInitializer {
    @Override
    public void onInitialize() {
        ShadersCompanion.init();
        // The far terrain channel, both ways (Fabric's channels are optional: a game without the mod joins as before).
        // Fabric runs every handler on the main thread, the column too (it only queues it for the far store's worker).
        PayloadTypeRegistry.clientboundPlay().register(FarPayload.TYPE, FarPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(FarPayload.TYPE, FarPayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(FarPayload.TYPE, (payload, context) -> FarNet.toServer(context.player(), payload.message()));

        ServerLifecycleEvents.SERVER_STARTED.register(FarShare::serverStarted);
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> FarShare.serverStopping());
        ServerLevelEvents.UNLOAD.register((server, level) -> FarShare.levelUnloaded(level));
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> FarShare.playerEnteredLevel(handler.player));
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> FarShare.playerLoggedOut(handler.player));
        ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.register((player, origin, destination) -> FarShare.playerEnteredLevel(player));
        ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> FarShare.playerEnteredLevel(newPlayer));
        ServerTickEvents.END_SERVER_TICK.register(server -> ShadersCompanion.serverTick());
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> FarShare.registerCommands(dispatcher));
    }
}
