package com.rinkynooble.shaderscompanion.client.far;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import it.unimi.dsi.fastutil.longs.Long2ByteMap;
import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2IntMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * The files of one far store ({@code <game dir>/shaderscompanion/lod/<world>/<dimension>/}): {@code format.txt}, {@code
 * states.txt}, {@code biomes.txt}, the stamp files, the journal ({@link StoreJournal}) and the region files {@code L<level>/r.<rx>.<rz>.scf} ({@link
 * FarRegion}). What fails throws and leaves the files as they were or with whole nodes written; every call can simply
 * be made again ({@link StoredNodes} decides when). On the store's worker thread only.
 */
final class FarDisk {
    /** The folder's format: another number in format.txt starts the folder over (region files and ids). */
    static final int FORMAT = 2;
    /** Bytes per sector of the region files (part of the format). */
    static final int SECTOR_BYTES = 512;
    /** Region files kept open (least recently used closed first). */
    private static final int OPEN_REGIONS = 48;
    /** Writes are forced to the disk, between the blobs and the entries too, so a power cut can't damage stored nodes either. */
    private static final boolean FORCE = true;

    final Path folder;
    private final StateIds states;
    private final BiomeIds biomes;
    private final int minY;
    private final int maxY;
    private final IdFile stateLines;
    private final IdFile biomeLines;
    /** Held from opening to closing, so no second game opens the folder. */
    private StoreLock lock;
    private final Long2ObjectLinkedOpenHashMap<FarRegion> open = new Long2ObjectLinkedOpenHashMap<>();
    /** Region files on disk, by {@link FarRegion#key}. */
    private final LongOpenHashSet existing = new LongOpenHashSet();
    /** Nodes whose stored content turned out to be gone (a damaged blob or entry, a file started over); the store takes them. */
    final LongArrayList lost = new LongArrayList();

    // What the folder held when opened (FarNodes takes these over)
    long sectionsOnDisk;
    final LongOpenHashSet exploredOnDisk = new LongOpenHashSet();
    /** Its journal, and among the unfinished nodes those that aren't stored although children of theirs are. */
    StoreJournal journal;

    // Statistics
    final long[] blobs = new long[Node.LEVELS];
    final long[] blobBytes = new long[Node.LEVELS];
    final long[] uniform = new long[Node.LEVELS];
    /** Sectors the blobs would take at 4 KiB a sector (to compare sector sizes from the same blobs). */
    final long[] sectorsLarge = new long[Node.LEVELS];
    long fileBytes;
    int regionFiles;
    final long[] levelFileBytes = new long[Node.LEVELS];
    final int[] levelFiles = new int[Node.LEVELS];
    /** Blobs and entries found damaged. */
    int damaged;

    FarDisk(Path folder, StateIds states, BiomeIds biomes, int minY, int maxY) {
        this.folder = folder;
        this.states = states;
        this.biomes = biomes;
        this.minY = minY;
        this.maxY = maxY;
        stateLines = new IdFile(folder.resolve("states.txt"));
        biomeLines = new IdFile(folder.resolve("biomes.txt"));
    }

    private int nodeY0(int level) {
        return Math.floorDiv(minY, Node.SIZE << level);
    }

    private int ys(int level) {
        return Math.floorDiv(maxY - 1, Node.SIZE << level) - nodeY0(level) + 1;
    }

    // Opening

    /**
     * Opens the folder: starts it over when its format differs or it holds saved chunks read with the wrong sky light
     * ({@link #oldStamps}), loads the ids and reads every region file's table (the statistics, and at level 0 which
     * sections and chunk columns are stored). When that fails the folder is let go again.
     */
    void open() throws IOException {
        Files.createDirectories(folder);
        lock = StoreLock.take(folder);
        try {
            checkFormat();
            states.load(stateLines.read());
            biomes.load(biomeLines.read());
            scan(StoreJournal.read(folder));
        } catch (Throwable t) {
            close();
            throw t;
        }
    }

    /**
     * Reads the region files' tables. Without a journal nobody knows which changes the coarser nodes lack (before 4.1.0 a
     * crash left such holes for good), so all of them count as unfinished.
     */
    private void scan(StoreJournal kept) throws IOException {
        journal = kept != null ? kept : new StoreJournal(StoreJournal.NO_TIME, new Long2ByteOpenHashMap());
        // The nodes to build again that the level below says there must be, by key, and which of their children are stored:
        // the missing ones, or all of them
        Long2ByteOpenHashMap parents = new Long2ByteOpenHashMap();
        for (int level = 0; level < Node.LEVELS; level++) {
            Long2ByteOpenHashMap nextParents = new Long2ByteOpenHashMap();
            boolean allRead = true;
            for (Path file : regionFiles(level)) {
                int[] at = regionAt(file);
                try (FarRegion region = new FarRegion(file, level, at[0], at[1], nodeY0(level), ys(level), SECTOR_BYTES)) {
                    scan(region, kept != null ? parents : null, nextParents);
                } catch (IOException e) {
                    // Held by another program, say: its nodes count as not stored until it can be read
                    allRead = false;
                    ShadersCompanion.LOGGER.warn("Shaders Companion far store: {} can't be read now", file, e);
                }
                existing.add(FarRegion.key(level, at[0], at[1]));
                regionFiles++;
                levelFiles[level]++;
            }
            if (allRead || kept == null) {
                parents.long2ByteEntrySet().forEach(missing -> StoreJournal.add(journal.unfinished(), missing.getLongKey(), missing.getByteValue()));
            }
            parents = nextParents;
        }
        if (damaged > 0) {
            ShadersCompanion.LOGGER.warn("Shaders Companion far store: {} damaged slots in {} dropped (their nodes are built again)", damaged, folder);
        }
    }

    /** Starts the folder over when this version can't use what it holds, and writes format.txt when it is new. */
    private void checkFormat() throws IOException {
        Path format = folder.resolve("format.txt");
        String wanted = Integer.toString(FORMAT);
        String found = Files.exists(format) ? firstLine(format) : null;
        if (!wanted.equals(found)) {
            boolean anything;
            try (Stream<Path> list = Files.list(folder)) {
                anything = list.anyMatch(path -> !path.equals(format) && !path.endsWith(StoreLock.FILE));
            }
            if (anything) {
                ShadersCompanion.LOGGER.info("Shaders Companion far store: {} has format {} (this version writes {}); starting it over", folder, found, wanted);
                wipe();
            }
            Files.writeString(format, wanted + "\nShaders Companion far store (a cache of far terrain; safe to delete while the game is closed): region files of 8 x 8 node columns, "
                    + SECTOR_BYTES + "-byte sectors, Deflater blobs; states.txt and biomes.txt number the block states and biomes (line n = id n).\n");
        } else if (!Files.exists(stateLines.path) && Files.isDirectory(folder.resolve("L0"))) {
            // Nodes without the list of what their ids mean can't be read
            ShadersCompanion.LOGGER.info("Shaders Companion far store: {} has region files but no states.txt; starting it over", folder);
            wipe();
        } else if (oldStamps(IMPORTED) || oldStamps(SERVED)) {
            ShadersCompanion.LOGGER.info("Shaders Companion far store: {} holds saved chunks read by a version before 4.1.0, which took dark caves in them for lit ones; "
                    + "starting it over", folder);
            wipe();
        }
    }

    private static String firstLine(Path path) throws IOException {
        List<String> lines = Files.readAllLines(path, StandardCharsets.UTF_8);
        return lines.isEmpty() ? "" : lines.get(0).trim();
    }

    private void wipe() throws IOException {
        for (int level = 0; level < Node.LEVELS; level++) {
            Path dir = folder.resolve("L" + level);
            if (Files.isDirectory(dir)) {
                try (Stream<Path> walk = Files.walk(dir)) {
                    for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) {
                        Files.delete(path);
                    }
                }
            }
        }
        for (String file : new String[]{"states.txt", "biomes.txt", IMPORTED, SERVED, StoreJournal.FILE}) {
            Files.deleteIfExists(folder.resolve(file));
        }
    }

    /** The region files of a level (r.X.Z.scf). */
    private List<Path> regionFiles(int level) throws IOException {
        List<Path> out = new ArrayList<>();
        Path dir = folder.resolve("L" + level);
        if (Files.isDirectory(dir)) {
            try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, "r.*.scf")) {
                for (Path file : files) {
                    if (regionAt(file) != null) {
                        out.add(file);
                    }
                }
            }
        }
        return out;
    }

    /** A region file's coordinates from its name, or null when it isn't r.X.Z.scf. */
    private static int[] regionAt(Path file) {
        String[] parts = file.getFileName().toString().split("\\.");
        try {
            return parts.length == 4 ? new int[]{Integer.parseInt(parts[1]), Integer.parseInt(parts[2])} : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * Takes a region file just opened into the statistics, and at level 0 the sections stored and their chunk columns;
     * its nodes are taken out of {@code parents} (if not null) and their own parents put into {@code nextParents}.
     */
    private void scan(FarRegion region, Long2ByteMap parents, Long2ByteMap nextParents) throws IOException {
        fileBytes += region.size();
        levelFileBytes[region.level] += region.size();
        noteLosses(region);
        for (int s = 0; s < region.slots; s++) {
            if (region.kind[s] == FarRegion.NONE) {
                continue;
            }
            countSlot(region.level, region.kind[s], region.length[s], 1);
            long key = region.nodeKey(s);
            if (parents != null) {
                parents.remove(key);
            }
            if (region.level < Node.LEVELS - 1) {
                StoreJournal.add(nextParents, Node.parentKey(key), 1 << Node.octantInParent(key));
            }
            if (region.level > 0) {
                continue;
            }
            for (int i = 0; i < 8; i++) {
                if (region.hashes[s * 8 + i] != 0) {
                    sectionsOnDisk++;
                    exploredOnDisk.add(Node.columnKey(2 * Node.keyX(key) + (i & 1), 2 * Node.keyZ(key) + (i >> 2 & 1)));
                }
            }
        }
    }

    /**
     * What a region file that was there before no longer holds: its damaged slots, which are emptied so that they are found
     * once, or all of them when it was started over.
     */
    private void noteLosses(FarRegion region) throws IOException {
        for (int s = 0; s < region.slots; s++) {
            if (region.damaged.get(s)) {
                damaged++;
                region.clear(s);
            }
            if (region.startedOver || region.damaged.get(s)) {
                lost.add(region.nodeKey(s));
            }
        }
    }

    private void countSlot(int level, byte kind, int length, int sign) {
        if (kind == FarRegion.BLOB) {
            blobs[level] += sign;
            blobBytes[level] += sign * (long) length;
            sectorsLarge[level] += sign * (long) ((length + 4095) / 4096);
        } else if (kind == FarRegion.UNIFORM) {
            uniform[level] += sign;
        }
    }

    // Nodes

    /** The open region file a node is in, or null when it doesn't exist and isn't to be made. */
    private FarRegion region(long nodeKey, boolean create) throws IOException {
        long key = FarRegion.keyOf(nodeKey);
        FarRegion region = open.getAndMoveToLast(key);
        if (region != null) {
            return region;
        }
        boolean exists = existing.contains(key);
        if (!exists && !create) {
            return null;
        }
        int level = Node.keyLevel(nodeKey);
        int rx = Node.keyX(nodeKey) >> 3;
        int rz = Node.keyZ(nodeKey) >> 3;
        Path dir = folder.resolve("L" + level);
        Files.createDirectories(dir);
        region = new FarRegion(dir.resolve("r." + rx + "." + rz + ".scf"), level, rx, rz, nodeY0(level), ys(level), SECTOR_BYTES);
        if (exists) {
            noteLosses(region);
        } else {
            existing.add(key);
            regionFiles++;
            levelFiles[level]++;
            fileBytes += region.size();
            levelFileBytes[level] += region.size();
        }
        open.putAndMoveToLast(key, region);
        while (open.size() > OPEN_REGIONS) {
            closeQuietly(open.removeFirst());
        }
        return region;
    }

    /** Closes a region file after a read or write of it failed: the next use opens it again and reads its tables as they are. */
    private void letGo(long nodeKey) {
        FarRegion region = open.remove(FarRegion.keyOf(nodeKey));
        if (region != null) {
            closeQuietly(region);
        }
    }

    private static void closeQuietly(AutoCloseable file) {
        try {
            if (file != null) {
                file.close();
            }
        } catch (Exception e) {
            // Everything written was forced to the disk when it was written
        }
    }

    private static int slot(FarRegion region, long key) {
        return region.slot(Node.keyX(key), Node.keyY(key), Node.keyZ(key));
    }

    /** A node as it is in its region file, or null when none is stored. */
    EncodedNode read(long key) throws IOException {
        FarRegion region = region(key, false);
        int slot = region == null ? -1 : slot(region, key);
        if (slot < 0 || region.kind[slot] == FarRegion.NONE) {
            return null;
        }
        long[] hashes = region.hashes == null ? null : Arrays.copyOfRange(region.hashes, slot * 8, slot * 8 + 8);
        if (region.kind[slot] == FarRegion.UNIFORM) {
            return new EncodedNode(null, region.uniformState[slot], region.uniformLight[slot], region.uniformBiome[slot], hashes, 0, false);
        }
        try {
            return new EncodedNode(region.read(slot), 0, (byte) 0, (short) 0, hashes, 0, false);
        } catch (IOException e) {
            letGo(key);
            throw e;
        }
    }

    /** Whether a node is stored. */
    boolean holds(long key) throws IOException {
        FarRegion region = region(key, false);
        int slot = region == null ? -1 : slot(region, key);
        return slot >= 0 && region.kind[slot] != FarRegion.NONE;
    }

    /** The stored hash of one section of a level-0 node (0: none). */
    long hash(long key, int section) throws IOException {
        FarRegion region = region(key, false);
        int slot = region == null ? -1 : slot(region, key);
        return slot < 0 ? 0 : region.hashes[slot * 8 + section];
    }

    /** A node's blob doesn't decode: its slot is emptied, and the node is {@link #lost}. */
    void damaged(long key) {
        damaged++;
        lost.add(key);
        try {
            FarRegion region = region(key, false);
            if (region != null) {
                countSlot(region.level, region.kind[slot(region, key)], region.length[slot(region, key)], -1);
                region.clear(slot(region, key));
            }
        } catch (IOException e) {
            // Found damaged again when it is read the next time
            letGo(key);
        }
    }

    /** Writes the ids that are new since the last time: before any node that holds one. */
    void writeIds() throws IOException {
        List<String> newStates = states.unsaved();
        stateLines.append(newStates);
        states.markSaved(newStates.size());
        List<String> newBiomes = biomes.unsaved();
        biomeLines.append(newBiomes);
        biomes.markSaved(newBiomes.size());
    }

    /** Writes nodes of one region file: all of them or, when it throws, as many as it got to, each of them whole. */
    void write(LongArrayList keys, EncodedNode[] nodes) throws IOException {
        long first = keys.getLong(0);
        int level = Node.keyLevel(first);
        FarRegion region = region(first, true);
        List<FarRegion.Write> writes = new ArrayList<>(nodes.length);
        for (int i = 0; i < nodes.length; i++) {
            int slot = slot(region, keys.getLong(i));
            if (slot >= 0) {
                EncodedNode n = nodes[i];
                writes.add(new FarRegion.Write(slot, n.blob(), n.uniformState(), n.uniformBiome(), n.uniformLight(), n.hashes()));
            }
        }
        long before = region.size();
        for (FarRegion.Write w : writes) {
            countSlot(level, region.kind[w.slot()], region.length[w.slot()], -1);
        }
        try {
            region.write(writes, FORCE);
        } catch (IOException e) {
            letGo(first);
            throw e;
        } finally {
            for (FarRegion.Write w : writes) {
                countSlot(level, region.kind[w.slot()], region.length[w.slot()], 1);
            }
        }
        long grown = region.size() - before;
        fileBytes += grown;
        levelFileBytes[level] += grown;
    }

    /** Closes the files. Nothing is written: what was written before is on the disk already. */
    void close() {
        open.values().forEach(FarDisk::closeQuietly);
        open.clear();
        closeQuietly(lock);
    }

    /**
     * states.txt or biomes.txt: line n is id n, so no line may ever be written twice. An append that fails halfway leaves
     * lines behind that don't count yet; the next one writes over them.
     */
    private static final class IdFile {
        final Path path;
        /** The bytes of the lines that count. */
        private long length;
        /** The last of them has no line end. */
        private boolean cut;

        IdFile(Path path) {
            this.path = path;
        }

        List<String> read() throws IOException {
            if (!Files.exists(path)) {
                return List.of();
            }
            byte[] bytes = Files.readAllBytes(path);
            length = bytes.length;
            cut = bytes.length > 0 && bytes[bytes.length - 1] != '\n';
            List<String> lines = new ArrayList<>(List.of(new String(bytes, StandardCharsets.UTF_8).split("\n", -1)));
            if (lines.get(lines.size() - 1).isEmpty()) {
                lines.remove(lines.size() - 1);
            }
            lines.replaceAll(line -> line.endsWith("\r") ? line.substring(0, line.length() - 1) : line);
            return lines;
        }

        void append(List<String> lines) throws IOException {
            if (lines.isEmpty()) {
                return;
            }
            byte[] bytes = ((cut ? "\n" : "") + String.join("\n", lines) + "\n").getBytes(StandardCharsets.UTF_8);
            try (FileChannel channel = FileChannel.open(path, StandardOpenOption.CREATE, StandardOpenOption.WRITE)) {
                if (channel.size() < length) {
                    throw new IOException(path + " lost lines since it was read");
                }
                channel.truncate(length);
                ByteBuffer buffer = ByteBuffer.wrap(bytes);
                long at = length;
                while (buffer.hasRemaining()) {
                    at += channel.write(buffer, at);
                }
                if (FORCE) {
                    channel.force(true);
                }
            }
            length += bytes.length;
            cut = false;
        }
    }

    // Stamps

    /**
     * The stamp files, per chunk column a time in seconds: when the import last read the column's saved copy
     * ({@link FarNodes#importedAt}), and the save time of the column the server last sent ({@link FarNodes#servedAt}).
     * Each is "SCI3", the count, then per column its ChunkPos long and the time.
     */
    static final String IMPORTED = "imported.bin";
    static final String SERVED = "served.bin";
    private static final int STAMPS_MAGIC = 0x53434933;
    /** "SCI1", before 4.1.0: the chunks it lists were read with sky light 15 in dark sections under open columns. */
    private static final int OLD_STAMPS_MAGIC = 0x53434931;

    /** Whether a stamp file is there from before 4.1.0. */
    private boolean oldStamps(String file) {
        Path path = folder.resolve(file);
        if (!Files.exists(path)) {
            return false;
        }
        try (DataInputStream in = new DataInputStream(Files.newInputStream(path))) {
            return in.readInt() == OLD_STAMPS_MAGIC;
        } catch (IOException e) {
            // Too short or unreadable: readStamps goes without it
            return false;
        }
    }

    /**
     * A stamp file as last written. None when it is missing or damaged, or "SCI2", from 4.1.0's test builds, which stamped
     * columns they couldn't read and never looked at them again: the columns are then read or asked for again once.
     */
    Long2IntOpenHashMap readStamps(String file) {
        Path path = folder.resolve(file);
        Long2IntOpenHashMap stamps = new Long2IntOpenHashMap();
        if (!Files.exists(path)) {
            return stamps;
        }
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(path)))) {
            if (in.readInt() != STAMPS_MAGIC) {
                return stamps;
            }
            // A damaged file ends early: the stamps before its end are good
            for (int count = in.readInt(); count > 0; count--) {
                stamps.put(in.readLong(), in.readInt());
            }
        } catch (IOException e) {
            ShadersCompanion.LOGGER.warn("Shaders Companion far store: {} unreadable ({}); what it doesn't list is read again", path, e.toString());
        }
        return stamps;
    }

    /** Writes a stamp file without those of some columns (to a new file, then moved over the old one). */
    void writeStamps(String file, Long2IntOpenHashMap all, LongSet without) throws IOException {
        Long2IntOpenHashMap stamps = all;
        if (!without.isEmpty()) {
            stamps = all.clone();
            stamps.keySet().removeAll(without);
        }
        Path temporary = folder.resolve(file + ".tmp");
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(temporary)))) {
            out.writeInt(STAMPS_MAGIC);
            out.writeInt(stamps.size());
            for (Long2IntMap.Entry entry : stamps.long2IntEntrySet()) {
                out.writeLong(entry.getLongKey());
                out.writeInt(entry.getIntValue());
            }
        }
        Files.move(temporary, folder.resolve(file), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }
}
