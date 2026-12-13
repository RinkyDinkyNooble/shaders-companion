package com.rinkynooble.shaderscompanion.far.net;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.compat.LevelCalls;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** A {@link FarNet} message as one of Minecraft's custom payloads, which NeoForge and Fabric send. */
public record FarPayload(FarNet.Message message) implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<FarPayload> TYPE = new CustomPacketPayload.Type<>(LevelCalls.location(ShadersCompanion.MOD_ID + ":far"));
    public static final StreamCodec<FriendlyByteBuf, FarPayload> CODEC = StreamCodec.of((buf, payload) -> FarNet.write(buf, payload.message()),
            buf -> new FarPayload(FarNet.read(buf)));

    @Override
    public Type<FarPayload> type() {
        return TYPE;
    }
}
