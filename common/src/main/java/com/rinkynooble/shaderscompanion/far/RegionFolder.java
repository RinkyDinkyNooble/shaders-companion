package com.rinkynooble.shaderscompanion.far;

import com.rinkynooble.shaderscompanion.compat.ChunkCoords;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import net.minecraft.world.level.ChunkPos;

/**
 * The folder of a dimension's region files ({@code r.X.Z.mca}, 32 x 32 chunks each): which there are, and when their
 * chunks were written. A region file's first 8 KiB are its tables: 1,024 sector offsets (0: no chunk), then 1,024
 * timestamps in seconds. Nothing else of one is read here.
 */
final class RegionFolder {
    private static final int TABLES = 8192;
    private final Path folder;

    RegionFolder(Path folder) {
        this.folder = folder;
    }

    /** The files with a region file's name, by their coordinates as a ChunkPos long. Nothing is asked about any of them. */
    private Long2ObjectMap<Path> files() throws IOException {
        Long2ObjectMap<Path> out = new Long2ObjectOpenHashMap<>();
        if (Files.isDirectory(folder)) {
            try (DirectoryStream<Path> files = Files.newDirectoryStream(folder, "r.*.mca")) {
                for (Path file : files) {
                    String[] parts = file.getFileName().toString().split("\\.");
                    try {
                        if (parts.length == 4) {
                            out.put(ChunkCoords.pack(Integer.parseInt(parts[1]), Integer.parseInt(parts[2])), file);
                        }
                    } catch (NumberFormatException e) {
                        // Not a region file's name
                    }
                }
            }
        }
        return out;
    }

    /** The region files that aren't empty, as ChunkPos longs of their coordinates. */
    LongOpenHashSet regions() throws IOException {
        LongOpenHashSet regions = new LongOpenHashSet();
        for (Long2ObjectMap.Entry<Path> entry : files().long2ObjectEntrySet()) {
            if (Files.isRegularFile(entry.getValue()) && Files.size(entry.getValue()) > 0) {
                regions.add(entry.getLongKey());
            }
        }
        return regions;
    }

    /**
     * Every saved chunk within {@code radius} chunks (a square) of a chunk, with the time its region file says it was
     * written. A file that can't be read whole is skipped (the server may be replacing it).
     */
    void stamps(int centerX, int centerZ, int radius, ChunkSource.StampSink sink) throws IOException {
        int rx0 = (centerX - radius) >> 5;
        int rx1 = (centerX + radius) >> 5;
        int rz0 = (centerZ - radius) >> 5;
        int rz1 = (centerZ + radius) >> 5;
        ByteBuffer tables = ByteBuffer.allocate(TABLES);
        for (Long2ObjectMap.Entry<Path> entry : files().long2ObjectEntrySet()) {
            int rx = ChunkPos.getX(entry.getLongKey());
            int rz = ChunkPos.getZ(entry.getLongKey());
            if (rx < rx0 || rx > rx1 || rz < rz0 || rz > rz1 || !read(entry.getValue(), tables)) {
                continue;
            }
            for (int i = 0; i < 1024; i++) {
                int cx = rx * 32 + (i & 31);
                int cz = rz * 32 + (i >> 5);
                if (tables.getInt(i * 4) != 0 && Math.abs(cx - centerX) <= radius && Math.abs(cz - centerZ) <= radius) {
                    sink.accept(ChunkCoords.pack(cx, cz), tables.getInt(4096 + i * 4));
                }
            }
        }
    }

    private static boolean read(Path file, ByteBuffer tables) {
        tables.clear();
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ)) {
            while (tables.hasRemaining() && channel.read(tables) >= 0) {
                // read on
            }
            return !tables.hasRemaining();
        } catch (IOException e) {
            return false;
        }
    }
}
