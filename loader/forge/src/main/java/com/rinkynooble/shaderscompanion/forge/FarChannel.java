package com.rinkynooble.shaderscompanion.forge;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.compat.LevelCalls;
import com.rinkynooble.shaderscompanion.far.net.FarNet;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

/** The far terrain channel ({@link FarNet}) as Forge's own channel: it accepts any version on either side, and games without it. */
final class FarChannel {
    private static SimpleChannel channel;

    private FarChannel() {
    }

    /** Once, at mod construction, on both sides. */
    static void register() {
        channel = NetworkRegistry.newSimpleChannel(LevelCalls.location(ShadersCompanion.MOD_ID + ":far"), () -> Integer.toString(FarNet.PROTOCOL), version -> true,
                version -> true);
        for (int id = 0; id < FarNet.KINDS.size(); id++) {
            register(id, FarNet.KINDS.get(id));
        }
    }

    private static <T extends FarNet.Message> void register(int id, FarNet.Kind<T> kind) {
        NetworkDirection direction = kind.toServer() ? NetworkDirection.PLAY_TO_SERVER : NetworkDirection.PLAY_TO_CLIENT;
        BiConsumer<T, Supplier<NetworkEvent.Context>> handler = (message, context) -> handle(message, context.get(), direction);
        SimpleChannel.MessageBuilder<T> builder = channel.messageBuilder(kind.type(), id, direction).encoder(FarNet.Message::write).decoder(kind.read());
        (FarNet.onNetworkThread(kind.type()) ? builder.consumerNetworkThread(handler) : builder.consumerMainThread(handler)).add();
    }

    private static void handle(FarNet.Message message, NetworkEvent.Context context, NetworkDirection direction) {
        context.setPacketHandled(true);
        if (context.getDirection() != direction) {
            return;
        }
        if (direction == NetworkDirection.PLAY_TO_SERVER) {
            FarNet.toServer(context.getSender(), message);
        } else {
            FarNet.toClient(message);
        }
    }

    static void sendToPlayer(ServerPlayer player, FarNet.Message message) {
        channel.send(PacketDistributor.PLAYER.with(() -> player), message);
    }

    static void sendToServer(FarNet.Message message) {
        channel.sendToServer(message);
    }

    static boolean isPresent(ServerPlayer player) {
        return channel.isRemotePresent(player.connection.connection);
    }
}
