package com.rinkynooble.shaderscompanion.server;

import com.rinkynooble.shaderscompanion.compat.ChunkCoords;
import com.rinkynooble.shaderscompanion.compat.ServerCalls;
import com.rinkynooble.shaderscompanion.far.ChunkSource;
import com.rinkynooble.shaderscompanion.far.ColumnWire;
import com.rinkynooble.shaderscompanion.far.net.FarNet;
import it.unimi.dsi.fastutil.ints.IntArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.Long2IntLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;

/**
 * One player's far terrain sharing for the level they are in ({@link FarShare}): reset by every hello (joining, a
 * dimension change, a respawn), started by the client's reply. Owned by the server thread, but for the two queues the
 * worker fills ({@link #plans}, {@link #ready}) and the reads in flight. What it holds is bounded: the plan by the
 * radius (walked with a cursor, at most {@link #MAX_EXAMINED} entries a tick), the pushes by {@link #MAX_PUSHES}, the
 * offer and the columns of a timed-out one by {@link FarNet#MAX_OFFER}, the wanted columns by {@link #MAX_WANTED}, the
 * packed ones by {@link #MAX_READY}; only {@link #offered} grows, with every column offered in the level (until the next
 * hello). What a client sends can only pick from the one offer it was sent, so a client can never make the server read
 * anything it didn't offer.
 */
final class ShareSession {
    /** Columns wanted but not read yet, at most (the next offer waits while more wait). */
    static final int MAX_WANTED = 512;
    /** Columns packed and waiting to be sent, at most (reads wait while more wait). */
    static final int MAX_READY = 32;
    /** Reads of one player in flight, at most. */
    static final int MAX_READS = 16;
    /** Saved chunks waiting to be offered as pushes (new or changed), at most. */
    static final int MAX_PUSHES = 4096;
    /** A column is offered again as changed at most this often, in seconds (a farm saves every 10 s). */
    static final int PUSH_INTERVAL = 30;
    /** The player moved this many chunks from where the offers were planned: planned again. */
    static final int REPLAN_CHUNKS = 8;
    /** Columns are sent from this long after the reply, so the game's own chunks load first (nanoseconds). */
    static final long START_DELAY = 3_000_000_000L;
    /** Replies that start sending, at most this often (nanoseconds). */
    static final long REPLY_INTERVAL = 5_000_000_000L;
    /** An offer not answered for this long is given up, its columns offered again (nanoseconds). */
    static final long OFFER_TIMEOUT = 30_000_000_000L;
    /** Plan entries looked at for one offer, at most (the rest wait for the next tick). */
    static final int MAX_EXAMINED = 8192;

    /** A plan from the worker: the saved columns around a centre, nearest first, with their save times. */
    record Plan(int epoch, int centerX, int centerZ, long[] chunks, int[] stamps) {
    }

    /** A packed column from the worker (empty data: not complete or not saved after all, or {@link ShareWorker#NOT_READ}). */
    record Ready(int epoch, long pos, int stamp, byte[] data) {
    }

    /** What the server shares of a level with its players: whether at all, and the most it gives (chunks, KB a second). */
    record Terms(boolean shares, int radius, int kbps) {
    }

    final java.util.UUID id;
    ServerPlayer player;
    /** The player's chunk, as of this tick ({@link #moved}). */
    int chunkX;
    int chunkZ;
    /** Read by the worker, which leaves out what an older epoch asked for. */
    volatile int epoch;
    ResourceKey<Level> dimension;
    ChunkSource saved;
    /** What the last hello offered. */
    Terms terms;
    boolean accepted;
    int radius;
    long bytesPerSecond;
    long window;
    long acceptedAt;
    /** The last reply that started sending (a client can't restart the planning more often than {@link #REPLY_INTERVAL}). */
    long lastReplyAt;
    int lastReplyEpoch = -1;

    // Planning
    boolean planning;
    int planCenterX;
    int planCenterZ;
    /** The newest plan, offered from {@link #planAt} on (null: none). */
    Plan plan;
    int planAt;
    /** The columns of an offer that timed out, offered again after the pushes, with their save times. */
    final LongArrayFIFOQueue again = new LongArrayFIFOQueue();
    final IntArrayFIFOQueue againStamps = new IntArrayFIFOQueue();
    /** What was offered this level, by column: the save time it was offered with. */
    final Long2IntOpenHashMap offered = new Long2IntOpenHashMap();
    /** New and changed columns to offer before the plan's, with their save times. */
    final Long2IntLinkedOpenHashMap pushes = new Long2IntLinkedOpenHashMap();

    // The offer out
    int offerId;
    long[] offerChunks;
    int[] offerStamps;
    long offerSentAt;

    // Wanted, read, sent
    final LongArrayFIFOQueue wanted = new LongArrayFIFOQueue();
    final IntArrayFIFOQueue wantedStamps = new IntArrayFIFOQueue();
    final AtomicInteger reads = new AtomicInteger();
    final ConcurrentLinkedQueue<Plan> plans = new ConcurrentLinkedQueue<>();
    final ConcurrentLinkedQueue<Ready> ready = new ConcurrentLinkedQueue<>();
    long inFlight;
    double tokens;
    long lastRefill;

    // Statistics for /farshare
    long columnsSent;
    long bytesSent;
    long notComplete;
    long offeredTotal;
    long wantedTotal;
    long pushesOffered;
    int lastPlan = -1;
    long ticked;
    long skippedNotFar;
    long skippedOffered;
    long notRead;
    /** Whether the log has said that this player takes far terrain. */
    boolean logged;

    ShareSession(java.util.UUID id) {
        this.id = id;
        offered.defaultReturnValue(Integer.MIN_VALUE);
    }

    /** A new hello: everything of the level before is let go (what the worker still sends back carries the old epoch). */
    void reset(ServerPlayer player, ChunkSource saved, Terms terms) {
        this.player = player;
        this.epoch++;
        this.dimension = player.level().dimension();
        this.saved = saved;
        this.terms = terms;
        moved();
        stopSending();
        planning = false;
        plans.clear();
        inFlight = 0;
        tokens = 0;
    }

    /**
     * The client stopped taking far terrain for this level: nothing more is offered or sent until it replies again (or the
     * next hello). What was offered is forgotten, so a new reply offers the whole radius again: the client may have reset
     * its far store meanwhile ({@code far reset}), and it turns down what it already holds.
     */
    void stopSending() {
        accepted = false;
        plan = null;
        planAt = 0;
        again.clear();
        againStamps.clear();
        offered.clear();
        pushes.clear();
        offerChunks = null;
        offerStamps = null;
        wanted.clear();
        wantedStamps.clear();
        ready.clear();
    }

    /** Whether the reply came so lately that the game's own chunks are still loading: nothing is offered or sent yet. */
    boolean starting(long now) {
        return now - acceptedAt < START_DELAY;
    }

    /** Takes the player's place (each tick). */
    void moved() {
        chunkX = ChunkCoords.x(player.chunkPosition());
        chunkZ = ChunkCoords.z(player.chunkPosition());
    }

    /**
     * Whether a column is far terrain for the player: inside the radius (a circle) and outside the game's own chunks, less
     * two chunks (the client may hold the outer ring without having stored it; it turns down what it holds itself).
     */
    boolean farFor(long pos, int viewDistance) {
        int cx = ChunkPos.getX(pos);
        int cz = ChunkPos.getZ(pos);
        long dx = cx - chunkX;
        long dz = cz - chunkZ;
        if (dx * dx + dz * dz > (long) radius * radius) {
            return false;
        }
        return !ServerCalls.inView(cx, cz, chunkX, chunkZ, Math.max(1, viewDistance - 2));
    }

    /** A new or changed column of the player's level, saved now: offered before the plan's (at most {@link #MAX_PUSHES} wait). */
    void push(long pos, int stamp) {
        if (pushes.containsKey(pos) || pushes.size() < MAX_PUSHES) {
            pushes.put(pos, stamp);
        }
    }

    /** A new plan from the worker: offered from its start (the one before is dropped). */
    void newPlan(Plan next) {
        plan = next;
        planAt = 0;
        planning = false;
        lastPlan = next.chunks().length;
    }

    /** Columns of the plan not looked at yet, the pushes and the columns to offer again. */
    int toOffer() {
        return (plan == null ? 0 : plan.chunks().length - planAt) + pushes.size() + again.size();
    }

    /**
     * The next offer: pushes first (each at most every {@link #PUSH_INTERVAL} seconds), then the columns of an offer
     * that timed out, then the plan's columns (at most {@link #MAX_EXAMINED} of them looked at), each only if it is far
     * terrain for the player now and not offered before with that save time (within {@link ColumnWire#SAVE_SLACK} for
     * the plan's, whose times are the region files'). Null when none is due.
     */
    FarNet.Offer nextOffer(int viewDistance, int nowSeconds) {
        long[] chunks = new long[FarNet.MAX_OFFER];
        int[] stamps = new int[FarNet.MAX_OFFER];
        int n = 0;
        if (!pushes.isEmpty()) {
            var it = pushes.long2IntEntrySet().fastIterator();
            while (it.hasNext() && n < FarNet.MAX_OFFER) {
                var e = it.next();
                // Both read before the entry is removed: removing moves another one into its place
                long pos = e.getLongKey();
                int stamp = e.getIntValue();
                int last = offered.get(pos);
                if (last != Integer.MIN_VALUE && nowSeconds - last < PUSH_INTERVAL) {
                    // Offered not long ago: it waits (the newest save time kept)
                    continue;
                }
                it.remove();
                if (farFor(pos, viewDistance) && last != stamp) {
                    chunks[n] = pos;
                    stamps[n++] = stamp;
                    offered.put(pos, stamp);
                    pushesOffered++;
                }
            }
        }
        while (n < FarNet.MAX_OFFER && !again.isEmpty()) {
            long pos = again.dequeueLong();
            int stamp = againStamps.dequeueInt();
            if (offered.get(pos) != stamp && farFor(pos, viewDistance)) {
                chunks[n] = pos;
                stamps[n++] = stamp;
                offered.put(pos, stamp);
            }
        }
        Plan p = plan;
        int examined = 0;
        while (n < FarNet.MAX_OFFER && p != null && planAt < p.chunks().length && examined++ < MAX_EXAMINED) {
            long pos = p.chunks()[planAt];
            int stamp = p.stamps()[planAt++];
            if (ColumnWire.sameSave(offered.get(pos), stamp)) {
                skippedOffered++;
                continue;
            }
            if (!farFor(pos, viewDistance)) {
                skippedNotFar++;
                continue;
            }
            chunks[n] = pos;
            stamps[n++] = stamp;
            offered.put(pos, stamp);
        }
        if (p != null && planAt >= p.chunks().length) {
            plan = null;
        }
        if (n == 0) {
            return null;
        }
        offerId++;
        offerChunks = java.util.Arrays.copyOf(chunks, n);
        offerStamps = java.util.Arrays.copyOf(stamps, n);
        offeredTotal += n;
        return new FarNet.Offer(epoch, offerId, offerChunks, offerStamps);
    }

    /**
     * The client's answer to the offer out: its wanted columns join the reads' queue. One it turned down counts as
     * offered (it has it), unless the player has left it behind meanwhile: then it is offered again when they are back.
     */
    void want(FarNet.Want message, int viewDistance) {
        if (offerChunks == null || message.id() != offerId) {
            return;
        }
        for (int i = 0; i < offerChunks.length; i++) {
            if (message.wants(i)) {
                wanted.enqueue(offerChunks[i]);
                wantedStamps.enqueue(offerStamps[i]);
                wantedTotal++;
            } else if (!farFor(offerChunks[i], viewDistance)) {
                notOffered(offerChunks[i], offerStamps[i]);
            }
        }
        offerChunks = null;
        offerStamps = null;
    }

    /** A column offered with this save time no longer counts as offered: a later plan offers it again. */
    void notOffered(long pos, int stamp) {
        if (offered.get(pos) == stamp) {
            offered.remove(pos);
        }
    }

    boolean offerOut() {
        return offerChunks != null;
    }

    /**
     * The offer out went unanswered: its columns no longer count as offered, and are offered again after the pushes (as
     * many as one offer holds wait for that; the rest come with the next plan).
     */
    void offerTimedOut() {
        for (int i = 0; i < offerChunks.length; i++) {
            notOffered(offerChunks[i], offerStamps[i]);
            if (again.size() < FarNet.MAX_OFFER) {
                again.enqueue(offerChunks[i]);
                againStamps.enqueue(offerStamps[i]);
            }
        }
        offerChunks = null;
        offerStamps = null;
    }
}
