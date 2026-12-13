package com.rinkynooble.shaderscompanion.client.far;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.compat.ChunkCoords;
import com.rinkynooble.shaderscompanion.far.CapturedSection;
import com.rinkynooble.shaderscompanion.far.ChunkSource;
import com.rinkynooble.shaderscompanion.far.SavedChunks;
import it.unimi.dsi.fastutil.longs.Long2IntLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2IntMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.ChunkPos;

/**
 * The singleplayer import ({@code /shaderscompanion lod import [radius]}): the chunks the integrated
 * server has saved for the player's dimension, in a square of the given radius in chunks around the player, read
 * through the server's own chunk storage ({@link SavedChunks}: its IO worker, which also answers from writes still
 * waiting; no chunk is read from a region file here), complete chunks only ({@code minecraft:full}, lit), decoded with
 * vanilla's codecs on the far store's worker ({@link SavedChunks#decode}) and stored like captured sections, so
 * the hash skips what is already stored; a chunk the client showed since it was saved is left out ({@link
 * SeenColumns}). Nearest first, in groups of 4 x 4 chunks (a level-1 node column; each group
 * 2 x 2 at a time, a level-0 node column), so a node gets all its sections while it is in memory; at most
 * {@link #IN_FLIGHT} chunks are read ahead, so memory stays flat. The region folder is listed, to skip chunks of
 * region files that don't exist. Owned by the worker; the main thread makes it and reads its published progress.
 * <p>
 * The auto import ({@code farAutoImport}; {@link #auto}) is the same reading at low priority, fed two ways
 * while the store runs in singleplayer: the saved chunks within the far range that are new or changed since the store last
 * read them, on joining and whenever the player has moved on by the {@link #margin} ({@link #planSaved}: the region files'
 * own timestamp tables against the store's stamps, {@link FarNodes#importedAt}; the region files' first 8 KiB are read for
 * that, nothing else of them), and every chunk the integrated server saves complete within that range and margin meanwhile
 * ({@link #saved}: a pre-generator's chunks, or anything generated away from the player). What is saved further away
 * would only take the disk space of what can be seen; it is found once the player comes near. Every chunk read is stamped
 * (complete or not: a chunk that changes is saved again, later).
 */
final class FarImport {
    /** Chunks read ahead of the worker. */
    static final int IN_FLIGHT = 16;
    /** Chunks the auto import reads ahead (it runs only while the worker has little else to do). */
    static final int AUTO_IN_FLIGHT = 4;
    /** Chunks the auto import lets wait: those past it are left for the next plan, which finds them by their region files' times. */
    private static final int MAX_WAITING = 1 << 18;
    private static final int NOT_QUEUED = Integer.MIN_VALUE;
    /** The largest radius, in chunks (32,768 blocks). */
    static final int MAX_RADIUS = 2048;

    /** A chunk the server's IO worker answered (null tag: none saved); it was saved at this time (or later). */
    record Loaded(FarImport owner, long pos, int savedAt, CompoundTag tag, Throwable error) {
    }

    /** What the main thread shows: the status line's part and, once the import has ended, the line for the chat. */
    record Progress(int done, int total, double perSecond, String end) {
    }

    final int generation;
    int centerX;
    int centerZ;
    int radius;
    private final ChunkSource saved;
    /** The auto import: fed by planSaved and add, never finished while the store runs. */
    final boolean auto;
    /** Chunks to read, in order, with the time each was saved (seconds since 1970; 0: not known). One saved again while it waits is read once. */
    private final Long2IntLinkedOpenHashMap queue = new Long2IntLinkedOpenHashMap();
    private int total;
    private int inFlight;
    boolean stopped;
    /** The room left for the store on the disk (null: no limit), and why there is none, or null. */
    private final DiskRoom room;
    private String full;
    /** Chunks that waited were let go for lack of room: the player is told, and they are looked for again once there is room. */
    private boolean letGo;
    private boolean letGoTold;
    long startNanos;

    // Counts
    int done;
    int complete;
    int missing;
    int live;
    int notFull;
    int notLit;
    int failed;
    int upgraded;
    long sections;
    /** The import's own sections (not the live capture's meanwhile): stored new, changed, unchanged, of those by hash alone. */
    long sectionsNew;
    long sectionsChanged;
    long sectionsUnchanged;
    long sectionsOnDisk;
    final int[] decodeErrors = new int[1];
    private boolean unlitTold;
    private boolean failureLogged;
    long decodeNanos;
    long storeNanos;
    // The store's cache counters when the import started
    private long hitsAtStart;
    private long missesAtStart;
    private long loadsAtStart;

    FarImport(ChunkSource saved, DiskRoom room, int centerX, int centerZ, int radius, int generation, boolean auto) {
        this.auto = auto;
        this.saved = saved;
        this.room = room;
        this.generation = generation;
        queue.defaultReturnValue(NOT_QUEUED);
        around(centerX, centerZ, radius);
    }

    private void around(int centerX, int centerZ, int radius) {
        this.centerX = centerX;
        this.centerZ = centerZ;
        this.radius = Math.max(0, Math.min(MAX_RADIUS, radius));
    }

    /**
     * How far past its radius the auto import takes what is saved, in chunks, and how far the player moves before it looks
     * around them again: nothing within the radius is missed in between. A large radius has many region files to look at.
     */
    static int margin(int radius) {
        return Math.max(32, radius / 8);
    }

    /**
     * The command's import (worker thread): lists the region files and orders the chunks of the square that may be
     * saved ({@link SavedChunks#nearestFirst}).
     */
    void plan(FarNodes store) throws IOException {
        LongOpenHashSet regions = saved.regions();
        int side = 2 * radius + 1;
        long[] chunks = new long[side * side];
        int n = 0;
        for (int cz = centerZ - radius; cz <= centerZ + radius; cz++) {
            for (int cx = centerX - radius; cx <= centerX + radius; cx++) {
                if (regions.contains(ChunkCoords.pack(cx >> 5, cz >> 5))) {
                    chunks[n++] = ChunkCoords.pack(cx, cz);
                }
            }
        }
        for (long pos : SavedChunks.nearestFirst(chunks, n, centerX, centerZ, radius)) {
            add(pos, 0);
        }
        started(store);
    }

    /**
     * The auto import's start, and again wherever the player has moved on to (worker thread): the saved chunks within the
     * radius whose region file says they were written after the store last read them ({@link FarNodes#importedAt}; never
     * read: any time), nearest first, and of those still waiting the ones near enough.
     */
    void planSaved(FarNodes store, int centerX, int centerZ, int radius) throws IOException {
        letGo = false;
        around(centerX, centerZ, radius);
        Long2IntOpenHashMap changed = new Long2IntOpenHashMap();
        saved.stamps(centerX, centerZ, this.radius, (pos, written) -> {
            if (written > store.importedAt.get(pos) && !shownSince(pos, written, store)) {
                changed.put(pos, written);
            }
        });
        for (Long2IntMap.Entry waiting : queue.long2IntEntrySet()) {
            if (near(waiting.getLongKey())) {
                changed.mergeInt(waiting.getLongKey(), waiting.getIntValue(), Math::max);
            }
        }
        total -= queue.size();
        queue.clear();
        for (long pos : SavedChunks.nearestFirst(changed.keySet().toLongArray(), changed.size(), centerX, centerZ, this.radius + margin(this.radius))) {
            add(pos, changed.get(pos));
        }
    }

    private boolean near(long pos) {
        return Math.max(Math.abs(ChunkPos.getX(pos) - centerX), Math.abs(ChunkPos.getZ(pos) - centerZ)) <= radius + margin(radius);
    }

    /** The server saved a chunk complete, at this time (seconds since 1970): the auto import reads it if it is near enough. */
    void saved(long pos, int savedAt) {
        if (near(pos)) {
            add(pos, savedAt);
        }
    }

    /** A chunk to read, saved at this time (seconds since 1970; 0: not known). */
    private void add(long pos, int savedAt) {
        if (auto && queue.size() >= MAX_WAITING) {
            return;
        }
        if (queue.put(pos, savedAt) == NOT_QUEUED) {
            total++;
        }
    }

    /** From now on its speed and what it finds in the cache are counted. */
    void started(FarNodes store) {
        startNanos = System.nanoTime();
        hitsAtStart = store.hits;
        missesAtStart = store.misses;
        loadsAtStart = store.loads;
    }

    int total() {
        return total;
    }

    /** Chunks waiting to be read or on their way. */
    int waiting() {
        return queue.size() + inFlight;
    }

    /**
     * Whether the store has room for more ({@link DiskRoom}); without it the command's import stops, and the auto import
     * lets go of what waits: none of it was stamped, so the next plan with room finds it ({@link #planDue}).
     */
    boolean hasRoom(FarNodes store, long now) {
        String reason = room == null || store.stored.disk == null ? null : room.full(store.stored.disk.fileBytes, now);
        if (reason != null) {
            if (full == null) {
                ShadersCompanion.LOGGER.info("Shaders Companion far store: the {} stops reading saved chunks: {}", auto ? "auto import" : "import", reason);
            }
            letGo |= !queue.isEmpty();
            total -= queue.size();
            queue.clear();
            stopped |= !auto;
        }
        full = reason;
        return reason == null;
    }

    /** Whether there is room again for chunks that were let go: {@link #planSaved} finds them. */
    boolean planDue() {
        return auto && letGo && full == null;
    }

    /** Why nothing is read at the moment, or null. */
    String full() {
        return full;
    }

    /** Asks the server's IO worker for chunks until {@link #IN_FLIGHT} ({@link #AUTO_IN_FLIGHT}) are on their way (worker thread); {@code sink} takes them as they come, on whichever thread that is. */
    void pump(Consumer<Loaded> sink) {
        int most = auto ? AUTO_IN_FLIGHT : IN_FLIGHT;
        while (!stopped && inFlight < most && !queue.isEmpty()) {
            long pos = queue.firstLongKey();
            int savedAt = queue.removeFirstInt();
            CompletableFuture<Optional<CompoundTag>> read;
            try {
                read = saved.read(pos);
            } catch (RuntimeException | LinkageError e) {
                // Another mod's hand in the server's chunk storage
                failed++;
                done++;
                continue;
            }
            inFlight++;
            read.whenComplete((tag, error) -> sink.accept(new Loaded(this, pos, savedAt, tag == null ? null : tag.orElse(null), error)));
        }
    }

    /** A chunk arrived: decoded and stored when it is complete (worker thread). */
    void accept(Loaded loaded, FarNodes store, long now) {
        inFlight--;
        done++;
        if (loaded.error() != null) {
            failed++;
            return;
        }
        if (loaded.tag() == null) {
            missing++;
            return;
        }
        // Stamped when read: a save after this time is read again (the read answers with the newest save, written or not)
        int readAt = now();
        if (shownSince(loaded.pos(), loaded.savedAt(), store)) {
            live++;
            return;
        }
        try {
            read(loaded.tag(), loaded.pos(), store, now);
        } catch (RuntimeException | LinkageError e) {
            // A broken chunk, or another mod's hand in bringing it up to date: left out until it is saved again
            failed++;
            if (!failureLogged) {
                failureLogged = true;
                ShadersCompanion.LOGGER.warn("Shaders Companion far store: the saved chunk {}, {} can't be read and is left out (logged once for this import)",
                        ChunkPos.getX(loaded.pos()), ChunkPos.getZ(loaded.pos()), e);
            }
        }
        // Also when it isn't complete or lit yet: it is saved again when that changes
        store.markImported(loaded.pos(), readAt);
    }

    private static int now() {
        return (int) (System.currentTimeMillis() / 1000L);
    }

    /** Whether the client showed a chunk after it was saved: what it showed is stored, so the chunk counts as read. */
    private static boolean shownSince(long pos, int savedAt, FarNodes store) {
        if (store.seen.canDiffer(pos, savedAt)) {
            return false;
        }
        store.markImported(pos, store.seen.isShowing(pos) ? now() : savedAt);
        return true;
    }

    private void read(CompoundTag saved, long pos, FarNodes store, long now) {
        CompoundTag tag = this.saved.upgraded(saved);
        upgraded += tag != saved ? 1 : 0;
        ChunkSource.Status status = this.saved.check(tag);
        if (status != ChunkSource.Status.COMPLETE) {
            notFull += status == ChunkSource.Status.NOT_FULL ? 1 : 0;
            notLit += status == ChunkSource.Status.NOT_LIT ? 1 : 0;
            return;
        }
        long start = System.nanoTime();
        List<CapturedSection> decoded = this.saved.decode(tag, ChunkPos.getX(pos), ChunkPos.getZ(pos), generation, decodeErrors);
        long decodedAt = System.nanoTime();
        decodeNanos += decodedAt - start;
        long newBefore = store.sessionNew;
        long changedBefore = store.sessionChanged;
        long unchangedBefore = store.sessionUnchanged;
        long onDiskBefore = store.unchangedOnDisk;
        for (CapturedSection section : decoded) {
            store.ingest(section, now);
        }
        sectionsNew += store.sessionNew - newBefore;
        sectionsChanged += store.sessionChanged - changedBefore;
        sectionsUnchanged += store.sessionUnchanged - unchangedBefore;
        sectionsOnDisk += store.unchangedOnDisk - onDiskBefore;
        storeNanos += System.nanoTime() - decodedAt;
        sections += decoded.size();
        complete++;
    }

    /** Something the player should know that came up since this was last asked, or null. */
    String notice() {
        if (!unlitTold && saved.unlit()) {
            unlitTold = true;
            return "Far terrain: nearly all of this world's saved chunks say they have no light, so they can't be read (a mod may save the light in its own way). "
                    + "Only the chunks you load are added";
        }
        if (auto && letGo && full != null && !letGoTold) {
            letGoTold = true;
            return "Far terrain: " + full + ", so only the chunks you load are added now, not the world's other saved chunks. "
                    + (full.equals(DiskRoom.NEARLY_FULL) ? "They follow once there is room again" : "They follow once you raise farStoreDiskMb in config/shaderscompanion-client.toml");
        }
        return null;
    }

    /** The command's import has read everything (the auto import never finishes: it stops with its store). */
    boolean finished() {
        return stopped || !auto && queue.isEmpty() && inFlight == 0;
    }

    double perSecond() {
        double seconds = (System.nanoTime() - startNanos) / 1.0e9;
        return seconds <= 0 ? 0 : done / seconds;
    }

    Progress progress(String end) {
        return new Progress(done, total, perSecond(), end);
    }

    /** The line for the chat and the log when it ends. */
    String summary(FarNodes store) {
        double seconds = (System.nanoTime() - startNanos) / 1.0e9;
        long lookups = store.hits - hitsAtStart + store.misses - missesAtStart;
        return String.format("Far store %s %s%s: %d of %d chunks in %.1f s (%.0f a second): %d complete, %d sections (%d new, %d changed, %d unchanged, %d of them "
                        + "by their stored hash alone); %d not saved, %d shown live this session, %d not complete, %d not lit, %d failed, %d upgraded, "
                        + "%d section decode errors; "
                        + "worker %.2f ms a chunk decoding, %.2f storing; cache hit rate %.1f%% (%d lookups, %d read from disk)",
                auto ? "auto import" : "import", stopped ? "stopped" : "done", full == null ? "" : " (" + full + ")", done, total, seconds, done / Math.max(1.0e-9, seconds), complete, sections, sectionsNew,
                sectionsChanged, sectionsUnchanged, sectionsOnDisk, missing, live, notFull, notLit,
                failed, upgraded, decodeErrors[0], complete == 0 ? 0.0 : decodeNanos / 1.0e6 / complete, complete == 0 ? 0.0 : storeNanos / 1.0e6 / complete,
                lookups == 0 ? 0.0 : 100.0 * (store.hits - hitsAtStart) / lookups, lookups, store.loads - loadsAtStart);
    }
}
