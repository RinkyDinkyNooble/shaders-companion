package com.rinkynooble.shaderscompanion.client.far;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import it.unimi.dsi.fastutil.longs.Long2ByteMap;
import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.DataFormatException;

/**
 * Every stored node outside the cache ({@link FarNodes}): encoded in memory while it waits to be written, then in the
 * region files ({@link FarDisk}). Reads look at the waiting ones first. The waiting nodes are written together, when
 * there are many of them, every few seconds and when the store closes.
 * <p>
 * This is also where a disk that fails is dealt with, so that it never stops the far terrain:
 * <ul>
 * <li>A node that can't be read counts as not stored. One made in its place is marked partial, and what it doesn't know
 * is filled from the stored copy when it is written. The unread ones are tried again from time to time, and the owner
 * told once they can be read ({@link Owner#readableAgain}).</li>
 * <li>Nodes that can't be written keep waiting here and are tried again, first after 10 seconds, then after twice as
 * long each time, at most 5 minutes. The player is told once when it goes on failing, and once when it works again.</li>
 * <li>While nothing can be written, and in a store without a disk, the waiting nodes take at most
 * {@link #memoryBytes}; past it the finest level goes first, the ones stored longest ago first.</li>
 * </ul>
 * Worker thread only.
 */
final class StoredNodes {
    /** The waiting nodes are written once they take this much. */
    static final long BATCH_BYTES = 16L << 20;
    /** Failed writes in a row after which the player is told (half a minute). */
    private static final int TELL_AFTER = 3;
    /** Unread nodes remembered, at most. */
    private static final int MAX_UNREAD = 1 << 16;

    /** Who these nodes belong to. */
    interface Owner {
        /** A node that couldn't be read can be read now. */
        void readableAgain(long key);

        /** A waiting node was given up for lack of memory. */
        void dropped(long key, EncodedNode node);

        /** A line for the chat. */
        void tell(String line);

        /** Adds the coarser nodes whose changes aren't in what is stored yet ({@link StoreJournal}). */
        void unfinished(Long2ByteMap unfinished);

        /** The world's game time now, or {@link StoreJournal#NO_TIME}. */
        long worldTime();
    }

    /** When to try again: 10 seconds after a failure, twice as long after each further one, at most 5 minutes. */
    private static final class Retry {
        private static final long FIRST = 10_000_000_000L;
        private static final long LONGEST = 300_000_000_000L;
        int failures;
        long at;

        void failed(long now) {
            at = now + Math.min(LONGEST, FIRST << Math.min(failures, 10));
            failures++;
        }

        boolean due(long now) {
            return failures == 0 || now - at >= 0;
        }
    }

    /** The store's files, or null when it is kept in memory only. */
    final FarDisk disk;
    private final Owner owner;
    private final NodeCodec codec = new NodeCodec(NodeCodec.DEFAULT_LEVEL);
    /** By level, the nodes not written yet, the one stored longest ago first. */
    private final List<Long2ObjectLinkedOpenHashMap<EncodedNode>> waiting = new ArrayList<>();
    private long waitingBytes;
    /** The most they take while they can't be written. */
    long memoryBytes = 64L << 20;
    private final Retry writing = new Retry();
    private final Retry reading = new Retry();
    /** Stored nodes that couldn't be read. */
    private final LongLinkedOpenHashSet unread = new LongLinkedOpenHashSet();
    /** The last look-up found the disk failing. */
    private boolean lastUnread;
    private boolean told;
    private String writeError;
    private boolean readErrorLogged;
    /** The unfinished nodes as the journal has them (null: it wasn't written yet). */
    private Long2ByteMap journaled;

    // Statistics
    long encodes;
    long encodeNanos;
    long decodes;
    long decodeNanos;
    long readNanos;
    /** Nodes read without decoding them ({@link #encoded}, for the mesher), and the time it took. */
    long rawReads;
    long rawReadNanos;
    long batches;
    long batchNodes;
    long writeNanos;
    long batchMaxNanos;

    StoredNodes(FarDisk disk, Owner owner) {
        this.disk = disk;
        this.owner = owner;
        for (int level = 0; level < Node.LEVELS; level++) {
            waiting.add(new Long2ObjectLinkedOpenHashMap<>());
        }
    }

    /** Why nothing is written at the moment, for the status line; null while the disk works (or there is none). */
    String trouble() {
        return told ? writeError : null;
    }

    boolean nothingWaits() {
        return waitingBytes == 0;
    }

    /** Whether so much waits that it should be written now (not while writing fails: then when the next try is due). */
    boolean batchFull(long now) {
        return disk != null && waitingBytes >= BATCH_BYTES && writing.due(now);
    }

    /** Whether the last write failed. */
    boolean failing() {
        return writing.failures > 0;
    }

    /** Whether a write may be tried now. */
    boolean writable(long now) {
        return disk != null && writing.due(now);
    }

    /** Nanoseconds until unread nodes are tried again (Long.MAX_VALUE: there are none). */
    long nanosUntilWork(long now) {
        return unread.isEmpty() ? Long.MAX_VALUE : Math.max(0, reading.at - now);
    }

    /** Nanoseconds until a write that failed is tried again (0: none did, or now). */
    long nanosUntilWrite(long now) {
        return writing.failures == 0 ? 0 : Math.max(0, writing.at - now);
    }

    // Reading

    /** A stored node as it is stored, without decoding it; null when none is stored or it can't be read. */
    EncodedNode encoded(long key) {
        long start = System.nanoTime();
        EncodedNode node = fetch(key);
        rawReads++;
        rawReadNanos += System.nanoTime() - start;
        return node;
    }

    private EncodedNode fetch(long key) {
        lastUnread = false;
        EncodedNode node = waiting.get(Node.keyLevel(key)).get(key);
        if (node != null || disk == null) {
            return node;
        }
        try {
            return disk.read(key);
        } catch (IOException e) {
            unread(key, e);
            return null;
        }
    }

    /** A stored node, decoded (not dirty); null when none is stored, it can't be read or it is damaged. */
    Node load(long key) {
        long start = System.nanoTime();
        EncodedNode encoded = fetch(key);
        readNanos += System.nanoTime() - start;
        if (encoded == null) {
            return null;
        }
        Node node = decode(key, encoded);
        if (node == null) {
            disk.damaged(key);
        } else if (node.partial) {
            complete(node);
        }
        return node;
    }

    /** A stored node to change, or a new one when none is stored; partial when one may be stored that can't be read. */
    Node loadOrNew(long key) {
        Node node = load(key);
        if (node == null) {
            node = new Node(Node.keyLevel(key), Node.keyX(key), Node.keyY(key), Node.keyZ(key));
            node.partial = lastUnread;
        }
        return node;
    }

    /** Whether a node is stored and can be read. */
    boolean holds(long key) {
        lastUnread = false;
        if (waiting.get(Node.keyLevel(key)).containsKey(key)) {
            return true;
        }
        try {
            return disk != null && disk.holds(key);
        } catch (IOException e) {
            unread(key, e);
            return false;
        }
    }

    /** Whether the last look-up failed because the disk did, not because nothing is stored. */
    boolean lastUnread() {
        return lastUnread;
    }

    /** The stored hash of one section of a level-0 node that isn't in the cache (0: none, or it can't be read). */
    long hash(long key, int section) {
        EncodedNode node = waiting.get(0).get(key);
        if (node != null) {
            return node.hashes()[section];
        }
        if (disk == null) {
            return 0;
        }
        try {
            return disk.hash(key, section);
        } catch (IOException e) {
            unread(key, e);
            return 0;
        }
    }

    private Node decode(long key, EncodedNode encoded) {
        Node node = new Node(Node.keyLevel(key), Node.keyX(key), Node.keyY(key), Node.keyZ(key));
        if (encoded.blob() == null) {
            node.uniformState = encoded.uniformState();
            node.uniformLight = encoded.uniformLight();
            node.uniformBiome = encoded.uniformBiome();
            node.known = node.uniformState != StateIds.UNKNOWN ? Node.VOXELS : 0;
        } else {
            long start = System.nanoTime();
            try {
                codec.decode(encoded.blob(), node);
            } catch (DataFormatException e) {
                ShadersCompanion.LOGGER.warn("Shaders Companion far store: node {} {} {} at level {} is damaged ({}); it is built again", node.x, node.y, node.z,
                        node.level, e.getMessage());
                return null;
            }
            decodes++;
            decodeNanos += System.nanoTime() - start;
        }
        if (encoded.hashes() != null && node.sectionHash != null) {
            System.arraycopy(encoded.hashes(), 0, node.sectionHash, 0, 8);
        }
        node.stored = true;
        node.partial = encoded.partial();
        return node;
    }

    private void unread(long key, IOException e) {
        lastUnread = true;
        if (!readErrorLogged) {
            readErrorLogged = true;
            ShadersCompanion.LOGGER.warn("Shaders Companion far store: reading node {} {} {} at level {} failed; what can't be read counts as not stored until it can (logged once)",
                    Node.keyX(key), Node.keyY(key), Node.keyZ(key), Node.keyLevel(key), e);
        }
        if (unread.isEmpty()) {
            reading.failures = 0;
            reading.failed(System.nanoTime());
        }
        if (unread.size() < MAX_UNREAD) {
            unread.add(key);
        }
    }

    /** Tries the nodes that couldn't be read again when it is time, and tells the owner about them once one can be. */
    void retryReads(long now) {
        if (unread.isEmpty() || !reading.due(now)) {
            return;
        }
        try {
            disk.read(unread.firstLong());
        } catch (IOException e) {
            reading.failed(now);
            return;
        }
        long[] keys = unread.toLongArray();
        unread.clear();
        for (long key : keys) {
            // One that still can't be read comes back here through the owner's next look at it
            owner.readableAgain(key);
        }
    }

    /** Fills what a partial node doesn't know from the region files' copy, if that can be read now. */
    void complete(Node node) {
        try {
            if (fill(node, disk == null ? null : disk.read(node.key))) {
                node.dirty = true;
            }
            node.partial = false;
        } catch (IOException e) {
            unread(node.key, e);
        }
    }

    /** Fills what {@code node} doesn't know from an older copy of it; returns whether that changed anything. */
    private boolean fill(Node node, EncodedNode older) {
        Node before = older == null ? null : decode(node.key, older);
        if (before == null || before.known == 0) {
            return false;
        }
        node.expand();
        for (int i = 0; i < Node.VOXELS; i++) {
            if (node.state[i] == StateIds.UNKNOWN && before.state(i) != StateIds.UNKNOWN) {
                node.state[i] = before.state(i);
                node.light[i] = (byte) before.light(i);
                node.known++;
            }
        }
        for (int i = 0; i < Node.BIOME_CELLS; i++) {
            if (node.biome[i] == BiomeIds.UNKNOWN) {
                node.biome[i] = (short) before.biome(i);
            }
        }
        if (node.sectionHash != null) {
            for (int i = 0; i < 8; i++) {
                if (node.sectionHash[i] == 0) {
                    node.sectionHash[i] = before.sectionHash[i];
                }
            }
        }
        return true;
    }

    // Writing

    /** Encodes a node to be written with the next batch (instead of an earlier copy waiting); returns whether it is uniform. */
    boolean put(Node node) {
        EncodedNode old = waiting.get(node.level).get(node.key);
        EncodedNode encoded = encode(node, node.changedOctants | (old != null ? old.octants() : 0));
        waiting.get(node.level).putAndMoveToLast(node.key, encoded);
        waitingBytes += encoded.bytes() - (old != null ? old.bytes() : 0);
        node.dirty = false;
        node.stored = true;
        node.changedOctants = 0;
        return encoded.blob() == null;
    }

    private EncodedNode encode(Node node, int octants) {
        long start = System.nanoTime();
        byte[] blob = codec.encode(node);
        encodeNanos += System.nanoTime() - start;
        encodes++;
        long[] hashes = node.sectionHash == null ? null : node.sectionHash.clone();
        return blob != null ? new EncodedNode(blob, 0, (byte) 0, (short) 0, hashes, octants, node.partial)
                : new EncodedNode(null, codec.uniformState, codec.uniformLight, codec.uniformBiome, hashes, octants, node.partial);
    }

    /** A node leaves the cache: it waits here if it changed (or is held nowhere else). */
    void leaving(Node node) {
        if (node.dirty || disk == null && !waiting.get(node.level).containsKey(node.key)) {
            put(node);
        }
        if (disk == null || writing.failures > 0) {
            dropPastMemory();
        }
    }

    /** Gives up the waiting nodes past {@link #memoryBytes}: level by level from the finest, the ones stored longest ago first. */
    private void dropPastMemory() {
        for (Long2ObjectLinkedOpenHashMap<EncodedNode> level : waiting) {
            while (waitingBytes > memoryBytes && !level.isEmpty()) {
                long key = level.firstLongKey();
                EncodedNode node = level.removeFirst();
                waitingBytes -= node.bytes();
                owner.dropped(key, node);
            }
        }
    }

    /** Writes what waits; returns whether nothing is left waiting. What fails keeps waiting for the next try. */
    boolean write(long now) {
        if (disk == null) {
            return false;
        }
        long start = System.nanoTime();
        int nodes = 0;
        IOException failed = null;
        try {
            // The journal first, with what this batch leaves unfinished if the game ends in the middle of it
            if (!nothingWaits()) {
                writeJournal(true);
            }
            // New ids before the nodes: a node never holds an id the files don't have
            disk.writeIds();
            for (int level = 0; level < Node.LEVELS; level++) {
                for (LongArrayList region : byRegion(level)) {
                    try {
                        writeRegion(level, region);
                        nodes += region.size();
                    } catch (IOException e) {
                        // The other files may still be written
                        failed = failed == null ? e : failed;
                    }
                }
            }
            if (nodes > 0) {
                writeJournal(false);
            }
        } catch (IOException e) {
            failed = e;
        }
        if (failed != null) {
            writeFailed(now, failed);
            return false;
        }
        if (told) {
            owner.tell("Far terrain: its files can be written again");
            ShadersCompanion.LOGGER.info("Shaders Companion far store: {} can be written again", disk.folder);
        }
        writing.failures = 0;
        told = false;
        if (nodes > 0) {
            long nanos = System.nanoTime() - start;
            batches++;
            batchNodes += nodes;
            writeNanos += nanos;
            batchMaxNanos = Math.max(batchMaxNanos, nanos);
        }
        return true;
    }

    /** Writes the journal, the nodes still waiting among the unfinished ones; without {@code always} only when those changed. */
    private void writeJournal(boolean always) throws IOException {
        Long2ByteOpenHashMap unfinished = new Long2ByteOpenHashMap();
        owner.unfinished(unfinished);
        for (Long2ObjectLinkedOpenHashMap<EncodedNode> level : waiting) {
            for (Long2ObjectMap.Entry<EncodedNode> entry : level.long2ObjectEntrySet()) {
                StoreJournal.add(unfinished, entry.getLongKey(), entry.getValue().octants());
            }
        }
        if (always || !unfinished.equals(journaled)) {
            new StoreJournal(owner.worldTime(), unfinished).write(disk.folder);
            journaled = unfinished;
        }
    }

    private void writeFailed(long now, IOException e) {
        writing.failed(now);
        writeError = e.toString();
        if (writing.failures == 1) {
            ShadersCompanion.LOGGER.warn("Shaders Companion far store: writing to {} failed; what changed stays in memory and is written later", disk.folder, e);
        } else if (writing.failures >= TELL_AFTER && !told) {
            told = true;
            owner.tell("Far terrain: its files can't be written (" + e.getMessage() + "). It goes on in memory and tries again every few minutes");
        }
    }

    /** The keys of the waiting nodes of a level, grouped by their region file. */
    private Iterable<LongArrayList> byRegion(int level) {
        Long2ObjectLinkedOpenHashMap<LongArrayList> regions = new Long2ObjectLinkedOpenHashMap<>();
        for (long key : waiting.get(level).keySet().toLongArray()) {
            regions.computeIfAbsent(FarRegion.keyOf(key), k -> new LongArrayList()).add(key);
        }
        return regions.values();
    }

    /** Writes one region file's nodes and takes them off the waiting ones. */
    private void writeRegion(int level, LongArrayList keys) throws IOException {
        Long2ObjectLinkedOpenHashMap<EncodedNode> from = waiting.get(level);
        EncodedNode[] nodes = new EncodedNode[keys.size()];
        for (int i = 0; i < nodes.length; i++) {
            long key = keys.getLong(i);
            EncodedNode node = from.get(key);
            nodes[i] = node.partial() ? completed(key, node) : node;
        }
        disk.write(keys, nodes);
        for (int i = 0; i < nodes.length; i++) {
            waitingBytes -= from.remove(keys.getLong(i)).bytes();
        }
    }

    /** A partial node with what it doesn't know filled from the copy it is about to replace. */
    private EncodedNode completed(long key, EncodedNode encoded) throws IOException {
        EncodedNode older;
        try {
            older = disk.read(key);
        } catch (IOException e) {
            if (writing.failures < TELL_AFTER) {
                throw e;
            }
            // It stays unreadable: written without it, so it doesn't keep its whole file from being written
            older = null;
        }
        Node node = decode(key, encoded);
        if (node == null) {
            return encoded;
        }
        fill(node, older);
        node.partial = false;
        return encode(node, encoded.octants());
    }

    /** Writes what waits, whenever the next try is due, and closes the files. */
    void close(long now) {
        if (disk == null) {
            return;
        }
        if (!write(now)) {
            int lost = 0;
            for (Long2ObjectLinkedOpenHashMap<EncodedNode> level : waiting) {
                lost += level.size();
            }
            ShadersCompanion.LOGGER.warn("Shaders Companion far store: {} changed nodes couldn't be written to {} before it closed ({}); they are built again from what is loaded there",
                    lost, disk.folder, writeError);
        }
        disk.close();
    }

    /** Memory of the waiting nodes. */
    long waitingBytes() {
        return waitingBytes;
    }

    int waitingNodes() {
        int nodes = 0;
        for (Long2ObjectLinkedOpenHashMap<EncodedNode> level : waiting) {
            nodes += level.size();
        }
        return nodes;
    }
}
