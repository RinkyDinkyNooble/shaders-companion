package com.rinkynooble.shaderscompanion.forge;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.compat.LevelCalls;
import com.rinkynooble.shaderscompanion.far.entity.DistantNet;
import com.rinkynooble.shaderscompanion.server.DistantShare;
import java.util.function.Supplier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

/** The distant entities channel ({@link DistantNet}) as Forge's own channel: it accepts any version on either side, and games without it. */
public final class DistantChannel implements DistantShare.Transport {
    private static SimpleChannel channel;

    private DistantChannel() {
    }

    /** Once, at mod construction, on both sides. */
    static void register() {
        channel = NetworkRegistry.newSimpleChannel(LevelCalls.location(ShadersCompanion.MOD_ID + ":entities"), () -> Integer.toString(DistantNet.PROTOCOL), version -> true,
                version -> true);
        for (int id = 0; id < DistantNet.KINDS.size(); id++) {
            register(id, DistantNet.KINDS.get(id));
        }
        DistantShare.init(new DistantChannel());
    }

    private static <T extends DistantNet.Message> void register(int id, DistantNet.Kind<T> kind) {
        NetworkDirection direction = kind.toServer() ? NetworkDirection.PLAY_TO_SERVER : NetworkDirection.PLAY_TO_CLIENT;
        channel.messageBuilder(kind.type(), id, direction).encoder(DistantNet.Message::write).decoder(kind.read())
                .consumerMainThread((T message, Supplier<NetworkEvent.Context> context) -> handle(message, context.get(), direction)).add();
    }

    private static void handle(DistantNet.Message message, NetworkEvent.Context context, NetworkDirection direction) {
        context.setPacketHandled(true);
        if (context.getDirection() != direction) {
            return;
        }
        if (direction == NetworkDirection.PLAY_TO_SERVER) {
            DistantShare.reply(context.getSender(), message);
        } else {
            DistantNet.toClient(message);
        }
    }

    @Override
    public void send(ServerPlayer player, DistantNet.Message message) {
        channel.send(PacketDistributor.PLAYER.with(() -> player), message);
    }

    @Override
    public boolean present(ServerPlayer player) {
        return channel.isRemotePresent(player.connection.connection);
    }

    /** From the client to the server it is on (main thread). */
    static void sendToServer(DistantNet.Message message) {
        channel.sendToServer(message);
    }
}
