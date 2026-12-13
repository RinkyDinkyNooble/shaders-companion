package com.rinkynooble.shaderscompanion.platform;

import com.rinkynooble.shaderscompanion.far.net.FarNet;
import net.minecraft.server.level.ServerPlayer;

/**
 * The far terrain channel's transport ({@link FarNet}): the part of {@link Platform} that each loader's Platform implements
 * as well. The transport hands what arrives to {@link FarNet#toClient} and {@link FarNet#toServer}. Either side may lack
 * the channel: a game with or without the mod can always join.
 */
public interface Network {
    Network INSTANCE = (Network) Platform.INSTANCE;

    /** Sends a message to a player (any thread). */
    void sendToPlayer(ServerPlayer player, FarNet.Message message);

    /** Sends a message to the server the client is connected to (client only; main thread). */
    void sendToServer(FarNet.Message message);

    /** Whether a player's game has the channel. */
    boolean hasChannel(ServerPlayer player);
}
