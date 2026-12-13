package com.rinkynooble.shaderscompanion.client.far;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.client.ClientCalls;
import com.rinkynooble.shaderscompanion.client.Config;
import com.rinkynooble.shaderscompanion.client.FarTextures;
import com.rinkynooble.shaderscompanion.compat.ChunkCoords;
import com.rinkynooble.shaderscompanion.compat.LevelCalls;
import com.rinkynooble.shaderscompanion.far.CapturedSection;
import com.rinkynooble.shaderscompanion.far.SavedChunks;
import com.rinkynooble.shaderscompanion.mixin.BiomeManagerAccessor;
import java.nio.file.Path;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;

/**
 * The far store: the mod's own copy of the world for far terrain, in nodes of 32^3 voxels at levels 0 (a voxel a block) to 6 (64 blocks), built from the chunks the client
 * loads. Behind the {@code farStore} setting (on by default): every hook here returns at once while it is off. The main
 * thread only marks sections and copies them within {@code farStoreBudget} microseconds a frame ({@link FarCapture});
 * one worker thread does the rest ({@link FarWorker}, {@link FarNodes}). The store lives on disk in {@code <game
 * dir>/shaderscompanion/lod/<world>/<dimension>/} ({@link #home}, {@link FarFolders}, {@link FarDisk}). A world or
 * dimension change, leaving the world or turning the setting off closes it (every change written), and the game's end
 * waits for that. In singleplayer, {@code /shaderscompanion lod import} adds the chunks the world has saved
 * ({@link FarImport}), and with {@code farAutoImport} the store reads the ones within the far range by itself: those new
 * or changed since it last read them, then each one the integrated server saves ({@link #chunkSaved}).
 * <p>
 * The far terrain drawn from it is {@link FarTerrain}'s (its frame part runs from {@link #frame}).
 */
public final class FarStore {
    /** Capturing for {@link #capture}'s level (main thread). The hooks check only this. */
    static boolean active;
    static FarCapture capture;
    static volatile FarWorker worker;
    static volatile int generation;
    private static int cacheMb;
    /** The error that stopped the store in this world, or null. */
    static volatile String failure;
    private static boolean failureTold;
    /** Nothing more is copied while this many tasks wait for the worker (a slow disk, say): what is marked stays marked. */
    private static final int MAX_QUEUED = 4096;
    /** The import's progress line in the chat: when it was last sent. */
    private static long lastImportChat;
    /**
     * The auto import (farAutoImport): the dimension whose saved chunks the store reads as the integrated server saves
     * them, and the store's generation, set on the main thread and read by the server thread's save hook; null while
     * none runs.
     */
    private static volatile net.minecraft.resources.ResourceKey<Level> autoDimension;
    private static volatile int autoGeneration;
    /** Where the auto import last looked for saved chunks, and how far around (main thread, in chunks). */
    private static int autoCenterX;
    private static int autoCenterZ;
    private static int autoRadius;

    /** The running store's folder (null: in memory only), and the id its server gave its world, if any (main thread). */
    private static Path startedFolder;
    private static String startedWorldId;
    /** The level of a server without the mod entered last, and what {@link ServerWorlds} made of it (counted once a level). */
    private static ClientLevel visitedLevel;
    private static ServerWorlds.Found visited;

    /** {@code far reset} waits this long for its confirmation (nanoseconds). */
    static final long RESET_CONFIRM_NANOS = 30_000_000_000L;
    /** The folder {@code far reset} offered to delete, and when (main thread); null while no reset waits. */
    private static Path resetFolder;
    private static long resetAskedAt;

    private FarStore() {
    }

    static boolean wanted() {
        return failure == null && Config.FAR_STORE.get();
    }

    /** Called from the frame hook before the world is rendered: starts and stops the store, and copies due sections. */
    public static void frame(Camera camera) {
        // Whether the shader pack reads the far terrain (two counters, no GL)
        FarTextures.frame();
        if (failure != null && !failureTold) {
            failureTold = true;
            ClientCalls.chat(Component.literal("Far terrain stopped after an error in the mod (the log says what). "
                    + "Join a world again to start it again"));
        }
        if (!active && !wanted()) {
            return;
        }
        try {
            Minecraft mc = Minecraft.getInstance();
            ClientLevel level = mc.level;
            if (level == null || !wanted()) {
                stop();
                return;
            }
            // In multiplayer the store waits for the server's hello (its world id), a few seconds at most
            String worldId = null;
            if (mc.getSingleplayerServer() == null) {
                FarLink.Identity identity = FarLink.identity(mc);
                if (identity.waiting()) {
                    if (capture != null && capture.level() != level) {
                        stop();
                    }
                    return;
                }
                worldId = identity.worldId();
            }
            if (capture == null || capture.level() != level || !Objects.equals(worldId, startedWorldId)) {
                stop();
                start(mc, level, camera, worldId);
            }
            int wantedMb = Config.FAR_STORE_CACHE_MB.get();
            if (wantedMb != cacheMb) {
                cacheMb = wantedMb;
                worker.post(w -> {
                    if (w.store() != null) {
                        w.store().setCacheMb(wantedMb);
                    }
                });
            }
            // Sections the worker wants copied again (a voxel next to them opened: HiddenVoxels), then the frame's copies
            java.util.Queue<Long> again = worker.recaptures;
            if (again != null) {
                Long pos;
                while ((pos = again.poll()) != null) {
                    capture.markSection(SectionPos.x(pos), SectionPos.y(pos), SectionPos.z(pos));
                }
            }
            Vec3 eye = ClientCalls.position(camera);
            capture.frame(Mth.floor(eye.x) >> 4, Mth.floor(eye.y) >> 4, Mth.floor(eye.z) >> 4,
                    worker.queued() < MAX_QUEUED ? Config.FAR_STORE_BUDGET.get() * 1000L : 0);
            followAutoImport(Mth.floor(eye.x) >> 4, Mth.floor(eye.z) >> 4);
            FarTerrain.frame(mc, camera);
            chat(mc);
        } catch (Throwable t) {
            failure = t.toString();
            ShadersCompanion.LOGGER.error("Shaders Companion far store stopped after an error", t);
            stop();
        }
    }

    /**
     * Which store a world has: its key, its folder (null: in memory only), and what to do before it opens (worker thread),
     * which answers the folder to open: that one, or where the store still lies.
     */
    private record Home(String world, Path folder, Supplier<Path> prepare) {
    }

    /** The store of the world the client is in; {@code worldId} is what its server calls it (null: nothing, or singleplayer). */
    private static Home home(Minecraft mc, ClientLevel level, Path lodRoot, String worldId) {
        String dimension = FarFolders.dimensionFolder(LevelCalls.dimension(level));
        if (mc.getSingleplayerServer() != null) {
            // The store must be this world's, not a deleted one's of the same name (FarWorldId); a store under the
            // world's unhashed key is moved to its key first when it is this world's
            Path saveRoot = mc.getSingleplayerServer().getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
            String world = FarFolders.singleplayerKey(saveRoot);
            Path storeRoot = FarFolders.child(lodRoot, world);
            Path legacyRoot = FarFolders.child(lodRoot, FarFolders.legacySingleplayerKey(saveRoot));
            Path folder = FarFolders.child(storeRoot, dimension);
            return new Home(world, folder, () -> {
                FarWorldId.migrate(legacyRoot, storeRoot, saveRoot);
                FarWorldId.claim(lodRoot, storeRoot, saveRoot);
                return folder;
            });
        }
        ServerData server = mc.getCurrentServer();
        String base = FarFolders.serverBase(server);
        if (worldId != null) {
            String world = FarFolders.serverKey(server, worldId);
            Path folder = FarFolders.child(FarFolders.child(lodRoot, world), dimension);
            return new Home(world, folder, () -> folder);
        }
        if (server != null && server.isLan()) {
            // Its address changes every time it opens, so nothing tells two LAN games apart
            return new Home(base, null, () -> null);
        }
        if (visitedLevel != level) {
            visited = new ServerWorlds(lodRoot).visit(base, dimension, ((BiomeManagerAccessor) level.getBiomeManager()).shaderscompanion$hashedSeed());
            visitedLevel = level;
        }
        ServerWorlds.Found found = visited;
        return new Home(found.key(), FarFolders.child(FarFolders.child(lodRoot, found.key()), dimension),
                () -> ServerWorlds.settle(lodRoot, base, dimension, found));
    }

    private static void start(Minecraft mc, ClientLevel level, Camera camera, String worldId) {
        if (worker == null) {
            worker = new FarWorker();
        }
        generation++;
        int gen = generation;
        cacheMb = Config.FAR_STORE_CACHE_MB.get();
        int mb = cacheMb;
        FarBlockFilter filter = FarBlockFilter.fromConfig();
        Path lodRoot = FarFolders.lodRoot(mc.gameDirectory.toPath());
        Home home = home(mc, level, lodRoot, worldId);
        startedFolder = home.folder();
        startedWorldId = worldId;
        LongSupplier worldTime = mc.getSingleplayerServer() == null ? null : mc.getSingleplayerServer().overworld()::getGameTime;
        String dimension = LevelCalls.dimension(level);
        int minY = LevelCalls.lowestY(level);
        int maxY = LevelCalls.highestY(level) + 1;
        boolean caveFill = level.dimensionType().hasSkyLight() && !level.dimensionType().hasCeiling();
        // Sections of the store before are let go by their generation; the old store closes first (the queue's order)
        FarWorker sink = worker;
        worker.messages.clear();
        worker.post(w -> w.replaceStore(() -> {
            Path folder = home.prepare().get();
            if (!Objects.equals(folder, home.folder())) {
                mc.execute(() -> {
                    if (generation == gen) {
                        startedFolder = folder;
                    }
                });
            }
            return new FarNodes(gen, new FarNodes.Place(home.world(), dimension, minY, maxY, caveFill, folder, worldTime), mb, filter, sink.messages::add);
        }));
        // Then the stores within farStoreDiskMb, and those of deleted worlds gone (FarCleanup), once this one is open
        Path savesDir = savesDir(mc);
        long diskCap = Config.FAR_STORE_DISK_MB.get() * 1048576L;
        String runningKey = home.folder() == null ? null : home.world();
        worker.post(w -> {
            if (w.store() != null && w.store().generation == gen) {
                FarCleanup.run(lodRoot, runningKey, savesDir, diskCap);
            }
        });
        capture = new FarCapture(level, gen, new FarCapture.Sink() {
            @Override
            public void section(CapturedSection section) {
                sink.post(section);
            }

            @Override
            public void left(long column, int seconds, boolean whole) {
                sink.post(w -> {
                    if (w.store() != null && w.store().generation == gen) {
                        w.store().columnLeft(column, seconds, whole);
                    }
                });
            }
        });
        active = true;
        // The chunks already loaded (the store was off, or the world arrived before the first frame)
        Vec3 eye = ClientCalls.position(camera);
        int cx = Mth.floor(eye.x) >> 4;
        int cz = Mth.floor(eye.z) >> 4;
        int radius = mc.options.getEffectiveRenderDistance() + 3;
        int loaded = 0;
        for (int z = cz - radius; z <= cz + radius; z++) {
            for (int x = cx - radius; x <= cx + radius; x++) {
                if (level.getChunkSource().getChunk(x, z, false) != null) {
                    capture.markChunk(x, z);
                    loaded++;
                }
            }
        }
        ShadersCompanion.LOGGER.info("Shaders Companion far store: started for {} {} ({} chunks already loaded, cache {} MB{})", home.world(), dimension, loaded, mb,
                home.folder() == null ? ", in memory only: a LAN game without the host's world id" : "");
        startAutoImport(mc, level, cx, cz, gen);
    }

    /**
     * The auto import (singleplayer, farAutoImport): the world's saved chunks within the far range that are new or
     * changed since the store last read them, then every complete chunk the integrated server saves there ({@link
     * #chunkSaved}); read on the worker while little else waits ({@link FarImport}).
     */
    private static void startAutoImport(Minecraft mc, ClientLevel level, int cx, int cz, int gen) {
        autoDimension = null;
        IntegratedServer server = mc.getSingleplayerServer();
        if (server == null || !Config.FAR_AUTO_IMPORT.get()) {
            return;
        }
        ServerLevel serverLevel = server.getLevel(level.dimension());
        if (serverLevel == null) {
            return;
        }
        SavedChunks saved = new SavedChunks(serverLevel);
        int radius = importRadius();
        Path folder = startedFolder;
        autoCenterX = cx;
        autoCenterZ = cz;
        autoRadius = radius;
        autoGeneration = gen;
        autoDimension = level.dimension();
        worker.post(w -> w.startAutoImport(new FarImport(saved, importRoom(folder), cx, cz, radius, gen, true)));
    }

    /** The far range in chunks. */
    private static int importRadius() {
        return FarTerrain.farRange() / 16 + 1;
    }

    /** Each frame: has the auto import look around the camera again once it has moved far enough, or the far range changed. */
    private static void followAutoImport(int cx, int cz) {
        int radius = importRadius();
        if (autoDimension == null || radius == autoRadius && Math.max(Math.abs(cx - autoCenterX), Math.abs(cz - autoCenterZ)) < FarImport.margin(radius)) {
            return;
        }
        autoCenterX = cx;
        autoCenterZ = cz;
        autoRadius = radius;
        int gen = generation;
        worker.post(w -> w.moveAutoImport(cx, cz, radius, gen));
    }

    /** The room the world's saved chunks may take in its store: farStoreDiskMb with the world's other dimensions (worker thread). */
    private static DiskRoom importRoom(Path folder) {
        return new DiskRoom(folder, () -> Config.FAR_STORE_DISK_MB.get() * 1048576L, FarFolders.worldBytesElsewhere(folder), "this world's far terrain has reached farStoreDiskMb");
    }

    /**
     * The integrated server is saving a chunk (its thread, {@code ChunkDataEvent.Save}): a complete chunk of the
     * dimension the auto import runs for goes to the worker, which reads it through the server's chunk storage later if it
     * lies near enough.
     */
    public static void chunkSaved(ServerLevel level, net.minecraft.world.level.chunk.ChunkAccess chunk) {
        net.minecraft.resources.ResourceKey<Level> dimension = autoDimension;
        FarWorker w = worker;
        if (dimension == null || w == null || level.dimension() != dimension || !LevelCalls.isFull(chunk)
                || level.getServer() != Minecraft.getInstance().getSingleplayerServer()) {
            return;
        }
        long pos = ChunkCoords.pack(chunk.getPos());
        int gen = autoGeneration;
        int savedAt = (int) (System.currentTimeMillis() / 1000L);
        w.post(x -> x.autoSaved(pos, savedAt, gen));
    }

    /**
     * Stops capturing; the worker stores what was already copied, then closes the store (every change written, on the
     * worker: nothing waits here).
     */
    private static void stop() {
        FarTerrain.stopped();
        if (!active && capture == null) {
            return;
        }
        active = false;
        capture = null;
        autoDimension = null;
        generation++;
        if (worker != null) {
            worker.post(w -> w.replaceStore(() -> null));
        }
        ShadersCompanion.LOGGER.info("Shaders Companion far store: stopped");
    }

    /**
     * Whether the store runs for this level under this world id (main thread): the server's far terrain is taken only
     * then (not into a store about to be replaced because the server's hello came after the store started).
     */
    static boolean runningFor(ClientLevel level, String worldId) {
        return active && level != null && capture != null && capture.level() == level && Objects.equals(worldId, startedWorldId);
    }

    /**
     * Starts taking the server's far terrain into the running store (main thread, {@link FarLink}): the worker measures
     * what this server's other stores take on disk, then answers offers with a {@link FarFeed}.
     */
    static void startFeed(int epoch, com.rinkynooble.shaderscompanion.far.ColumnWire.Expect expect, String server) {
        FarWorker w = worker;
        Path folder = startedFolder;
        if (w == null || folder == null) {
            return;
        }
        Path lodRoot = FarFolders.lodRoot(Minecraft.getInstance().gameDirectory.toPath());
        LongSupplier cap = () -> Config.FAR_SERVER_DISK_MB.get() * 1048576L;
        int gen = generation;
        w.post(x -> {
            if (x.store() == null || x.store().generation != gen) {
                return;
            }
            x.feed = new FarFeed(epoch, expect, new DiskRoom(folder, cap, FarFolders.serverBytesElsewhere(lodRoot, server, folder),
                    "this server's far terrain has reached farServerDiskMb"));
        });
    }

    /** Stops taking the server's far terrain (the player turned it down; main thread). */
    static void stopFeed() {
        FarWorker w = worker;
        if (w != null) {
            w.post(x -> x.feed = null);
        }
    }

    /** Sends the worker's chat lines (an import's start and end) and the import's progress every 10 seconds. */
    private static void chat(Minecraft mc) {
        FarWorker w = worker;
        String line;
        while ((line = w.messages.poll()) != null) {
            ClientCalls.chat(Component.literal(line));
        }
        FarImport.Progress progress = w.importProgress;
        long now = System.nanoTime();
        if (progress != null && progress.end() == null && now - lastImportChat >= 10_000_000_000L) {
            lastImportChat = now;
            ClientCalls.chat(Component.literal(String.format("Far store import: %d of %d chunks, %.0f a second", progress.done(), progress.total(),
                    progress.perSecond())));
        }
    }

    /** The game's saves folder, or null when it can't be told (FarCleanup then keeps every singleplayer store). */
    private static Path savesDir(Minecraft mc) {
        try {
            return mc.getLevelSource().getBaseDir().toAbsolutePath().normalize();
        } catch (RuntimeException e) {
            return null;
        }
    }

    // Hooks (main thread); each returns at once while the store is off

    public static void chunkLoaded(Level level, int x, int z) {
        if (active && level == capture.level()) {
            capture.markChunk(x, z);
        }
    }

    public static void chunkUnloaded(Level level, LevelChunk chunk) {
        if (active && level == capture.level()) {
            capture.chunkUnloaded(chunk);
        }
    }

    public static void blockChanged(Level level, BlockPos pos) {
        if (active && level == capture.level()) {
            capture.markSection(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4);
        }
    }

    public static void sectionChanged(Level level, int x, int y, int z) {
        if (active && level == capture.level()) {
            capture.markSection(x, y, z);
        }
    }

    /** Light changed in a section of the client's level (the client has one light engine at a time). */
    public static void lightChanged(int x, int y, int z) {
        if (active) {
            capture.markSection(x, y, z);
        }
    }

    /**
     * Minecraft's block models were baked again (a resource reload, from StateColors.modelsChanged): the store's mesh
     * classes are worked out again and the residency starts over, so every node is meshed again with them.
     */
    static void modelsChanged() {
        FarWorker w = worker;
        if (w != null) {
            w.post(x -> {
                if (x.store() != null) {
                    x.store().modelsChanged();
                }
                x.restartResidency();
            });
        }
    }

    /** The client's level is unloading (leaving the world, or another dimension): the store stops with it, and an error with the store. */
    public static void forgetWorld() {
        if (active) {
            stop();
        }
        failure = null;
        failureTold = false;
        visitedLevel = null;
    }

    /** The worker stopped a store of this generation (-1: none was open) after an error; one of an earlier world is past. */
    static void workerFailed(Throwable t, int storeGeneration) {
        if (storeGeneration < 0 || storeGeneration == generation) {
            failure = "the worker: " + t;
        }
    }

    /** The status line ("Far store: ..."). */
    public static String status() {
        if (failure != null) {
            return "stopped after an error until you join a world again: " + failure;
        }
        if (!active) {
            return wanted() ? "waiting for a world" : "off";
        }
        FarWorker w = worker;
        StringBuilder line = new StringBuilder(String.format("%d sections stored (this session %d new, %d changed, %d unchanged), %d waiting, "
                        + "main thread %.0f us a frame (max %.0f), worker %.0f us a section", w.sectionsStored, w.sessionNew, w.sessionChanged, w.sessionUnchanged,
                capture.pendingSections + w.queued(), capture.frameMicrosAverage, capture.frameMicrosMax, w.ingestMicros));
        if (w.rebuildsWaiting > 0) {
            line.append(String.format(", %d coarser nodes to rebuild (%.0f us each)", w.rebuildsWaiting, w.rebuildMicros));
        }
        line.append(String.format(", %d nodes in memory (%d compact, %d MB)", w.nodesInMemory, w.compactInMemory, w.bytesInMemory >> 20));
        if (w.nodesDropped > 0) {
            line.append(String.format(", %d dropped from memory", w.nodesDropped));
        }
        if (capture.sectionsLost > 0) {
            line.append(String.format(", %d sections not copied at unload", capture.sectionsLost));
        }
        FarImport.Progress progress = w.importProgress;
        if (progress != null && progress.end() == null) {
            line.append(String.format(", importing: %d of %d chunks, %.0f a second", progress.done(), progress.total(), progress.perSecond()));
        }
        if (w.autoFull != null) {
            line.append(", auto import stopped: ").append(w.autoFull);
        } else if (w.autoWaiting > 0) {
            line.append(String.format(", auto import: %d saved chunks to read (%d read)", w.autoWaiting, w.autoComplete));
        } else if (w.autoWaiting == 0) {
            line.append(String.format(", auto import: up to date (%d read)", w.autoComplete));
        }
        line.append(String.format(", %d MB on disk in %d region files", w.diskBytes >> 20, w.regionFiles));
        if (w.diskTrouble != null) {
            line.append(" (").append(w.diskTrouble).append(")");
        }
        return line.toString();
    }

    // Commands

    /**
     * Writes the map of a level over a square of blocks to screenshots/&lt;file&gt; on the worker (the {@code lod map}
     * command); the future gives the line for the chat.
     */
    private static CompletableFuture<String> map(int level, int minX, int minZ, int widthX, int widthZ, String file) {
        if (!active) {
            return CompletableFuture.completedFuture("The far store is off (farStore in config/shaderscompanion-client.toml)");
        }
        Path path = Minecraft.getInstance().gameDirectory.toPath().resolve("screenshots").resolve(file);
        return worker.ask(store -> {
            if (store == null) {
                return "The far store is off";
            }
            try {
                return "Saved screenshots/" + file + ": " + LodMap.write(store, level, minX, minZ, widthX, widthZ, path);
            } catch (java.io.IOException e) {
                return "Saving screenshots/" + file + " failed: " + e;
            }
        });
    }

    /** The map of a level around the camera, radius nodes of that level each way from the camera's node (the command). */
    public static CompletableFuture<String> mapAroundCamera(int level, int radius) {
        Minecraft mc = Minecraft.getInstance();
        Camera camera = ClientCalls.camera();
        int nodeBlocks = Node.SIZE << level;
        Vec3 eye = ClientCalls.position(camera);
        int nx = Math.floorDiv(Mth.floor(eye.x), nodeBlocks);
        int nz = Math.floorDiv(Mth.floor(eye.z), nodeBlocks);
        return map(level, (nx - radius) * nodeBlocks, (nz - radius) * nodeBlocks, (2 * radius + 1) * nodeBlocks, (2 * radius + 1) * nodeBlocks,
                "shaderscompanion-lod-L" + level + ".png");
    }

    /** The {@code lod stats} lines, from the worker. */
    public static CompletableFuture<String[]> stats() {
        if (!active) {
            return CompletableFuture.completedFuture(new String[]{"The far store is off (farStore in config/shaderscompanion-client.toml)"});
        }
        double mainMicros = capture.averageSectionMicros();
        long captured = capture.sectionsCaptured;
        return worker.ask(store -> store == null ? new String[]{"The far store is off"} : FarStats.lines(store, captured, mainMicros));
    }

    /**
     * Starts an import of the chunks the integrated server has saved, in a square of {@code radius} chunks around the
     * player (the {@code lod import} command); the line says whether it started (its progress follows in the chat).
     */
    public static String startImport(int radius) {
        if (!active) {
            return "The far store is off (farStore in config/shaderscompanion-client.toml)";
        }
        Minecraft mc = Minecraft.getInstance();
        IntegratedServer server = mc.getSingleplayerServer();
        if (server == null || mc.player == null) {
            return "The far store's import works in singleplayer only (it reads the world's saved chunks)";
        }
        ServerLevel level = server.getLevel(capture.level().dimension());
        if (level == null) {
            return "The far store's import found no saved dimension " + LevelCalls.dimension(capture.level());
        }
        SavedChunks saved = new SavedChunks(level);
        int x = ChunkCoords.x(mc.player.chunkPosition());
        int z = ChunkCoords.z(mc.player.chunkPosition());
        int gen = generation;
        Path folder = startedFolder;
        lastImportChat = System.nanoTime();
        worker.post(w -> w.startImport(new FarImport(saved, importRoom(folder), x, z, radius, gen, false)));
        return "Far store import of the saved chunks within " + Math.min(radius, FarImport.MAX_RADIUS) + " chunks of you: starting";
    }

    /** Stops the import (the {@code lod import stop} command). */
    public static String stopImport() {
        if (!active) {
            return "The far store is off";
        }
        worker.post(FarWorker::stopImport);
        return "Far store import: stopping";
    }

    /**
     * {@code far reset} (main thread): says what a reset deletes (this world's far terrain in this dimension, measured on
     * the worker) and how it comes back, and waits {@link #RESET_CONFIRM_NANOS} for {@link #confirmReset}. Null when
     * there is nothing to reset (the line for the chat is then {@link #resetUnavailable}).
     */
    public static CompletableFuture<String> askReset() {
        if (!active || startedFolder == null) {
            return null;
        }
        Path folder = startedFolder;
        resetFolder = folder;
        resetAskedAt = System.nanoTime();
        String dimension = LevelCalls.dimension(capture.level());
        String refill = refillText(Minecraft.getInstance());
        return worker.ask(store -> FarFolders.size(folder)).thenApply(bytes -> String.format(
                "This deletes the far terrain stored for this world in %s (%.1f MB) and builds it again %s.", dimension, bytes / 1048576.0, refill));
    }

    /** Why there is nothing to reset. */
    public static String resetUnavailable() {
        if (failure == null && active && startedFolder == null) {
            return "This LAN game's far terrain is kept in memory only (the host doesn't have Shaders Companion): nothing is stored to reset";
        }
        return failure != null ? "The far store stopped after an error: nothing to reset (join the world again)"
                : "The far store is off (farStore in config/shaderscompanion-client.toml): nothing to reset";
    }

    /**
     * {@code far reset confirm} (main thread): within {@link #RESET_CONFIRM_NANOS} of {@code far reset}, in the same world
     * and dimension, stops the store (it closes on the worker, every change written), deletes its folder there
     * ({@link FarFolders#discard}: renamed aside first, so a half-deleted store never opens), and the next frame starts a
     * new, empty store, which fills again as {@link #refillText} says. The future gives the line for the chat.
     */
    public static CompletableFuture<String> confirmReset() {
        Path folder = resetFolder;
        boolean due = folder != null && System.nanoTime() - resetAskedAt <= RESET_CONFIRM_NANOS;
        resetFolder = null;
        if (!due) {
            return CompletableFuture.completedFuture("Nothing to confirm: type /shaderscompanion far reset first (it waits 30 seconds for the confirmation)");
        }
        if (!active || !folder.equals(startedFolder)) {
            return CompletableFuture.completedFuture("Not reset: the world or dimension changed since /shaderscompanion far reset (type it again here)");
        }
        Minecraft mc = Minecraft.getInstance();
        String refill = refillText(mc);
        Path lodRoot = FarFolders.lodRoot(mc.gameDirectory.toPath());
        FarWorker w = worker;
        // The queue keeps the order: the store closes, then its folder goes, then the next frame's start opens a new one
        stop();
        FarLink.storeReset();
        CompletableFuture<String> result = new CompletableFuture<>();
        w.post(x -> {
            try {
                if (!java.nio.file.Files.isDirectory(folder, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                    result.complete("Far terrain reset: nothing was stored yet. It builds " + refill + ".");
                    return;
                }
                long bytes = FarFolders.discard(lodRoot, folder, "the player reset it (/shaderscompanion far reset)");
                result.complete(String.format("Far terrain reset: deleted %.1f MB. It builds again %s.", bytes / 1048576.0, refill));
            } catch (java.io.IOException | RuntimeException e) {
                ShadersCompanion.LOGGER.warn("Shaders Companion far store: the reset couldn't delete {}", folder, e);
                result.complete("Far terrain reset failed, nothing was deleted (" + e.getMessage() + "); the far terrain stays as it was");
            }
        });
        return result;
    }

    /** How a reset store fills again, for the reset's lines. */
    private static String refillText(Minecraft mc) {
        if (mc.getSingleplayerServer() != null) {
            return Config.FAR_AUTO_IMPORT.get() ? "from the world's saved chunks, in the background (the Far store line of /shaderscompanion status counts them)"
                    : "from the chunks you load (farAutoImport is off: /shaderscompanion lod import reads the saved ones)";
        }
        return FarLink.taking() ? "from what the server sends and the chunks you load (if nothing comes within a minute, rejoin the server)"
                : "only from the chunks you load: this server doesn't send far terrain, so what you saw far away is gone until you go there again";
    }
}
