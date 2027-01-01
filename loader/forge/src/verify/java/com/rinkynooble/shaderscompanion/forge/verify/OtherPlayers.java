package com.rinkynooble.shaderscompanion.forge.verify;

import com.mojang.authlib.GameProfile;
import com.rinkynooble.shaderscompanion.ShadersCompanion;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;

/**
 * Dev runs only (never shipped): other players on the run's own server, without a game of their own. The server keeps them as
 * it keeps everybody, and tells the client of them, their place and what they hold, by the packets it always sends.
 */
final class OtherPlayers {
    /** One of them, and where they have to stand: what nobody steers would fall. */
    private record Other(ServerPlayer player, double x, double y, double z, float yaw, float pitch) {
    }

    private static final Map<String, Other> others = new ConcurrentHashMap<>();

    private OtherPlayers() {
    }

    /** "name x y z yaw pitch" or "name off". */
    static void command(String[] words) {
        MinecraftServer server = Minecraft.getInstance().getSingleplayerServer();
        if (server != null) {
            server.execute(() -> run(server, words));
        }
    }

    private static void run(MinecraftServer server, String[] words) {
        String name = words[0];
        Other before = others.get(name);
        if (words[1].equals("off")) {
            if (before != null) {
                others.remove(name);
                server.getPlayerList().remove(before.player);
            }
            return;
        }
        double x = Double.parseDouble(words[1]);
        double y = Double.parseDouble(words[2]);
        double z = Double.parseDouble(words[3]);
        float yaw = Float.parseFloat(words[4]);
        float pitch = Float.parseFloat(words[5]);
        ServerPlayer player = before == null ? null : before.player;
        if (player == null) {
            player = new ServerPlayer(server, server.overworld(), new GameProfile(UUIDUtil.createOfflinePlayerUUID(name), name));
            player.moveTo(x, y, z, yaw, pitch);
            Connection connection = new Connection(PacketFlow.SERVERBOUND);
            new EmbeddedChannel(connection);
            server.getPlayerList().placeNewPlayer(connection, player);
            player.setGameMode(GameType.CREATIVE);
            ShadersCompanion.LOGGER.info("Shaders Companion dev run: {} is on the server", name);
        }
        Other other = new Other(player, x, y, z, yaw, pitch);
        others.put(name, other);
        stand(other);
    }

    /** Each server tick, in place of their connection, which has nobody at its other end. */
    static void tick() {
        for (Other other : others.values()) {
            stand(other);
            other.player.doTick();
            stand(other);
        }
    }

    private static void stand(Other other) {
        other.player.setDeltaMovement(0.0, 0.0, 0.0);
        other.player.absMoveTo(other.x, other.y, other.z, other.yaw, other.pitch);
        other.player.setYHeadRot(other.yaw);
    }
}
