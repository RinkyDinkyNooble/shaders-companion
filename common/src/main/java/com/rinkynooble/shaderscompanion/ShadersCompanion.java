package com.rinkynooble.shaderscompanion;

import com.mojang.logging.LogUtils;
import com.rinkynooble.shaderscompanion.platform.Platform;
import com.rinkynooble.shaderscompanion.server.FarShare;
import com.rinkynooble.shaderscompanion.server.ShareConfig;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.ChunkAccess;
import org.slf4j.Logger;

/**
 * The mod's start on both sides, called by each loader's entry point (Forge's and NeoForge's mod class, Fabric's
 * initializer), and the handlers of the events both sides have. Both sides: the server's far terrain sharing (a
 * dedicated server, or a singleplayer world opened to LAN; its settings in config/shaderscompanion-common.toml); the
 * loader registers the far terrain channel. The client: everything else ({@code client.ClientInit}), behind the side
 * check, so a dedicated server never loads a client class.
 */
public final class ShadersCompanion {
    public static final String MOD_ID = "shaderscompanion";
    public static final Logger LOGGER = LogUtils.getLogger();

    private ShadersCompanion() {
    }

    public static void init() {
        ShareConfig.SPEC.load(MOD_ID + "-common.toml");
        FarShare.init();
        if (Platform.INSTANCE.isClient()) {
            com.rinkynooble.shaderscompanion.client.ClientInit.init();
        }
    }

    /**
     * A server (dedicated or integrated) saved a chunk, on its thread: the far terrain sharing offers it, and an
     * integrated server's own client's far store reads it later (its auto import).
     */
    public static void chunkSaved(ServerLevel level, ChunkAccess chunk) {
        FarShare.chunkSaved(level, chunk);
        if (Platform.INSTANCE.isClient()) {
            com.rinkynooble.shaderscompanion.client.ClientInit.chunkSaved(level, chunk);
        }
    }

    /** The end of each server tick (dedicated or integrated). */
    public static void serverTick() {
        MixinReport.flush();
        ShareConfig.SPEC.reloadIfChanged();
        FarShare.serverTick();
    }
}
