package com.rinkynooble.shaderscompanion.forge;

import com.rinkynooble.shaderscompanion.platform.Platform;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.loading.FMLConfig;
import net.minecraftforge.fml.loading.FMLLoader;
import net.minecraftforge.fml.loading.FMLPaths;
import net.minecraftforge.fml.loading.LoadingModList;
import net.minecraftforge.fml.loading.moddiscovery.ModFileInfo;

/** {@link Platform} on Forge (META-INF/services). */
public final class ForgePlatform implements Platform {
    @Override
    public String loaderName() {
        return "Forge";
    }

    @Override
    public Path gameDir() {
        return FMLPaths.GAMEDIR.get();
    }

    @Override
    public Path configDir() {
        return FMLPaths.CONFIGDIR.get();
    }

    /** As Forge's config system has it: fml.toml's defaultConfigPath in the game's folder. */
    @Override
    public Path defaultConfigDir() {
        return FMLPaths.GAMEDIR.get().resolve(FMLConfig.getConfigValue(FMLConfig.ConfigValue.DEFAULT_CONFIG_PATH));
    }

    @Override
    public boolean isClient() {
        return FMLLoader.getDist().isClient();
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
        return file != null && Files.exists(file.getFile().findResource(className.replace('.', '/') + ".class"));
    }

    private static ModFileInfo modFile(String modId) {
        LoadingModList mods = LoadingModList.get();
        return mods == null ? null : mods.getModFileById(modId);
    }
}
