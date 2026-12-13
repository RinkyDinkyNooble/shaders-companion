package com.rinkynooble.shaderscompanion.client.far;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.far.CapturedSection;
import it.unimi.dsi.fastutil.longs.Long2ByteMap;
import it.unimi.dsi.fastutil.longs.Long2ByteRBTreeMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2LongLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Consumer;
import java.util.function.LongConsumer;
import java.util.function.LongSupplier;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The far store of one world and dimension, owned by the worker thread: the decoded nodes in a cache sized in MB (least
 * recently used first, all levels in one order), the state and biome ids, the coarser levels' rebuilds, and the nodes
 * stored outside the cache ({@link StoredNodes}). A captured section is converted to ids and hashed ({@link
 * SectionReader}); when the hash equals the one stored for that section (in its node when the node is in memory, else in
 * its region file's table, without reading the node) nothing changes: this is how a rejoin, or an import of what is
 * already stored, writes nothing. Otherwise its 16 x 16 x 16 voxels go into their level-0 node and every node above it
 * is marked. A marked node is rebuilt from its changed children ({@link CoarseLevels}) no sooner than 5 seconds after
 * its last mark, which marks its own parent in turn, up to level 6. A node pushed out of the cache folds its pending
 * changes into its parent first and is stored if it changed; a node not in memory is read back when it is needed.
 * Changed nodes are also written every 10 seconds, and all of them (after every rebuild still waiting) when the store
 * closes. A store that was never closed, because the game crashed, or that lost nodes to a damaged file is finished in
 * the background once it is open ({@link #unfinished}).
 */
final class FarNodes {
    static final long REBUILD_DELAY = 5_000_000_000L;
    /** Changed nodes not waiting for a rebuild are written this often. */
    static final long WRITE_INTERVAL = 10_000_000_000L;
    /**
     * A stored section hash that no copy can match ({@link SectionReader#hash} never returns it): the section is stored
     * again in full the next time it is copied or imported ({@link HiddenVoxels}: a voxel next to it opened).
     */
    static final long STALE = 1;

    /**
     * Where a store belongs: its world and dimension, the dimension's build height in blocks, whether the mesher fills
     * dark air in it ({@link FarNodes#caveFill}), its folder (null: it is kept in memory only), and the world's game time
     * (null: a server's, which nothing here asks for).
     */
    record Place(String world, String dimension, int minY, int maxY, boolean caveFill, Path folder, LongSupplier worldTime) {
    }

    final int generation;
    final String world;
    final String dimension;
    /** The dimension's build height, in blocks (the map scans nodes in it). */
    final int minY;
    final int maxY;
    /**
     * Whether the mesher fills dark air here ({@link VoxelClass#FILL}): only in a dimension with sky light and no ceiling,
     * where air without sky light is a cave or a closed room. Without sky light (the Nether, the End) every air voxel is
     * dark, and under a ceiling the open space is too.
     */
    final boolean caveFill;
    final StateIds states = new StateIds();
    final BiomeIds biomes = new BiomeIds();
    final StoredNodes stored;
    /** Why the store's folder couldn't be opened (it is kept in memory only then), or null. */
    final String diskError;
    final SectionReader section;
    final FaceMasks faceMasks = new FaceMasks(this);
    private final CoarseLevels coarse = new CoarseLevels(this);
    private final HiddenVoxels hidden = new HiddenVoxels(this);
    private final SkyRepair skyRepair = new SkyRepair(this);
    /** Sections marked stale for the main thread to copy again (SectionPos.asLong); the main thread takes them. */
    final Queue<Long> recaptures = new ConcurrentLinkedQueue<>();
    /**
     * Every level's nodes in order of use (least recent first). A parent is used after each change of a child (its
     * mark), so a changed child leaves before its parent; a parent that leaves first rebuilds itself from the children
     * still here.
     */
    private final Long2ObjectLinkedOpenHashMap<Node> cache = new Long2ObjectLinkedOpenHashMap<>();
    private int compact;
    private long bytes;
    private long maxBytes;
    /** The nodes waiting for a rebuild and when each is due, the first due first (a mark puts its node last again). */
    private final Long2LongLinkedOpenHashMap rebuildsDue = new Long2LongLinkedOpenHashMap();
    /**
     * Coarser nodes to rebuild from stored children, and from which (bit = octant), the finest first: what an earlier
     * session left undone ({@link StoreJournal}), and nodes whose stored copy turned out to be lost. Done in the
     * background while the disk works, and kept in the journal until then.
     */
    private final Long2ByteRBTreeMap unfinished = new Long2ByteRBTreeMap();
    /** Children of such nodes that couldn't be read. */
    private final LongOpenHashSet unreadChildren = new LongOpenHashSet();
    /** Coarser nodes given up while they couldn't be written: unfinished again once they can. */
    private final LongOpenHashSet givenUp = new LongOpenHashSet();
    /** Chunk columns with at least one section stored. */
    final LongOpenHashSet explored = new LongOpenHashSet();
    /** Chunk columns the client showed this session. */
    final SeenColumns seen = new SeenColumns();
    /**
     * Per chunk column, the time (seconds since 1970; 0: never) up to which the store holds whatever was saved of it: when
     * an import last read it or found it shown. The auto import reads a saved chunk again only when its region file says
     * it was written later ({@link FarImport#planSaved}). Kept in the store's folder ({@link FarDisk#readStamps}).
     */
    final Long2IntOpenHashMap importedAt;
    private boolean importedChanged;
    /**
     * Per chunk column, the save time (the server's clock, seconds) of the copy a server last sent ({@link FarFeed});
     * a column offered with the same time again (within {@code ColumnWire.SAVE_SLACK}) isn't asked for. Kept in the
     * store's folder beside the import stamps.
     */
    final Long2IntOpenHashMap servedAt;
    private boolean servedChanged;
    /** The columns left out of the stamps when they were last written, as their level-0 nodes weren't on the disk. */
    private int stampsLeftOut;
    private long lastWrite;
    private boolean changedSinceWrite;

    // Per state id: the flags CoarseLevels, HiddenVoxels, SkyRepair and the mesh classes read (StateFlags)
    /** Air, or water a face can be seen through (water itself, kelp, seagrass). */
    static final byte OPEN = 1;
    /** The water block (any level). */
    static final byte WATER = 2;
    /** A decoration with no collision (grass and flowers, torches, vines; not fluids, not snow layers, which cover the ground). */
    static final byte THIN = 4;
    /**
     * Solid but see-through with a collision shape (leaves, glass, fences, walls, panes): thin parts of a canopy or a
     * build; also a modded liquid one sees through.
     */
    static final byte SHEER = 8;
    /**
     * A full cube that hides what is behind it ({@code isSolidRender}: occluding, a full occlusion shape): a voxel with
     * six of these around it can't be seen ({@link HiddenVoxels}).
     */
    static final byte OPAQUE = 16;
    /** Air, or a decoration with no collision ({@link #THIN}): sky light spreads through it as through air ({@link SkyRepair}). */
    static final byte CLEAR = 32;
    /** A block that is gone with its mod ({@link StateIds}): as good as air everywhere. */
    private static final byte GONE = OPEN | THIN | CLEAR;
    private byte[] flags = new byte[256];
    private int flagsKnown = 2;
    /**
     * Per state id: the far mesher's class and its tint, translucent and plant bits, worked out only while something
     * meshes; made anew after a resource reload ({@link #modelsChanged}).
     */
    private MeshClasses meshClasses = new MeshClasses(this);
    private int waterId = -1;
    private int stoneId = -1;
    /**
     * Told the key of every node whose voxels change (an ingest, a fold into a coarser node, hidden voxels next to a
     * new section): the far residency's remeshing ({@link FarResidency}). Worker thread; null when nothing listens.
     */
    LongConsumer changeListener;

    // Statistics (the worker's; FarWorker publishes them)
    final int[] nodes = new int[Node.LEVELS];
    /** Nodes given up for lack of memory while they couldn't be written. */
    final long[] dropped = new long[Node.LEVELS];
    /** Sections with a stored hash, on disk or in memory. */
    long sectionsStored;
    /** This session: sections stored for the first time, sections whose content changed, sections found unchanged. */
    long sessionNew;
    long sessionChanged;
    long sessionUnchanged;
    /** Of the unchanged ones: found by the hash in the region file, the node not read. */
    long unchangedOnDisk;
    /** Of the changed ones: those whose block states differ, those where only the light does, those where only biomes do. */
    long changedStates;
    long changedLightOnly;
    long changedBiomesOnly;
    long sectionsIngested;
    /** Sections left out because they couldn't be read. */
    long sectionsBroken;
    /** Hidden voxels ({@link HiddenVoxels}): sections whose voxels were looked at, voxels replaced, the time it took. */
    long hiddenSections;
    long hiddenReplaced;
    long hiddenNanos;
    /** Voxels of stored neighbours replaced when a section next to them arrived; sections marked stale; stale ones stored again. */
    long hiddenLate;
    long staleMarked;
    long staleRestored;
    /** Sky light repair ({@link SkyRepair}): voxels raised in sections being stored, in stored sections next to them, the time it took. */
    long skyRaised;
    long skyRaisedNext;
    long skyNanos;
    long rebuilds;
    long folds;
    long ingestNanos;
    long rebuildNanos;
    long foldNanos;
    double ingestMicros;
    double rebuildMicros;
    /** Cache lookups that found the node, and those that didn't (then read from disk, or made new). */
    long hits;
    long misses;
    long loads;
    long creates;
    long written;

    /** Opens the store; {@code messages} takes lines for the chat. */
    FarNodes(int generation, Place place, int cacheMb, FarBlockFilter blockFilter, Consumer<String> messages) {
        this.generation = generation;
        this.world = place.world();
        this.dimension = place.dimension();
        this.minY = place.minY();
        this.maxY = place.maxY();
        this.caveFill = place.caveFill();
        setCacheMb(cacheMb);
        section = new SectionReader(states, biomes, blockFilter);
        if (!blockFilter.isEmpty()) {
            ShadersCompanion.LOGGER.info("Shaders Companion far store: leaving out {} (farHiddenBlocks)", blockFilter);
        }
        flags[StateIds.AIR] = OPEN | CLEAR;
        FarDisk disk = null;
        String error = null;
        if (place.folder() != null) {
            disk = new FarDisk(place.folder(), states, biomes, minY, maxY);
            try {
                open(disk);
            } catch (IOException | RuntimeException e) {
                ShadersCompanion.LOGGER.error("Shaders Companion far store: opening {} failed; keeping the store in memory only", place.folder(), e);
                messages.accept("Far terrain: its files can't be opened (" + e.getMessage() + "). It is kept in memory only until you join this world again");
                disk.close();
                disk = null;
                error = e.toString();
            }
        }
        diskError = error;
        stored = new StoredNodes(disk, new Owner(messages, place.worldTime()));
        importedAt = disk != null ? disk.readStamps(FarDisk.IMPORTED) : new Long2IntOpenHashMap();
        servedAt = disk != null ? disk.readStamps(FarDisk.SERVED) : new Long2IntOpenHashMap();
        servedAt.defaultReturnValue(Integer.MIN_VALUE);
        if (disk != null) {
            takeUp(disk, place.worldTime());
        }
        lastWrite = System.nanoTime();
    }

    private void open(FarDisk disk) throws IOException {
        long start = System.nanoTime();
        disk.open();
        sectionsStored = disk.sectionsOnDisk;
        explored.addAll(disk.exploredOnDisk);
        disk.exploredOnDisk.clear();
        ShadersCompanion.LOGGER.info("Shaders Companion far store: opened {} in {} ms: {} sections stored in {} chunk columns, {} region files ({} MB), {} block states, {} biomes",
                disk.folder, (System.nanoTime() - start) / 1_000_000, sectionsStored, explored.size(), disk.regionFiles, disk.fileBytes >> 20,
                states.size() - 2, biomes.size() - 1);
        if (states.gone > 0) {
            ShadersCompanion.LOGGER.warn("Shaders Companion far store: the blocks of {} stored block states are gone with their mods; they count as air, as in the game", states.gone);
        }
    }

    /** Takes up what the folder was left with: changes the coarser levels don't have yet, lost nodes, a world put back in time. */
    private void takeUp(FarDisk disk, LongSupplier worldTime) {
        unfinished.putAll(disk.journal.unfinished());
        takeLosses();
        if (!unfinished.isEmpty()) {
            ShadersCompanion.LOGGER.info("Shaders Companion far store: {} coarser nodes of {} {} to build again in the background (the game ended without closing the store, files were damaged, or the store is from before 4.1.0)",
                    unfinished.size(), world, dimension);
        }
        if (worldTime != null && worldTime.getAsLong() < disk.journal.worldTime()) {
            ShadersCompanion.LOGGER.info("Shaders Companion far store: {} is at an earlier time than when its far terrain was last written (an older copy of it, or a game "
                    + "that ended without saving); its saved chunks are read again", world);
            importedAt.clear();
            importedChanged = true;
        }
    }

    /** Deals with the nodes whose stored content turned out to be gone ({@link FarDisk#lost}). */
    private void takeLosses() {
        if (stored.disk != null && !stored.disk.lost.isEmpty()) {
            stored.disk.lost.forEach(this::lose);
            stored.disk.lost.clear();
        }
    }

    /**
     * What a node held is gone: a coarser one is built again from its children; the chunk columns of a level-0 one count
     * as never read or sent, so they come again.
     */
    private void lose(long key) {
        if (Node.keyLevel(key) > 0) {
            unfinished.put(key, (byte) 0xFF);
            return;
        }
        for (int i = 0; i < 4; i++) {
            long column = Node.columnKey(2 * Node.keyX(key) + (i & 1), 2 * Node.keyZ(key) + (i >> 1));
            importedChanged |= importedAt.remove(column) != importedAt.defaultReturnValue();
            servedChanged |= servedAt.remove(column) != servedAt.defaultReturnValue();
        }
    }

    /** The mesher couldn't decode a node's stored copy: it is looked at here, and given up when it is damaged. */
    void recheck(long key) {
        if (peek(key) == null) {
            stored.load(key);
            takeLosses();
        }
    }

    /** What the nodes outside the cache tell the store. */
    private final class Owner implements StoredNodes.Owner {
        private final Consumer<String> messages;
        private final LongSupplier worldTime;

        Owner(Consumer<String> messages, LongSupplier worldTime) {
            this.messages = messages;
            this.worldTime = worldTime;
        }

        @Override
        public void readableAgain(long key) {
            Node node = peek(key);
            if (node != null && node.partial) {
                resize(node, stored::complete);
                changedSinceWrite |= node.dirty;
            }
            if (unreadChildren.remove(key)) {
                StoreJournal.add(unfinished, Node.parentKey(key), 1 << Node.octantInParent(key));
            }
            faceMasks.forget(key);
            changed(key);
        }

        @Override
        public void dropped(long key, EncodedNode node) {
            dropped[Node.keyLevel(key)]++;
            if (stored.disk != null && Node.keyLevel(key) > 0) {
                givenUp.add(key);
            } else if (stored.disk != null) {
                // The disk has an older copy, if any
                lose(key);
            } else if (node.hashes() != null) {
                for (long hash : node.hashes()) {
                    sectionsStored -= hash != 0 ? 1 : 0;
                }
            }
        }

        @Override
        public void writableAgain() {
            givenUp.forEach(FarNodes.this::lose);
            givenUp.clear();
        }

        @Override
        public void tell(String line) {
            messages.accept(line);
        }

        @Override
        public void unfinished(Long2ByteMap into) {
            into.putAll(unfinished);
            for (long key : unreadChildren) {
                StoreJournal.add(into, Node.parentKey(key), 1 << Node.octantInParent(key));
            }
            givenUp.forEach(key -> into.put(key, (byte) 0xFF));
            for (Node node : cache.values()) {
                StoreJournal.add(into, node.key, node.dirtyOctants | node.changedOctants);
            }
        }

        @Override
        public long worldTime() {
            return worldTime == null ? StoreJournal.NO_TIME : worldTime.getAsLong();
        }
    }

    void setCacheMb(int cacheMb) {
        maxBytes = cacheMb * 1024L * 1024L;
    }

    int cacheMb() {
        return (int) (maxBytes >> 20);
    }

    void forEachNode(Consumer<Node> action) {
        cache.values().forEach(action);
    }

    int cachedNodes() {
        return cache.size();
    }

    int compactNodes() {
        return compact;
    }

    int rebuildsWaiting() {
        return rebuildsDue.size() + unfinished.size() + givenUp.size();
    }

    long bytesInMemory() {
        return bytes;
    }

    /** What is wrong with the store's files, for the status line; null when nothing is. */
    String diskTrouble() {
        if (diskError != null) {
            return "in memory only: " + diskError;
        }
        return stored.trouble() == null ? null : "not written at the moment, tried again every few minutes: " + stored.trouble();
    }

    // The cache

    /** A node if it is in memory, without counting as a use (the cache's order stays). */
    Node peek(long key) {
        return cache.get(key);
    }

    Node peek(int level, int x, int y, int z) {
        return cache.get(Node.key(level, x, y, z));
    }

    /** The node next to the given one at its level, if it is in memory (for CoarseLevels' exposure test at node borders). */
    Node neighbour(Node node, int dx, int dy, int dz) {
        return peek(node.level, node.x + dx, node.y + dy, node.z + dz);
    }

    /**
     * A node to read, from memory or else from disk without keeping it (the map), or null when none is stored. Don't
     * change what it returns.
     */
    Node read(int level, int x, int y, int z) {
        Node node = peek(level, x, y, z);
        return node != null ? node : stored.load(Node.key(level, x, y, z));
    }

    /** A node in memory, read from disk or made new when it isn't (and kept, as the most recently used). */
    private Node getOrCreate(int level, int x, int y, int z) {
        long key = Node.key(level, x, y, z);
        Node node = cache.getAndMoveToLast(key);
        if (node != null) {
            hits++;
            return node;
        }
        misses++;
        node = stored.loadOrNew(key);
        if (node.stored) {
            loads++;
        } else {
            creates++;
        }
        keep(node);
        return node;
    }

    /** A stored level-0 node, in memory or read from disk into it; null when none is stored. */
    Node levelZeroIfStored(int x, int y, int z) {
        long key = Node.key(0, x, y, z);
        Node node = cache.getAndMoveToLast(key);
        if (node == null) {
            node = stored.load(key);
            if (node != null) {
                loads++;
                keep(node);
            }
        }
        return node;
    }

    private void keep(Node node) {
        faceMasks.forget(node.key);
        cache.putAndMoveToLast(node.key, node);
        nodes[node.level]++;
        bytes += node.bytes();
        compact += node.compact() ? 1 : 0;
    }

    /** Does something to a node in the cache that may give it its arrays or take them, and counts its memory anew. */
    private void resize(Node node, Consumer<Node> change) {
        bytes -= node.bytes();
        compact -= node.compact() ? 1 : 0;
        change.accept(node);
        bytes += node.bytes();
        compact += node.compact() ? 1 : 0;
    }

    /** Gives a node in the cache its arrays before they are written to. */
    void expand(Node node) {
        if (node.state == null || node.biome == null) {
            resize(node, Node::expand);
        }
    }

    /**
     * Pushes the least recently used nodes out until the cache fits its size. A node leaving runs its own pending
     * rebuild from its children still in memory, folds its changes into its parent and is stored if it changed. All
     * levels leave by the same rule: letting the finest go first starved level 0 during an import.
     */
    void trim(long now) {
        while (cache.size() > Node.LEVELS && bytes > maxBytes) {
            Node node = cache.get(cache.firstLongKey());
            // It may wait for a rebuild although its children have folded themselves in: only nodes in the cache wait
            rebuildsDue.remove(node.key);
            if (node.dirtyOctants != 0) {
                rebuild(node, now);
            }
            // Then its changes into its parent, which can't read it from the cache after this
            Node parent = node.level < Node.LEVELS - 1 ? peek(node.parentKey()) : null;
            int bit = 1 << node.octantInParent();
            if (parent != null && (parent.dirtyOctants & bit) != 0) {
                fold(node, parent, node.octantInParent());
                parent.dirtyOctants &= ~bit;
                // The parent changed: its own parent is marked now, since the parent too may leave memory before
                // its queued rebuild would have marked it
                parent.dirty = true;
                markParent(parent, now);
            }
            cache.remove(node.key);
            nodes[node.level]--;
            bytes -= node.bytes();
            compact -= node.compact() ? 1 : 0;
            faceMasks.keep(node);
            written += node.dirty ? 1 : 0;
            stored.leaving(node);
        }
        if (stored.batchFull(now)) {
            stored.write(now, false);
        }
    }

    // State ids

    /**
     * The flags of a state id ({@link #OPEN}, {@link #WATER}, {@link #THIN}, {@link #SHEER}, {@link #OPAQUE},
     * {@link #CLEAR}). Small so that it is inlined: it runs for every voxel of a fold.
     */
    byte flags(int id) {
        byte[] f = flags;
        return id < flagsKnown && id >= 0 ? f[id] : flagsOfNew(id);
    }

    /** {@link #flags} for ids assigned since it was last asked: worked out once per state. */
    private byte flagsOfNew(int id) {
        int size = states.size();
        if (id < 0 || id >= size) {
            return 0;
        }
        if (flags.length < size) {
            flags = Arrays.copyOf(flags, Math.max(size, flags.length * 2));
        }
        for (int i = flagsKnown; i < size; i++) {
            BlockState state = states.state(i);
            flags[i] = state == null ? GONE : StateFlags.of(state);
        }
        flagsKnown = size;
        return flags[id];
    }

    /** Every state id's mesh class so far ({@link MeshClasses}; worker thread, the array shared with mesh jobs). */
    byte[] meshClasses() {
        return meshClasses.all();
    }

    /**
     * The block models were baked again (a resource reload; worker thread): the mesh classes, which read the models'
     * tints and render types, are worked out again from the next job on.
     */
    void modelsChanged() {
        meshClasses = new MeshClasses(this);
    }

    /** The id of still water (the palette's state for every water-like voxel), assigned when new. */
    int waterId() {
        if (waterId < 0) {
            waterId = states.id(Blocks.WATER.defaultBlockState());
        }
        return waterId;
    }

    /** The id of stone (the palette's state for cave-filled air), assigned when new. */
    int stoneId() {
        if (stoneId < 0) {
            stoneId = states.id(Blocks.STONE.defaultBlockState());
        }
        return stoneId;
    }

    // Sections

    /** Stores a captured section in its level-0 node, unless it is unchanged; one that can't be read is left out. */
    void ingest(CapturedSection captured, long now) {
        long start = System.nanoTime();
        try {
            section.read(captured);
        } catch (RuntimeException | LinkageError e) {
            // Block indices past their palette in a saved chunk, or a modded block that fails when asked about
            if (sectionsBroken++ == 0) {
                ShadersCompanion.LOGGER.warn("Shaders Companion far store: section {} {} {} can't be read and is left out (logged once)", captured.x, captured.y, captured.z, e);
            }
            return;
        }
        long hash = section.hash();
        sectionsIngested++;
        if (captured.live) {
            seen.show(Node.columnKey(captured.x, captured.z));
        }
        int nx = captured.x >> 1;
        int ny = captured.y >> 1;
        int nz = captured.z >> 1;
        int slot = Node.sectionSlot(captured.x, captured.y, captured.z);
        long key = Node.key(0, nx, ny, nz);
        Node node = cache.getAndMoveToLast(key);
        hits += node != null ? 1 : 0;
        if ((node != null ? node.sectionHash[slot] : stored.hash(key, slot)) == hash) {
            sessionUnchanged++;
            unchangedOnDisk += node == null ? 1 : 0;
        } else {
            store(captured.x, captured.y, captured.z, node != null ? node : getOrCreate(0, nx, ny, nz), slot, hash, now);
        }
        long nanos = System.nanoTime() - start;
        ingestNanos += nanos;
        ingestMicros = ingestMicros == 0 ? nanos / 1.0e3 : ingestMicros * 0.99 + nanos / 1.0e3 * 0.01;
    }

    /**
     * Puts the section just read into its node, its hidden voxels replaced and its sky light repaired ({@code hash} is
     * that of the copy as captured), and lets the stored sections around it take what it means for them.
     */
    private void store(int sx, int sy, int sz, Node node, int slot, long hash, long now) {
        long start = System.nanoTime();
        long old = node.sectionHash[slot];
        hidden.prepare(sx, sy, sz, section.ids);
        if (old != 0) {
            // What opened next to the stored sections around, while the node still holds the old copy
            hidden.invalidateOpened(sx, sy, sz, node, section.ids);
        }
        hiddenReplaced += hidden.normalize(section.ids, section.light);
        hiddenSections++;
        long replaced = System.nanoTime();
        skyRaised += skyRepair.own(sx, sy, sz, section.ids, section.light);
        long repaired = System.nanoTime();
        if (old == 0) {
            node.known += 4096;
            sectionsStored++;
            sessionNew++;
            explored.add(Node.columnKey(sx, sz));
        } else {
            staleRestored += old == STALE ? 1 : 0;
            sessionChanged++;
            countChange(sx, sy, sz, node);
        }
        node.sectionHash[slot] = hash;
        copyIn(sx, sy, sz, node);
        long copied = System.nanoTime();
        // The faces of the stored sections around that face this one, then their sky light where it was left unspread
        hiddenLate += hidden.late(sx, sy, sz);
        long late = System.nanoTime();
        skyRaisedNext += skyRepair.push(sx, sy, sz, section.ids, section.light, now);
        skyNanos += System.nanoTime() - late + repaired - replaced;
        hiddenNanos += replaced - start + late - copied;
        if (node.known == Node.VOXELS && section.uniform()) {
            // Complete, and the section was one state: perhaps the whole node is (open sky, solid rock)
            resize(node, Node::tryCompact);
        }
        markParent(node, now);
        changedWithoutIngest(node);
    }

    /** Writes the section just read into its part of the node. */
    private void copyIn(int sx, int sy, int sz, Node node) {
        expand(node);
        int ox = (sx & 1) * 16;
        int oy = (sy & 1) * 16;
        int oz = (sz & 1) * 16;
        for (int i = 0; i < 4096; i += 16) {
            int at = Node.index(ox, oy + (i >> 8), oz + (i >> 4 & 15));
            System.arraycopy(section.ids, i, node.state, at, 16);
            System.arraycopy(section.light, i, node.light, at, 16);
        }
        for (int i = 0; i < 64; i++) {
            node.biome[Node.biomeIndex(ox / 4 + (i & 3), oy / 4 + (i >> 4), oz / 4 + (i >> 2 & 3))] = section.biomes[i];
        }
    }

    /** Counts what differs between the section just read and the copy its node still holds: the states, else the light, else the biomes. */
    private void countChange(int sx, int sy, int sz, Node node) {
        int ox = (sx & 1) * 16;
        int oy = (sy & 1) * 16;
        int oz = (sz & 1) * 16;
        boolean light = false;
        for (int i = 0; i < 4096; i++) {
            int at = Node.index(ox + (i & 15), oy + (i >> 8), oz + (i >> 4 & 15));
            if (node.state(at) != section.ids[i]) {
                changedStates++;
                return;
            }
            light |= node.light(at) != (section.light[i] & 0xFF);
        }
        if (light) {
            changedLightOnly++;
        } else {
            changedBiomesOnly++;
        }
    }

    /** A section next to a voxel that opened: stored again in full next time, and the main thread asked to copy it ({@link HiddenVoxels}). */
    void markStale(Node node, int slot, int sectionX, int sectionY, int sectionZ) {
        node.sectionHash[slot] = STALE;
        node.dirty = true;
        changedSinceWrite = true;
        staleMarked++;
        recaptures.add(SectionPos.asLong(sectionX, sectionY, sectionZ));
    }

    /** A node's light changed outside an ingest (sky light repaired next to a new section): written, folded again and meshed again. */
    void lightChanged(Node node, long now) {
        markParent(node, now);
        changedWithoutIngest(node);
    }

    /** A node's voxels changed (hidden voxels next to a new section, say): written with the next batch and meshed again. */
    void changedWithoutIngest(Node node) {
        node.dirty = true;
        changedSinceWrite = true;
        changed(node.key);
    }

    private void changed(long key) {
        LongConsumer listener = changeListener;
        if (listener != null) {
            listener.accept(key);
        }
    }

    // Coarser levels

    /** A node changed: its octant of the parent is marked, the parent's rebuild due 5 seconds from now. */
    private void markParent(Node node, long now) {
        if (node.level < Node.LEVELS - 1) {
            Node parent = getOrCreate(node.level + 1, node.x >> 1, node.y >> 1, node.z >> 1);
            parent.dirtyOctants |= 1 << node.octantInParent();
            rebuildsDue.putAndMoveToLast(parent.key, now + REBUILD_DELAY);
        }
    }

    /** Runs the rebuilds that are due, then the unfinished ones, for at most the given time. */
    void runDueRebuilds(long now, long budgetNanos) {
        long start = System.nanoTime();
        while (!rebuildsDue.isEmpty() && rebuildsDue.get(rebuildsDue.firstLongKey()) - now <= 0 && System.nanoTime() - start < budgetNanos) {
            rebuildNext(now);
        }
        takeLosses();
        while (!unfinished.isEmpty() && !stored.failing() && System.nanoTime() - start < budgetNanos) {
            finishNext(now);
            trim(now);
        }
    }

    /** Rebuilds an unfinished node from those of its children that are stored. */
    private void finishNext(long now) {
        long key = unfinished.firstLongKey();
        int octants = unfinished.remove(key) & 0xFF;
        for (int octant = 0; octant < 8; octant++) {
            long child = Node.childKey(key, octant);
            if ((octants & 1 << octant) != 0 && peek(child) == null && !stored.holds(child)) {
                octants &= ~(1 << octant);
                if (stored.lastUnread()) {
                    unreadChildren.add(child);
                }
            }
        }
        if (octants != 0) {
            Node node = getOrCreate(Node.keyLevel(key), Node.keyX(key), Node.keyY(key), Node.keyZ(key));
            node.dirtyOctants |= octants;
            rebuildsDue.remove(key);
            rebuild(node, now);
        }
    }

    private void rebuildNext(long now) {
        long key = rebuildsDue.firstLongKey();
        rebuildsDue.removeFirstLong();
        rebuild(peek(key), now);
    }

    /** Rebuilds a coarser node's changed octants from its children, and marks its own parent. */
    private void rebuild(Node node, long now) {
        long start = System.nanoTime();
        int octants = node.dirtyOctants;
        node.dirtyOctants = 0;
        for (int octant = 0; octant < 8; octant++) {
            if ((octants & 1 << octant) != 0) {
                // In memory, since a child that leaves it folds itself in; read from the disk for an unfinished node
                long key = Node.childKey(node.key, octant);
                Node child = peek(key);
                child = child != null ? child : stored.load(key);
                if (child != null) {
                    fold(child, node, octant);
                } else if (stored.lastUnread()) {
                    unreadChildren.add(key);
                }
            }
        }
        if (node.known == Node.VOXELS) {
            resize(node, Node::tryCompact);
        }
        node.dirty = true;
        changedSinceWrite = true;
        markParent(node, now);
        long nanos = System.nanoTime() - start;
        rebuilds++;
        rebuildNanos += nanos;
        rebuildMicros = rebuildMicros == 0 ? nanos / 1.0e3 : rebuildMicros * 0.95 + nanos / 1.0e3 * 0.05;
    }

    /** Folds a child into its parent, which is meshed again only if that changed it: many a change is too small for the coarser levels. */
    private void fold(Node child, Node parent, int octant) {
        long start = System.nanoTime();
        boolean changed = coarse.fold(child, parent, octant);
        parent.changedOctants |= 1 << octant;
        folds++;
        foldNanos += System.nanoTime() - start;
        if (changed) {
            changed(parent.key);
        }
    }

    // Writing

    /**
     * Nanoseconds until the worker has something to do here: the first queued rebuild, writing the changed nodes, or
     * trying again what failed (0 if now, Long.MAX_VALUE if nothing is waiting).
     */
    long nanosUntilWork(long now) {
        if (!unfinished.isEmpty() && !stored.failing()) {
            return 0;
        }
        long wait = stored.nanosUntilWork(now);
        if (!rebuildsDue.isEmpty()) {
            wait = Math.min(wait, rebuildsDue.get(rebuildsDue.firstLongKey()) - now);
        }
        return Math.max(0, Math.min(wait, nanosUntilWrite(now)));
    }

    /** Nanoseconds until something is to be written (Long.MAX_VALUE: nothing is). */
    private long nanosUntilWrite(long now) {
        if (stored.disk == null) {
            return Long.MAX_VALUE;
        }
        boolean changed = changedSinceWrite || importedChanged || servedChanged;
        return Math.max(lastWrite + WRITE_INTERVAL - now, changed ? stored.nanosUntilWritable(now) : stored.nanosUntilWrite(now));
    }

    /** Writes the changed nodes when it is time (every {@link #WRITE_INTERVAL}), and looks again at what couldn't be read. */
    void writeWhenDue(long now) {
        stored.retryReads(now);
        if (nanosUntilWrite(now) <= 0) {
            writeChanged(now, false);
        }
    }

    /** The store holds whatever was saved of a chunk column until this time (seconds since 1970). */
    void markImported(long column, int seconds) {
        if (seconds > importedAt.get(column)) {
            importedAt.put(column, seconds);
            importedChanged = true;
        }
    }

    /** A column the client showed isn't loaded any more ({@link SeenColumns#left}). */
    void columnLeft(long column, int seconds, boolean whole) {
        seen.left(column, seconds, whole);
        if (!whole) {
            // Stamped while it was shown, perhaps: its saved copy may hold what wasn't copied
            importedChanged |= importedAt.remove(column) != importedAt.defaultReturnValue();
        }
    }

    /** A server sent a column saved at this time (its clock, seconds). */
    void markServed(long column, int seconds) {
        servedAt.put(column, seconds);
        servedChanged = true;
    }

    /** Writes the stamps that changed; those of columns whose nodes still wait are left out until they are on the disk. */
    private void writeStamps() {
        LongOpenHashSet unwritten = stored.unwrittenColumns();
        boolean others = unwritten.size() != stampsLeftOut;
        try {
            if (importedChanged || others && !importedAt.isEmpty()) {
                stored.disk.writeStamps(FarDisk.IMPORTED, importedAt, unwritten);
                importedChanged = false;
            }
            if (servedChanged || others && !servedAt.isEmpty()) {
                stored.disk.writeStamps(FarDisk.SERVED, servedAt, unwritten);
                servedChanged = false;
            }
            stampsLeftOut = unwritten.size();
        } catch (IOException e) {
            // The stamps only save reading chunks again
            ShadersCompanion.LOGGER.warn("Shaders Companion far store: writing the import stamps of {} {} failed: {}", world, dimension, e.toString());
        }
    }

    /**
     * Writes every changed node in memory (but those waiting for a rebuild, unless {@code last}: the store closes) and then
     * the stamps: a stamp never says a column is stored when it isn't.
     */
    private void writeChanged(long now, boolean last) {
        for (Node node : cache.values()) {
            if (node.dirty && (last || !rebuildsDue.containsKey(node.key))) {
                if (stored.put(node)) {
                    resize(node, Node::tryCompact);
                }
                written++;
                if (stored.batchFull(now)) {
                    stored.write(now, false);
                }
            }
        }
        changedSinceWrite = false;
        lastWrite = now;
        if (stored.write(now, last)) {
            writeStamps();
        }
    }

    /**
     * Closes the store: every queued rebuild runs now (cascading up to level 6, so the coarser levels on disk hold every
     * change), every changed node is written, and the region files are closed, whatever happens before. What is still
     * unfinished from an earlier session stays in the journal.
     */
    void close() {
        try {
            finish();
        } finally {
            abandon();
        }
    }

    private void finish() {
        if (stored.disk == null) {
            return;
        }
        long start = System.nanoTime();
        int waiting = rebuildsDue.size();
        while (!rebuildsDue.isEmpty()) {
            rebuildNext(start);
        }
        long rebuilt = System.nanoTime();
        writeChanged(start, true);
        stored.closing();
        ShadersCompanion.LOGGER.info("Shaders Companion far store: closed {} {} ({} rebuilds waiting, run in {} ms; written in {} ms): {} sections stored, {} MB in {} region files",
                world, dimension, waiting, (rebuilt - start) / 1_000_000, (System.nanoTime() - rebuilt) / 1_000_000, sectionsStored, stored.disk.fileBytes >> 20,
                stored.disk.regionFiles);
    }

    /** Closes the region files and lets go of the folder, without writing anything (after the worker failed: what waits may be what failed). */
    void abandon() {
        if (stored.disk != null) {
            stored.disk.close();
        }
    }
}
