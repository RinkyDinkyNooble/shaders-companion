package com.rinkynooble.shaderscompanion.far;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.rinkynooble.shaderscompanion.compat.ChunkCoords;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RegionFolderTest {
    @TempDir
    Path folder;

    /** A region file with nothing but its tables: every chunk of it there but the first, written at 1000 and its number. */
    private void region(int x, int z) throws IOException {
        ByteBuffer tables = ByteBuffer.allocate(8192);
        for (int i = 1; i < 1024; i++) {
            tables.putInt(i * 4, 2 << 8 | 1).putInt(4096 + i * 4, 1000 + i);
        }
        Files.write(folder.resolve("r." + x + "." + z + ".mca"), tables.array());
    }

    private Map<Long, Integer> stamps(int x, int z, int radius) throws IOException {
        Map<Long, Integer> out = new HashMap<>();
        new RegionFolder(folder).stamps(x, z, radius, out::put);
        return out;
    }

    @Test
    void theChunksAroundAPlaceWithTheirTimes() throws IOException {
        region(0, 0);
        region(-1, 0);
        region(5, 5);
        Files.write(folder.resolve("r.0.-1.mca"), new byte[100]);
        Files.write(folder.resolve("r.-1.-1.mca"), new byte[0]);
        Files.createDirectory(folder.resolve("r.0.1.mca"));
        Files.write(folder.resolve("r.x.1.mca"), new byte[9000]);
        Map<Long, Integer> near = stamps(0, 1, 2);
        // Two to each side, down to row 0 of the region files; chunk 0, 0 was never saved, nor was -32, 0
        assertEquals(5 * 4 - 1, near.size(), near::toString);
        assertEquals(1000 + 32 + 1, near.get(ChunkCoords.pack(1, 1)));
        assertEquals(1000 + 31, near.get(ChunkCoords.pack(-1, 0)));
        assertEquals(3 * 1023, stamps(0, 0, 1000).size());
        assertEquals(Map.of(), stamps(1000, 1000, 100));
        assertEquals(Set.of(ChunkCoords.pack(0, 0), ChunkCoords.pack(-1, 0), ChunkCoords.pack(5, 5), ChunkCoords.pack(0, -1)), new RegionFolder(folder).regions());
    }

    @Test
    void aWorldThatWasNeverSaved() throws IOException {
        assertEquals(Set.of(), new RegionFolder(folder.resolve("region")).regions());
        new RegionFolder(folder.resolve("region")).stamps(0, 0, 10, (chunk, written) -> {
            throw new AssertionError();
        });
    }
}
