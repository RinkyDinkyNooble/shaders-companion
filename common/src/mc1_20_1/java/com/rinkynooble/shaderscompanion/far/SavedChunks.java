package com.rinkynooble.shaderscompanion.far;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.core.IdMap;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.storage.ChunkStorage;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.storage.LevelResource;

/**
 * The saved chunks of one server level, read for far terrain: by the client's singleplayer import (its integrated
 * server's levels) and by the server's far terrain sharing. Chunks are read through the server's own chunk storage
 * ({@link ChunkMap#read}: its IO worker, which also answers from writes still waiting), never from the region files
 * directly; only the region folder is listed, and a region file's first 8 KiB (its tables) read for the time each chunk
 * was written. Thread-safe: reading and decoding run on whichever worker asks, the codecs and registries being frozen.
 * Common code: nothing here touches the client.
 */
public final class SavedChunks {
    /** What {@link #check} found. */
    public enum Status {
        /** Complete and lit: decode it. */
        COMPLETE,
        /** Not generated to the end yet (it is saved again when that changes). */
        NOT_FULL,
        /** Complete but not lit yet (the same). */
        NOT_LIT
    }

    /** A region file's timestamp of one chunk: the chunk and when it was last written (seconds since 1970). */
    @FunctionalInterface
    public interface StampSink {
        void accept(long chunk, int writtenSeconds);
    }

    public final ServerLevel level;
    private final ChunkMap chunkMap;
    private final Path regionFolder;
    public final int minSection;
    public final int sectionCount;
    private final int dataVersion;
    private final ChunkDecoder decoder;
    /** The level's biome ids, as its chunk packets send them (the far terrain's columns use the same). */
    public final IdMap<Holder<Biome>> biomeIds;
    /** Complete chunks that say they have no light before {@link #unlit} can tell. */
    private static final int UNLIT_CHUNKS = 200;
    private int lit;
    private int notLit;
    private boolean unlitLogged;

    public SavedChunks(ServerLevel level) {
        this.level = level;
        this.chunkMap = level.getChunkSource().chunkMap;
        this.regionFolder = DimensionType.getStorageFolder(level.dimension(), level.getServer().getWorldPath(LevelResource.ROOT)).resolve("region");
        this.minSection = level.getMinSection();
        this.sectionCount = level.getSectionsCount();
        this.dataVersion = SharedConstants.getCurrentVersion().getDataVersion().getVersion();
        Registry<Biome> biomes = level.registryAccess().registryOrThrow(Registries.BIOME);
        this.biomeIds = biomes.asHolderIdMap();
        this.decoder = new ChunkDecoder(minSection, sectionCount, level.dimensionType().hasSkyLight(), biomes);
    }

    /** The dimension's region files (r.X.Z.mca, not empty). */
    public List<Path> regionFiles() throws IOException {
        List<Path> out = new ArrayList<>();
        if (Files.isDirectory(regionFolder)) {
            try (DirectoryStream<Path> files = Files.newDirectoryStream(regionFolder, "r.*.mca")) {
                for (Path file : files) {
                    if (regionKey(file) != Long.MIN_VALUE && Files.isRegularFile(file) && Files.size(file) > 0) {
                        out.add(file);
                    }
                }
            }
        }
        return out;
    }

    /** A region file's coordinates as a ChunkPos long, or Long.MIN_VALUE when the name isn't r.X.Z.mca. */
    public static long regionKey(Path file) {
        String[] parts = file.getFileName().toString().split("\\.");
        if (parts.length != 4) {
            return Long.MIN_VALUE;
        }
        try {
            return ChunkPos.asLong(Integer.parseInt(parts[1]), Integer.parseInt(parts[2]));
        } catch (NumberFormatException e) {
            return Long.MIN_VALUE;
        }
    }

    /**
     * Every saved chunk within {@code radius} chunks (a square) of a chunk, with the time its region file says it was
     * written. A region file's first 8 KiB are its tables: 1,024 sector offsets (0: no chunk), then 1,024 timestamps in
     * seconds. A file that can't be read whole is skipped (the server may be replacing it).
     */
    public void stamps(int centerX, int centerZ, int radius, StampSink sink) throws IOException {
        int rx0 = (centerX - radius) >> 5;
        int rx1 = (centerX + radius) >> 5;
        int rz0 = (centerZ - radius) >> 5;
        int rz1 = (centerZ + radius) >> 5;
        java.nio.ByteBuffer header = java.nio.ByteBuffer.allocate(8192);
        for (Path file : regionFiles()) {
            long key = regionKey(file);
            int rx = ChunkPos.getX(key);
            int rz = ChunkPos.getZ(key);
            if (rx < rx0 || rx > rx1 || rz < rz0 || rz > rz1) {
                continue;
            }
            header.clear();
            try (java.nio.channels.FileChannel channel = java.nio.channels.FileChannel.open(file, java.nio.file.StandardOpenOption.READ)) {
                while (header.hasRemaining() && channel.read(header) >= 0) {
                    // read on
                }
            } catch (IOException e) {
                continue;
            }
            if (header.hasRemaining()) {
                continue;
            }
            for (int i = 0; i < 1024; i++) {
                int cx = rx * 32 + (i & 31);
                int cz = rz * 32 + (i >> 5);
                if (header.getInt(i * 4) == 0 || Math.abs(cx - centerX) > radius || Math.abs(cz - centerZ) > radius) {
                    continue;
                }
                sink.accept(ChunkPos.asLong(cx, cz), header.getInt(4096 + i * 4));
            }
        }
    }

    /** The region keys ({@link #regionKey}) of region files: a chunk of a region file that doesn't exist was never saved. */
    public static it.unimi.dsi.fastutil.longs.LongOpenHashSet regionsOf(List<Path> files) {
        it.unimi.dsi.fastutil.longs.LongOpenHashSet regions = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
        for (Path file : files) {
            regions.add(regionKey(file));
        }
        return regions;
    }

    /** Asks the server's IO worker for a chunk's saved copy (any thread). */
    public CompletableFuture<Optional<CompoundTag>> read(long chunk) {
        return chunkMap.read(new ChunkPos(chunk));
    }

    /**
     * Brings a saved chunk up to the game's version when an older game saved it (on a copy: the tag may be the server's
     * own, waiting to be written), as the server does when it loads it; the tag as it is otherwise.
     */
    public CompoundTag upgraded(CompoundTag tag) {
        if (ChunkStorage.getVersion(tag) >= dataVersion) {
            return tag;
        }
        return chunkMap.upgradeChunkTag(level.dimension(), () -> level.getServer().overworld().getDataStorage(), tag.copy(),
                level.getChunkSource().getGenerator().getTypeNameForDataFixer());
    }

    /**
     * Whether a saved chunk (brought up to date) is complete and lit. Says once in the log when nearly every complete one
     * says it isn't: a mod then saves light in a way of its own, and nothing can be read ({@link #unlit}). One thread asks.
     */
    public Status check(CompoundTag tag) {
        Status status = ChunkDecoder.check(tag);
        lit += status == Status.COMPLETE ? 1 : 0;
        notLit += status == Status.NOT_LIT ? 1 : 0;
        if (!unlitLogged && unlit()) {
            unlitLogged = true;
            ShadersCompanion.LOGGER.warn("Shaders Companion: {} of the {} complete saved chunks read in {} say they have no light, so they are left out of the far terrain. "
                    + "Does a mod save the world's light in its own way?", notLit, notLit + lit, level.dimension().location());
        }
        return status;
    }

    /** Whether nearly every complete chunk read so far says it has no light (asked of enough of them to tell). */
    public boolean unlit() {
        return notLit >= UNLIT_CHUNKS && lit < notLit / 20;
    }

    /** The sections of a saved chunk ({@link ChunkDecoder#decode}); those that fail to decode are left out and counted in {@code errors[0]}. */
    public List<CapturedSection> decode(CompoundTag chunk, int chunkX, int chunkZ, int generation, int[] errors) {
        return decoder.decode(chunk, chunkX, chunkZ, generation, errors);
    }

    /**
     * The first n chunks ordered for reading around a centre: groups of 4 x 4 chunks nearest the centre first, within a
     * group 2 x 2 at a time (a level-1 and a level-0 node column of the far store, so a node gets all its sections while it
     * is in memory). The chunks must lie within {@code radius} (a square) of the centre.
     */
    public static long[] nearestFirst(long[] chunks, int n, int centerX, int centerZ, int radius) {
        int gx0 = (centerX - radius) >> 2;
        int gz0 = (centerZ - radius) >> 2;
        long[] keys = new long[n];
        for (int i = 0; i < n; i++) {
            int cx = ChunkPos.getX(chunks[i]);
            int cz = ChunkPos.getZ(chunks[i]);
            int gx = cx >> 2;
            int gz = cz >> 2;
            // The group's centre against the centre chunk's, in half chunks
            long dx = gx * 8L + 4 - (centerX * 2L + 1);
            long dz = gz * 8L + 4 - (centerZ * 2L + 1);
            int within = (cz >> 1 & 1) << 3 | (cx >> 1 & 1) << 2 | (cz & 1) << 1 | (cx & 1);
            keys[i] = (dx * dx + dz * dz) << 28 | (long) (gx - gx0) << 16 | (long) (gz - gz0) << 4 | within;
        }
        Arrays.sort(keys);
        long[] order = new long[n];
        for (int i = 0; i < n; i++) {
            long key = keys[i];
            int gx = (int) (key >> 16 & 0xFFF) + gx0;
            int gz = (int) (key >> 4 & 0xFFF) + gz0;
            int within = (int) (key & 15);
            int cx = gx * 4 + (within >> 2 & 1) * 2 + (within & 1);
            int cz = gz * 4 + (within >> 3 & 1) * 2 + (within >> 1 & 1);
            order[i] = ChunkPos.asLong(cx, cz);
        }
        return order;
    }
}
