package com.rinkynooble.shaderscompanion.client.far;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.compat.ChunkCoords;
import com.rinkynooble.shaderscompanion.far.CapturedSection;
import com.rinkynooble.shaderscompanion.far.ColumnWire;
import com.rinkynooble.shaderscompanion.far.net.FarNet;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import java.util.List;
import net.minecraft.world.level.ChunkPos;

/**
 * The far terrain a server sends ({@link FarLink}), the worker's side: one per store, while the server shares. It
 * answers the server's offers (a column is wanted when it lies within the radius of where the player is now, the
 * client hasn't shown it live this session, the store doesn't already hold the copy saved at that time, within
 * {@link ColumnWire#SAVE_SLACK}, and the disk allows: {@link DiskRoom}), and stores the columns it wanted exactly as
 * the import stores saved chunks ({@link FarNodes#ingest}, so a section unchanged by its hash writes nothing). A column
 * it didn't ask for, or that
 * fails a check ({@link ColumnWire#decode}), is dropped whole. Every column's bytes are acknowledged once handled,
 * which lets the server send the next ones: the server can't send faster than this worker stores.
 * <p>
 * Disk: what one server's stores take together (all its worlds and dimensions, {@code mp-<address>*}) is capped by
 * {@code farServerDiskMb}; past it, or while the disk is nearly full, nothing more is asked for and the server is told to
 * stop. After a nearly full disk it is asked again once there is room ({@link FarLink}).
 */
final class FarFeed {
    /** Columns asked for and not arrived yet, at most (an offer past it is answered with nothing). */
    static final int MAX_WANTED = 2048;

    final int epoch;
    private final ColumnWire.Expect expect;
    private final DiskRoom room;
    private final Long2IntOpenHashMap wanted = new Long2IntOpenHashMap();
    private boolean stopSent;

    // Statistics (worker thread; published by FarWorker)
    long offered;
    long asked;
    long received;
    long receivedBytes;
    long notComplete;
    long rejected;
    long unasked;
    long liveSkipped;
    long liveAtOffer;
    /** Asked for although a copy of it was sent before (saved again since). */
    long askedAgain;
    String lastRejection;

    FarFeed(int epoch, ColumnWire.Expect expect, DiskRoom room) {
        this.epoch = epoch;
        this.expect = expect;
        this.room = room;
        wanted.defaultReturnValue(Integer.MIN_VALUE);
    }

    /** Why nothing more is asked for, or null: the server's disk cap, or a nearly full disk. */
    String full(FarNodes store, long now) {
        return store.stored.disk == null ? "the far store has no disk" : room.full(store.stored.disk.fileBytes, now);
    }

    /**
     * An offer (worker thread): the bits of the columns wanted, for the main thread to send. {@code centerX}, {@code
     * centerZ}: the player's chunk now; {@code radius}: the client's in chunks.
     */
    FarNet.Want offer(FarNodes store, FarNet.Offer offer, int centerX, int centerZ, int radius, long now) {
        long[] bits = new long[(offer.chunks().length + 63) / 64];
        offered += offer.chunks().length;
        if (full(store, now) == null) {
            long r = radius + 2L;
            for (int i = 0; i < offer.chunks().length && wanted.size() < MAX_WANTED; i++) {
                long pos = offer.chunks()[i];
                long dx = ChunkPos.getX(pos) - centerX;
                long dz = ChunkPos.getZ(pos) - centerZ;
                if (dx * dx + dz * dz > r * r || ColumnWire.sameSave(store.servedAt.get(pos), offer.stamps()[i])) {
                    continue;
                }
                if (store.seen.shown(pos)) {
                    // Shown live this session: not asked for now, and not stamped either (the client may have left
                    // it before this save, so the next join asks for it once)
                    liveAtOffer++;
                    continue;
                }
                bits[i >> 6] |= 1L << (i & 63);
                wanted.put(pos, offer.stamps()[i]);
                asked++;
                if (store.servedAt.containsKey(pos)) {
                    askedAgain++;
                }
            }
        }
        return new FarNet.Want(epoch, offer.id(), bits);
    }

    /** Why the server should be told to stop now, or null (told once). A store without its disk waits for it instead. */
    String stopNow(FarNodes store, long now) {
        if (stopSent || store.stored.disk == null) {
            return null;
        }
        String full = full(store, now);
        stopSent = full != null;
        return full;
    }

    /** A column arrived (worker thread): stored when it was asked for and reads cleanly. */
    void column(FarNodes store, FarNet.Column column, long now) {
        long pos = ChunkCoords.pack(column.x(), column.z());
        int askedStamp = wanted.get(pos);
        if (askedStamp == Integer.MIN_VALUE) {
            unasked++;
            return;
        }
        // A column asked for twice (offered, then saved again meanwhile) waits for the later one too; either is read
        // at the time it is sent, so both are current
        if (askedStamp == column.stamp()) {
            wanted.remove(pos);
        }
        if (column.data().length == 0) {
            // Not complete on the server: nothing to store, and not asked for again until it is saved again
            notComplete++;
            store.markServed(pos, column.stamp());
            return;
        }
        if (store.seen.shown(pos)) {
            // Shown live meanwhile: what the client saw is as new as this save, and stored (not asked for again)
            liveSkipped++;
            store.markServed(pos, column.stamp());
            return;
        }
        List<CapturedSection> sections;
        try {
            sections = ColumnWire.decode(column.data(), column.x(), column.z(), store.generation, expect);
        } catch (ColumnWire.Rejected e) {
            rejected++;
            if (lastRejection == null || rejected % 100 == 1) {
                ShadersCompanion.LOGGER.warn("Shaders Companion far terrain: turned down the server's column {}, {}: {}", column.x(), column.z(), e.getMessage());
            }
            lastRejection = e.getMessage();
            return;
        }
        for (CapturedSection section : sections) {
            store.ingest(section, now);
        }
        store.markServed(pos, column.stamp());
        received++;
        receivedBytes += column.data().length;
    }

    /** The status line's part (worker thread). */
    String status(FarNodes store) {
        String full = full(store, System.nanoTime());
        return String.format("%d columns stored (%.1f MB from the server), %d not complete on the server, %d waiting; %d offered, %d asked for (%d saved again since sent), %d already shown live%s%s%s",
                received, receivedBytes / 1048576.0, notComplete, wanted.size(), offered, asked, askedAgain, liveAtOffer + liveSkipped, rejected > 0 ? ", " + rejected + " turned down (" + lastRejection + ")" : "",
                unasked > 0 ? ", " + unasked + " not asked for (dropped)" : "", full != null ? "; paused: " + full : "");
    }
}
