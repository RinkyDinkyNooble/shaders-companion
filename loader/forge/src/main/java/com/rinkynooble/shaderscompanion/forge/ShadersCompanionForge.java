package com.rinkynooble.shaderscompanion.forge;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.server.DistantShare;
import com.rinkynooble.shaderscompanion.server.FarShare;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TagsUpdatedEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.level.ChunkDataEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.fml.loading.FMLEnvironment;

/**
 * Forge's entry point: the far terrain and distant entities channels ({@link FarChannel}, {@link DistantChannel}), the shared start
 * ({@link ShadersCompanion#init}), and Forge's events wired to the shared handlers (the server's here, the client's in
 * {@link ForgeClient}, behind the dist check, so a dedicated server never loads a client class).
 */
@Mod(ShadersCompanion.MOD_ID)
public final class ShadersCompanionForge {
    public ShadersCompanionForge() {
        FarChannel.register();
        DistantChannel.register();
        SuperbWarfareParts.add();
        ShadersCompanion.init();
        MinecraftForge.EVENT_BUS.addListener(ShadersCompanionForge::onServerStarted);
        MinecraftForge.EVENT_BUS.addListener(ShadersCompanionForge::onServerStopping);
        MinecraftForge.EVENT_BUS.addListener(ShadersCompanionForge::onLevelUnload);
        MinecraftForge.EVENT_BUS.addListener(ShadersCompanionForge::onLogin);
        MinecraftForge.EVENT_BUS.addListener(ShadersCompanionForge::onLogout);
        MinecraftForge.EVENT_BUS.addListener(ShadersCompanionForge::onChangedDimension);
        MinecraftForge.EVENT_BUS.addListener(ShadersCompanionForge::onRespawn);
        MinecraftForge.EVENT_BUS.addListener(ShadersCompanionForge::onChunkSave);
        MinecraftForge.EVENT_BUS.addListener(ShadersCompanionForge::onServerTick);
        MinecraftForge.EVENT_BUS.addListener(ShadersCompanionForge::onCommands);
        MinecraftForge.EVENT_BUS.addListener(ShadersCompanionForge::onTags);
        if (FMLEnvironment.dist == Dist.CLIENT) {
            ForgeClient.init(FMLJavaModLoadingContext.get().getModEventBus());
        }
    }

    private static void onServerStarted(ServerStartedEvent event) {
        FarShare.more = DistantShare::status;
        FarShare.serverStarted(event.getServer());
        DistantShare.serverStarted(event.getServer());
    }

    private static void onServerStopping(ServerStoppingEvent event) {
        FarShare.serverStopping();
        DistantShare.serverStopping();
    }

    private static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level) {
            FarShare.levelUnloaded(level);
            DistantShare.levelUnloaded(level);
        }
    }

    private static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            FarShare.playerEnteredLevel(player);
            DistantShare.playerEnteredLevel(player);
        }
    }

    private static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            FarShare.playerLoggedOut(player);
            DistantShare.playerLoggedOut(player);
        }
    }

    private static void onChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            FarShare.playerEnteredLevel(player);
            DistantShare.playerEnteredLevel(player);
        }
    }

    private static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            FarShare.playerEnteredLevel(player);
            DistantShare.playerEnteredLevel(player);
        }
    }

    /** A server (dedicated or integrated) saved a chunk, on its thread. */
    private static void onChunkSave(ChunkDataEvent.Save event) {
        if (event.getLevel() instanceof ServerLevel level) {
            ShadersCompanion.chunkSaved(level, event.getChunk());
        }
    }

    private static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase == TickEvent.Phase.END) {
            ShadersCompanion.serverTick();
            DistantShare.serverTick();
        }
    }

    private static void onCommands(RegisterCommandsEvent event) {
        FarShare.registerCommands(event.getDispatcher());
    }

    private static void onTags(TagsUpdatedEvent event) {
        if (event.getUpdateCause() == TagsUpdatedEvent.UpdateCause.SERVER_DATA_LOAD) {
            DistantShare.tagsChanged();
        }
    }
}
