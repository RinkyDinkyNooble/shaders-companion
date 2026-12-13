package com.rinkynooble.shaderscompanion.far;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

/** The saved chunks of one dimension, as the client's import and the server's sharing read them ({@link SavedChunks} in the game). */
public interface ChunkSource {
    /** What {@link #check} found. */
    enum Status {
        /** Complete and lit: decode it. */
        COMPLETE,
        /** Not generated to the end yet (it is saved again when that changes). */
        NOT_FULL,
        /** Complete but not lit yet (the same). */
        NOT_LIT
    }

    /** A region file's timestamp of one chunk: the chunk and when it was last written (seconds since 1970). */
    @FunctionalInterface
    interface StampSink {
        void accept(long chunk, int writtenSeconds);
    }

    ResourceKey<Level> dimension();

    /** The region files there are, as ChunkPos longs of their coordinates: a chunk of any other was never saved. */
    LongOpenHashSet regions() throws IOException;

    /** Every saved chunk within {@code radius} chunks (a square) of a chunk, with the time its region file says it was written. */
    void stamps(int centerX, int centerZ, int radius, StampSink sink) throws IOException;

    /** Asks for a chunk's saved copy (any thread). */
    CompletableFuture<Optional<CompoundTag>> read(long chunk);

    /** Brings a saved chunk up to the game's version, on a copy; the tag as it is when it is already. */
    CompoundTag upgraded(CompoundTag tag);

    /** Whether a saved chunk (brought up to date) is complete and lit. */
    Status check(CompoundTag tag);

    /** Whether nearly every complete chunk checked so far says it has no light (asked of enough of them to tell). */
    boolean unlit();

    /** The sections of a saved chunk; those that fail to decode are left out and counted in {@code errors[0]}. */
    List<CapturedSection> decode(CompoundTag chunk, int chunkX, int chunkZ, int generation, int[] errors);

    /** A chunk's sections packed for sending ({@link ColumnWire#encode}). */
    byte[] pack(List<CapturedSection> sections, boolean hide);
}
