package com.rinkynooble.shaderscompanion.neoforge;

import com.rinkynooble.shaderscompanion.far.net.FarNet;
import com.rinkynooble.shaderscompanion.far.net.FarPayload;
import com.rinkynooble.shaderscompanion.platform.Network;
import com.rinkynooble.shaderscompanion.platform.Platform;
import java.nio.file.Path;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.fml.loading.FMLLoader;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.fml.loading.moddiscovery.ModFileInfo;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import net.neoforged.neoforge.network.PacketDistributor;

/** {@link Platform} on NeoForge (META-INF/services), with the far terrain channel's transport ({@link Network}). */
public final class NeoForgePlatform implements Platform, Network {
    @Override
    public String loaderName() {
        return "NeoForge";
    }

    @Override
    public Path gameDir() {
        return FMLPaths.GAMEDIR.get();
    }

    @Override
    public Path configDir() {
        return FMLPaths.CONFIGDIR.get();
    }

    @Override
    public boolean isClient() {
        return FMLEnvironment.getDist().isClient();
    }

    @Override
    public boolean isModLoaded(String modId) {
        ModList mods = ModList.get();
        if (mods != null) {
            return mods.isLoaded(modId);
        }
        // Before mods are constructed (the mixin config plugin at launch)
        return modFile(modId) != null;
    }

    @Override
    public String modVersion(String modId) {
        ModFileInfo file = modFile(modId);
        return file == null ? null : file.getMods().isEmpty() ? "?" : file.getMods().get(0).getVersion().toString();
    }

    @Override
    public boolean modHasClass(String modId, String className) {
        ModFileInfo file = modFile(modId);
        return file != null && file.getFile().getContents().containsFile(className.replace('.', '/') + ".class");
    }

    private static ModFileInfo modFile(String modId) {
        FMLLoader loader = FMLLoader.getCurrentOrNull();
        LoadingModList loading = loader == null ? null : loader.getLoadingModList();
        return loading == null ? null : loading.getModFileById(modId);
    }

    @Override
    public void sendToPlayer(ServerPlayer player, FarNet.Message message) {
        PacketDistributor.sendToPlayer(player, new FarPayload(message));
    }

    @Override
    public void sendToServer(FarNet.Message message) {
        ClientPacketDistributor.sendToServer(new FarPayload(message));
    }

    @Override
    public boolean hasChannel(ServerPlayer player) {
        return player.connection.hasChannel(FarPayload.TYPE);
    }
}
