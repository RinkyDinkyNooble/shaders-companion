package com.rinkynooble.shaderscompanion.client;

import com.rinkynooble.shaderscompanion.MixinReport;
import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.client.cloud.Clouds;
import com.rinkynooble.shaderscompanion.client.far.FarLink;
import com.rinkynooble.shaderscompanion.client.far.FarStore;
import com.rinkynooble.shaderscompanion.client.far.StateColors;
import com.rinkynooble.shaderscompanion.client.fog.Fog;
import com.rinkynooble.shaderscompanion.client.game.ClientCalls;
import com.rinkynooble.shaderscompanion.client.gl.Backend;
import com.rinkynooble.shaderscompanion.client.lamps.Lamps;
import com.rinkynooble.shaderscompanion.client.lattice.Lattice;
import com.rinkynooble.shaderscompanion.client.light.DoorLight;
import com.rinkynooble.shaderscompanion.client.light.LightLeaks;
import com.rinkynooble.shaderscompanion.client.material.BlockHeat;
import com.rinkynooble.shaderscompanion.client.material.MirrorSurfaces;
import com.rinkynooble.shaderscompanion.client.material.PipelineIds;
import com.rinkynooble.shaderscompanion.client.pack.Feature;
import com.rinkynooble.shaderscompanion.client.settings.Config;
import com.rinkynooble.shaderscompanion.client.settings.LiveSettings;
import com.rinkynooble.shaderscompanion.client.view.CubeView;
import com.rinkynooble.shaderscompanion.client.view.DistantView;
import com.rinkynooble.shaderscompanion.client.world.WorldClock;
import com.rinkynooble.shaderscompanion.compat.ChunkCoords;
import com.rinkynooble.shaderscompanion.far.net.FarNet;
import com.rinkynooble.shaderscompanion.server.ShareConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;

/**
 * The client's start and the handlers each loader's client entry point calls from its events (Forge's and NeoForge's
 * event buses, Fabric API's callbacks). Since 1.21.1 the events Fabric has no callback for come from mixins NeoForge
 * shares (models baked: ModelManagerMixin; fog: FogRendererMixin; chunk saved: ChunkMapMixin); Forge 1.20.1 has events
 * for them.
 */
public final class ClientInit {
    private ClientInit() {
    }

    public static void init() {
        Feature.chat = line -> ClientCalls.chat(Component.literal(line));
        Config.SPEC.load(ShadersCompanion.MOD_ID + "-client.toml");
        Fog.loadSettings();
        Clouds.loadSettings();
        Lamps.loadSettings();
        FarNet.client = new FarLink();
    }

    private static boolean setupPending;

    /**
     * Once the game has started (its texture manager exists), on the render thread. Off OpenGL nothing is made
     * ({@link Backend}, Minecraft 26.2 and later); before the GPU device exists the setup waits for the first frame.
     */
    public static void clientSetup() {
        Minecraft mc = Minecraft.getInstance();
        if (!mc.isSameThread()) {
            // NeoForge 26.x runs its setup work on a loading worker: the GL work waits for the render thread
            mc.execute(ClientInit::clientSetup);
            return;
        }
        if (!Backend.known()) {
            setupPending = true;
            return;
        }
        setupPending = false;
        if (Backend.openGl()) {
            PackTextures.allocate();
            DistantView.init();
        }
    }

    /** From the frame hook: the setup, if it had to wait for the GPU device. */
    static void setupIfPending() {
        if (setupPending) {
            clientSetup();
        }
    }

    /** The integrated server saves a chunk (its thread): the far store's auto import reads it later. */
    public static void chunkSaved(ServerLevel level, ChunkAccess chunk) {
        FarStore.chunkSaved(level, chunk);
    }

    /** The end of each client tick. */
    public static void clientTick() {
        MixinReport.flush();
        Minecraft mc = Minecraft.getInstance();
        Config.SPEC.reloadIfChanged();
        LiveSettings.tell(Config.SPEC::news);
        LiveSettings.tell(ShareConfig.SPEC::news);
        LightLeaks.tick(mc);
        DoorLight.tick(mc);
        FarLink.tick(mc);
        PipelineIds.clientTick();
        if (Backend.openGl()) {
            Clouds.clientTick();
            Fog.clientTick();
            Lamps.clientTick();
        }
    }

    /** The game's tags were replaced: by the server's, or in singleplayer by a reload (any thread). */
    public static void tagsChanged() {
        PipelineIds.tagsChanged();
        BlockHeat.tagsChanged();
    }

    /** A level is unloaded (either side; only the client's counts). */
    public static void levelUnloaded(LevelAccessor level) {
        if (level.isClientSide()) {
            if (Backend.openGl()) {
                Feature.worldUnloaded();
            }
            WorldClock.forgetWorld();
            FarStore.forgetWorld();
        }
    }

    /** A chunk arrived in the client's level. */
    public static void chunkLoaded(Level level, ChunkAccess chunk) {
        if (level.isClientSide()) {
            Lattice.markChunk(ChunkCoords.x(chunk.getPos()), ChunkCoords.z(chunk.getPos()));
            FarStore.chunkLoaded(level, ChunkCoords.x(chunk.getPos()), ChunkCoords.z(chunk.getPos()));
        }
    }

    /** A chunk left the client's level. */
    public static void chunkUnloaded(Level level, ChunkAccess chunk) {
        if (level.isClientSide()) {
            Lattice.markChunk(ChunkCoords.x(chunk.getPos()), ChunkCoords.z(chunk.getPos()));
            if (chunk instanceof LevelChunk levelChunk) {
                FarStore.chunkUnloaded(level, levelChunk);
            }
        }
    }

    /** The block models were baked again (a resource reload). */
    public static void modelsBaked() {
        Lattice.modelsChanged();
        MirrorSurfaces.modelsChanged();
        CubeView.modelsChanged();
        StateColors.modelsChanged();
        PipelineIds.modelsChanged();
    }
}
