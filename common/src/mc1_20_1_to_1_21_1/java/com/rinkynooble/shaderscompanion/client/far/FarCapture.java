package com.rinkynooble.shaderscompanion.client.far;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.far.CapturedSection;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.PriorityQueue;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;

/**
 * The main thread's half of the far store: which sections wait to be copied, and the copying itself within a budget
 * of microseconds per frame. Sections are kept per chunk column with a due time: a chunk that loads is due 1 second
 * later (its light arrives after its blocks), a block or light change 1 second after the last change, at most 5 seconds
 * after the first (so a section that never stops changing is still copied), and a chunk that loaded is copied at most
 * 2 seconds after it loaded even while its light still changes (DESIGN's target: a loaded chunk in the far terrain
 * within 2 seconds; the light that arrives later copies it again). Each frame, due columns go into rings by
 * distance from the camera's chunk, and their sections are copied nearest first (nearest ring, then nearest section
 * height) until the budget is spent; a copy goes to the worker at once. A chunk is copied only while the client's light
 * engine has its light ({@link #lit}): without it every section, caves too, reads as full daylight. Main thread only.
 */
final class FarCapture {
    private static final long DELAY = 1_000_000_000L;
    private static final long MAX_DELAY = 5_000_000_000L;
    /** A chunk that loaded is copied at most this long after it loaded (M1c: with only MAX_DELAY, 38% took longer than 2 s in flight). */
    private static final long LOAD_MAX_DELAY = 2_000_000_000L;
    /**
     * Main-thread time per frame for copying the dirty sections of chunks that unload (their last copy) before the rest
     * are let go: with the frame's own budget it stays under the 1 ms a frame the design allows (a teleport right after
     * joining unloads a render distance of chunks never copied; the client barely showed them).
     */
    private static final long UNLOAD_ALLOWANCE = 800_000L;
    private static final int RINGS = 96;
    private static final java.lang.management.ThreadMXBean THREADS = java.lang.management.ManagementFactory.getThreadMXBean();

    /** A chunk column with sections waiting to be copied. */
    private static final class Column {
        final int x;
        final int z;
        final long[] dirty;
        int dirtyCount;
        long firstMark;
        /** When its chunk loaded, until its first copy after that (at most LOAD_MAX_DELAY later; dev checks record the delay). */
        long loadedAt;
        long due;
        /** The due time it was queued with (the waiting queue's order); due may have moved later since. */
        long queuedDue;
        boolean waiting;
        boolean ready;
        boolean removed;

        Column(int x, int z, int sections) {
            this.x = x;
            this.z = z;
            this.dirty = new long[(sections + 63) >> 6];
        }
    }

    private final ClientLevel level;
    private final int generation;
    private final Sink sink;
    private final int minSection;
    private final int sections;
    private final Long2ObjectOpenHashMap<Column> columns = new Long2ObjectOpenHashMap<>();
    /**
     * Columns waiting for their due time, earliest first (M1c: a plain queue in the order of marking held a column capped
     * at 2 seconds after its load behind one due later, by up to a second).
     */
    private final PriorityQueue<Column> waiting = new PriorityQueue<>(Comparator.comparingLong(c -> c.queuedDue));
    @SuppressWarnings("unchecked")
    private final ArrayList<Column>[] rings = new ArrayList[RINGS];
    private int ringX = Integer.MIN_VALUE;
    private int ringZ;
    private int readyColumns;

    /** Sections waiting to be copied. */
    int pendingSections;
    long sectionsCaptured;
    /** Dirty sections of unloading chunks not copied: the frame's unload allowance was spent, or they had no light. */
    long sectionsLost;
    private long captureNanos;
    private long unloadNanosThisFrame;
    /** Main-thread time spent outside {@link #frame} since the last frame (copies on unload), counted into the next. */
    private long outsideNanos;

    // The frame statistics, over windows of about a second
    private long windowStart;
    private long windowNanos;
    private long windowMax;
    private int windowFrames;
    double frameMicrosAverage;
    double frameMicrosMax;
    double sectionMicros;

    /** Dev checks: every frame's main-thread nanoseconds while recording (null when not). */
    long[] recorded;
    int recordedFrames;
    long recordedFrom;
    long recordedLostFrom;
    /** Dev checks: while recording, the time from each chunk's load to its first copy, in nanoseconds. */
    long[] recordedLoads;
    int recordedLoadCount;

    // The join: from the start until the backlog first empties
    private long joinStart;
    private long joinSections;
    private int joinFrames;
    private long joinNanos;
    private long joinMax;

    /** Where the copies go: the store's worker. */
    interface Sink {
        void section(CapturedSection section);

        /**
         * A column copied from before isn't loaded any more; it was last seen so at this time (seconds since 1970).
         * {@code whole}: every change until then was copied.
         */
        void left(long column, int seconds, boolean whole);
    }

    /** How often the columns copied from are looked at for ones no longer loaded (nanoseconds). */
    private static final long SWEEP_INTERVAL = 2_000_000_000L;
    /** The columns copied from that were loaded when last looked at, and when that was. */
    private final LongOpenHashSet shown = new LongOpenHashSet();
    private long sweptAt;
    private int sweptSeconds = now();

    FarCapture(ClientLevel level, int generation, Sink sink) {
        this.level = level;
        this.generation = generation;
        this.sink = sink;
        this.minSection = level.getMinSection();
        this.sections = level.getSectionsCount();
        for (int i = 0; i < RINGS; i++) {
            rings[i] = new ArrayList<>();
        }
        joinStart = System.nanoTime();
    }

    ClientLevel level() {
        return level;
    }

    /** A section's blocks or light changed. */
    void markSection(int x, int y, int z) {
        int index = y - minSection;
        if (index < 0 || index >= sections) {
            return;
        }
        Column column = column(x, z);
        mark(column, index);
        schedule(column, System.nanoTime());
    }

    /** A chunk loaded: all its sections. */
    void markChunk(int x, int z) {
        Column column = column(x, z);
        if (column.loadedAt == 0) {
            column.loadedAt = System.nanoTime();
        }
        for (int i = 0; i < sections; i++) {
            mark(column, i);
        }
        schedule(column, System.nanoTime());
    }

    private Column column(int x, int z) {
        long key = ChunkPos.asLong(x, z);
        Column column = columns.get(key);
        if (column == null) {
            column = new Column(x, z, sections);
            column.firstMark = System.nanoTime();
            columns.put(key, column);
        }
        return column;
    }

    private void mark(Column column, int index) {
        long bit = 1L << (index & 63);
        if ((column.dirty[index >> 6] & bit) == 0) {
            column.dirty[index >> 6] |= bit;
            column.dirtyCount++;
            pendingSections++;
        }
    }

    private void schedule(Column column, long now) {
        column.due = Math.min(now + DELAY, column.firstMark + MAX_DELAY);
        if (column.loadedAt != 0) {
            column.due = Math.min(column.due, column.loadedAt + LOAD_MAX_DELAY);
        }
        if (!column.waiting && !column.ready) {
            column.waiting = true;
            column.queuedDue = column.due;
            waiting.add(column);
        }
    }

    /**
     * Whether the light engine has the light of a chunk column: not before its light arrives, some time after its blocks,
     * and not once it was taken away. After a teleport the client can keep a chunk whose light is gone (the server's word
     * to forget it names a chunk out of its range, which the chunk cache then leaves where it is) and show it again when
     * the player comes nearer.
     */
    private boolean lit(int x, int z) {
        return level.getLightEngine().lightOnInSection(SectionPos.of(x, minSection, z));
    }

    /** A chunk unloads: its dirty sections are copied now, the last copy the client will see (within the frame's allowance). */
    void chunkUnloaded(LevelChunk chunk) {
        Column column = columns.remove(ChunkPos.asLong(chunk.getPos().x, chunk.getPos().z));
        if (column == null) {
            return;
        }
        column.removed = true;
        long start = System.nanoTime();
        boolean lit = lit(column.x, column.z);
        boolean whole = true;
        for (int i = 0; i < sections; i++) {
            if ((column.dirty[i >> 6] & 1L << (i & 63)) != 0) {
                if (lit && unloadNanosThisFrame + System.nanoTime() - start < UNLOAD_ALLOWANCE) {
                    capture(chunk, i);
                } else {
                    sectionsLost++;
                    whole = false;
                }
            }
        }
        pendingSections -= column.dirtyCount;
        column.dirtyCount = 0;
        left(column, now(), whole);
        long nanos = System.nanoTime() - start;
        unloadNanosThisFrame += nanos;
        outsideNanos += nanos;
    }

    private static int now() {
        return (int) (System.currentTimeMillis() / 1000L);
    }

    /** A column is no longer loaded: told once, if it was copied from. */
    private void left(Column column, int seconds, boolean whole) {
        long key = ChunkPos.asLong(column.x, column.z);
        if (shown.remove(key)) {
            sink.left(key, seconds, whole);
        }
    }

    /**
     * Tells the sink which columns copied from aren't loaded any more, and had nothing left to copy at their unload. The
     * game doesn't send an unload event for every chunk it lets go (after a teleport, or when the render distance
     * shrinks), so they are looked up now and then.
     */
    private void sweep(long start) {
        if (start - sweptAt < SWEEP_INTERVAL) {
            return;
        }
        for (LongIterator it = shown.iterator(); it.hasNext(); ) {
            long key = it.nextLong();
            if (level.getChunkSource().getChunk(ChunkPos.getX(key), ChunkPos.getZ(key), false) == null) {
                Column column = columns.get(key);
                it.remove();
                sink.left(key, sweptSeconds, column == null || column.dirtyCount == 0);
            }
        }
        sweptAt = start;
        sweptSeconds = now();
    }

    /** Copies due sections nearest the camera first until the budget is spent (called once a frame). */
    void frame(int cameraSectionX, int cameraSectionY, int cameraSectionZ, long budgetNanos) {
        // Dev checks: the thread's processor time too, outside the timed part (a pause for the garbage collector or the
        // system adds wall time, not processor time)
        long cpuStart = recorded != null ? THREADS.getCurrentThreadCpuTime() : 0;
        long start = System.nanoTime();
        unloadNanosThisFrame = 0;
        int capturedBefore = (int) sectionsCaptured;
        sweep(start);
        if (cameraSectionX != ringX || cameraSectionZ != ringZ) {
            rebucket(cameraSectionX, cameraSectionZ);
        }
        long rebucketed = System.nanoTime();
        while (!waiting.isEmpty() && waiting.peek().queuedDue <= start) {
            Column column = waiting.poll();
            column.waiting = false;
            if (column.removed) {
                continue;
            }
            if (column.due > start) {
                // Marked again since it was queued: back in line with its new due time
                column.waiting = true;
                column.queuedDue = column.due;
                waiting.add(column);
                continue;
            }
            addReady(column);
        }
        // Copies at unload since the last frame came out of this frame's budget
        long queued = System.nanoTime();
        serve(cameraSectionY, start, budgetNanos - outsideNanos);
        long end = System.nanoTime();
        long nanos = end - start + outsideNanos;
        if (recorded != null && nanos > 1_000_000L) {
            // Dev checks: what a frame over 1 ms spent its time on
            long cpu = THREADS.getCurrentThreadCpuTime() - cpuStart;
            ShadersCompanion.LOGGER.info("Shaders Companion far store: a frame took {} us ({} us of processor time, measured around it): {} us copying at unload "
                            + "before it, {} us sorting rings, {} us due columns, {} us copying ({} sections; {} columns waiting, {} ready)", nanos / 1000, cpu / 1000,
                    outsideNanos / 1000, (rebucketed - start) / 1000, (queued - rebucketed) / 1000, (end - queued) / 1000, (int) sectionsCaptured - capturedBefore,
                    waiting.size(), readyColumns);
        }
        outsideNanos = 0;
        account(nanos, (int) sectionsCaptured - capturedBefore, start);
    }

    private void serve(int cameraSectionY, long start, long budgetNanos) {
        if (readyColumns == 0) {
            return;
        }
        int cameraIndex = Math.max(0, Math.min(sections - 1, cameraSectionY - minSection));
        for (int d = 0; d < RINGS && readyColumns > 0; d++) {
            ArrayList<Column> ring = rings[d];
            while (!ring.isEmpty()) {
                if (System.nanoTime() - start >= budgetNanos) {
                    return;
                }
                Column column = ring.get(ring.size() - 1);
                if (column.removed || column.due > start) {
                    ring.remove(ring.size() - 1);
                    readyColumns--;
                    column.ready = false;
                    if (!column.removed) {
                        // Marked again after it became due: wait for its light to settle
                        column.waiting = true;
                        column.queuedDue = column.due;
                        waiting.add(column);
                    }
                    continue;
                }
                LevelChunk chunk = level.getChunkSource().getChunk(column.x, column.z, false);
                if (chunk == null) {
                    // Gone without an unload event (the render distance shrank): nothing left to copy
                    left(column, sweptSeconds, false);
                    drop(ring, column);
                    continue;
                }
                if (!lit(column.x, column.z)) {
                    if (column.loadedAt == 0) {
                        // Copied before, its light gone since: the copy with its light stays
                        drop(ring, column);
                        continue;
                    }
                    // Its light hasn't arrived yet: looked at again later
                    ring.remove(ring.size() - 1);
                    readyColumns--;
                    column.ready = false;
                    column.waiting = true;
                    column.due = start + DELAY;
                    column.queuedDue = column.due;
                    waiting.add(column);
                    continue;
                }
                // A later change waits its delay from now, not from the first mark of this round
                column.firstMark = start;
                if (column.loadedAt != 0) {
                    if (recordedLoads != null && recordedLoadCount < recordedLoads.length) {
                        recordedLoads[recordedLoadCount++] = start - column.loadedAt;
                    }
                    column.loadedAt = 0;
                }
                // Sections nearest the camera's height first
                for (int step = 0; step < 2 * sections && column.dirtyCount > 0; step++) {
                    int i = cameraIndex + ((step & 1) == 0 ? step >> 1 : -(step + 1 >> 1));
                    if (i < 0 || i >= sections || (column.dirty[i >> 6] & 1L << (i & 63)) == 0) {
                        continue;
                    }
                    if (System.nanoTime() - start >= budgetNanos) {
                        return;
                    }
                    column.dirty[i >> 6] &= ~(1L << (i & 63));
                    column.dirtyCount--;
                    pendingSections--;
                    capture(chunk, i);
                }
                if (column.dirtyCount == 0) {
                    drop(ring, column);
                }
            }
        }
    }

    private void drop(ArrayList<Column> ring, Column column) {
        ring.remove(ring.size() - 1);
        readyColumns--;
        column.ready = false;
        column.removed = true;
        pendingSections -= column.dirtyCount;
        column.dirtyCount = 0;
        columns.remove(ChunkPos.asLong(column.x, column.z));
    }

    private void capture(LevelChunk chunk, int index) {
        long start = System.nanoTime();
        sink.section(CapturedSection.capture(level, chunk, index, generation));
        shown.add(chunk.getPos().toLong());
        long nanos = System.nanoTime() - start;
        captureNanos += nanos;
        sectionsCaptured++;
        sectionMicros = sectionMicros == 0 ? nanos / 1.0e3 : sectionMicros * 0.99 + nanos / 1.0e3 * 0.01;
    }

    private void addReady(Column column) {
        int d = Math.min(RINGS - 1, Math.max(Math.abs(column.x - ringX), Math.abs(column.z - ringZ)));
        rings[d].add(column);
        column.ready = true;
        readyColumns++;
    }

    /** The camera entered another chunk column: the ready columns sorted into rings around it again. */
    private void rebucket(int x, int z) {
        ringX = x;
        ringZ = z;
        if (readyColumns == 0) {
            return;
        }
        ArrayList<Column> all = new ArrayList<>(readyColumns);
        for (ArrayList<Column> ring : rings) {
            all.addAll(ring);
            ring.clear();
        }
        readyColumns = 0;
        for (Column column : all) {
            addReady(column);
        }
    }

    private void account(long nanos, int captured, long now) {
        if (recorded != null) {
            if (recordedFrames == recorded.length) {
                recorded = java.util.Arrays.copyOf(recorded, recorded.length * 2);
            }
            recorded[recordedFrames++] = nanos;
        }
        windowNanos += nanos;
        windowMax = Math.max(windowMax, nanos);
        windowFrames++;
        if (now - windowStart >= 1_000_000_000L) {
            frameMicrosAverage = windowNanos / 1.0e3 / Math.max(1, windowFrames);
            frameMicrosMax = windowMax / 1.0e3;
            windowStart = now;
            windowNanos = 0;
            windowMax = 0;
            windowFrames = 0;
        }
        if (joinStart != 0) {
            joinFrames++;
            joinNanos += nanos;
            joinMax = Math.max(joinMax, nanos);
            joinSections += captured;
            if (pendingSections == 0 && joinSections > 0) {
                ShadersCompanion.LOGGER.info("Shaders Companion far store: captured {} sections in {} ms over {} frames, {} ms of main-thread time (at most {} us in a frame, {} us a section; {} lost at unload)",
                        joinSections, (now - joinStart) / 1_000_000, joinFrames, String.format("%.1f", joinNanos / 1.0e6), joinMax / 1000,
                        String.format("%.1f", sectionMicros), sectionsLost);
                joinStart = 0;
            }
        }
    }

    /** Microseconds of main-thread time per section copied, over everything so far. */
    double averageSectionMicros() {
        return sectionsCaptured == 0 ? 0 : captureNanos / 1.0e3 / sectionsCaptured;
    }
}
