package com.rinkynooble.shaderscompanion.compat;

import java.util.function.Predicate;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ChunkTrackingView;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/** What the shared code asks of a server and its players, in the words of Minecraft 1.21.1. */
public final class ServerCalls {
    private ServerCalls() {
    }

    public static String name(ServerPlayer player) {
        return player.getGameProfile().getName();
    }

    public static ServerLevel level(ServerPlayer player) {
        return player.serverLevel();
    }

    /** Whether a player is the one whose game the server runs in. */
    public static boolean isHost(MinecraftServer server, ServerPlayer player) {
        return server.isSingleplayerOwner(player.getGameProfile());
    }

    /** Who may use an admin's command (a command block may too). */
    public static Predicate<CommandSourceStack> gamemasters() {
        return source -> source.hasPermission(2);
    }

    /** Whether the game itself sends a chunk to a player in another with this view distance (chunks just past the view's edge counted in). */
    public static boolean inView(int chunkX, int chunkZ, int playerChunkX, int playerChunkZ, int viewDistance) {
        return ChunkTrackingView.isWithinDistance(playerChunkX, playerChunkZ, viewDistance, chunkX, chunkZ, true);
    }
}
