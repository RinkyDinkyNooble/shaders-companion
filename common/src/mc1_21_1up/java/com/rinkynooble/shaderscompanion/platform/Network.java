package com.rinkynooble.shaderscompanion.platform;

import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;

/**
 * The far terrain channel's transport on NeoForge and Fabric (Minecraft's custom payloads): the part of {@link Platform}
 * that each of those loaders' Platform implements as well.
 */
public interface Network {
    Network INSTANCE = (Network) Platform.INSTANCE;

    /** Sends a payload to a player (any thread). */
    void sendToPlayer(ServerPlayer player, CustomPacketPayload payload);

    /** Sends a payload to the server the client is connected to (client only; any thread). */
    void sendToServer(CustomPacketPayload payload);

    /** Whether a player's game takes this payload (the channel is optional: a game without the mod can always join). */
    boolean hasChannel(ServerPlayer player, CustomPacketPayload.Type<?> type);
}
