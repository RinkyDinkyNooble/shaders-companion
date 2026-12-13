package com.rinkynooble.shaderscompanion.fabric;

import com.rinkynooble.shaderscompanion.far.net.FarNet;
import com.rinkynooble.shaderscompanion.far.net.FarPayload;
import com.rinkynooble.shaderscompanion.platform.Network;
import com.rinkynooble.shaderscompanion.platform.Platform;
import java.nio.file.Path;
import net.fabricmc.api.EnvType;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.level.ServerPlayer;

/** {@link Platform} on Fabric and Quilt (META-INF/services), with the far terrain channel's transport ({@link Network}). */
public final class FabricPlatform implements Platform, Network {
    @Override
    public String loaderName() {
        return "Fabric";
    }

    @Override
    public Path gameDir() {
        return FabricLoader.getInstance().getGameDir();
    }

    @Override
    public Path configDir() {
        return FabricLoader.getInstance().getConfigDir();
    }

    @Override
    public boolean isClient() {
        return FabricLoader.getInstance().getEnvironmentType() == EnvType.CLIENT;
    }

    @Override
    public boolean isModLoaded(String modId) {
        return FabricLoader.getInstance().isModLoaded(modId);
    }

    @Override
    public String modVersion(String modId) {
        return FabricLoader.getInstance().getModContainer(modId).map(mod -> mod.getMetadata().getVersion().getFriendlyString()).orElse(null);
    }

    @Override
    public boolean modHasClass(String modId, String className) {
        return FabricLoader.getInstance().getModContainer(modId).flatMap(mod -> mod.findPath(className.replace('.', '/') + ".class")).isPresent();
    }

    @Override
    public void sendToPlayer(ServerPlayer player, FarNet.Message message) {
        ServerPlayNetworking.send(player, new FarPayload(message));
    }

    @Override
    public void sendToServer(FarNet.Message message) {
        ClientPlayNetworking.send(new FarPayload(message));
    }

    @Override
    public boolean hasChannel(ServerPlayer player) {
        return ServerPlayNetworking.canSend(player, FarPayload.TYPE);
    }
}
