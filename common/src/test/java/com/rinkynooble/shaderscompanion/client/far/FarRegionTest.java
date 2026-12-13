package com.rinkynooble.shaderscompanion.client.far;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.zip.DataFormatException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FarRegionTest {
    private static final int RX = -3;
    private static final int RZ = 7;
    private static final int NODE_Y0 = -2;
    private static final int YS = 12;
    private static final int SECTOR = FarDisk.SECTOR_BYTES;

    @TempDir
    Path folder;
    private Path file;

    @BeforeEach
    void file() {
        file = folder.resolve("r." + RX + "." + RZ + ".scf");
    }

    private FarRegion open(int level) throws IOException {
        return new FarRegion(file, level, RX, RZ, NODE_Y0, YS, SECTOR);
    }

    private static FarRegion.Write blob(Random random, int slot, int bytes) {
        byte[] blob = new byte[bytes];
        random.nextBytes(blob);
        return new FarRegion.Write(slot, blob, 0, (short) 0, (byte) 0, random.longs(8).toArray());
    }

    private static FarRegion.Write uniform(Random random, int slot) {
        return new FarRegion.Write(slot, null, random.nextInt(5000), (short) random.nextInt(60), (byte) random.nextInt(256), random.longs(8).toArray());
    }

    private static void assertHolds(FarRegion region, Map<Integer, FarRegion.Write> expected) throws IOException {
        assertTrue(region.damaged.isEmpty());
        for (int slot = 0; slot < region.slots; slot++) {
            FarRegion.Write w = expected.get(slot);
            if (w == null) {
                assertEquals(FarRegion.NONE, region.kind[slot]);
                assertArrayEquals(new long[8], java.util.Arrays.copyOfRange(region.hashes, slot * 8, slot * 8 + 8));
                continue;
            }
            assertEquals(w.blob() != null ? FarRegion.BLOB : FarRegion.UNIFORM, region.kind[slot]);
            assertArrayEquals(w.blob(), region.read(slot));
            if (w.blob() == null) {
                assertEquals(w.uniformState(), region.uniformState[slot]);
                assertEquals(w.uniformBiome(), region.uniformBiome[slot]);
                assertEquals(w.uniformLight(), region.uniformLight[slot]);
            }
            assertArrayEquals(w.hashes(), java.util.Arrays.copyOfRange(region.hashes, slot * 8, slot * 8 + 8));
        }
    }

    @Test
    void slotsWrittenOverAndOverComeBack() throws IOException {
        Random random = new Random(1);
        Map<Integer, FarRegion.Write> expected = new HashMap<>();
        for (int session = 0; session < 6; session++) {
            try (FarRegion region = open(0)) {
                assertHolds(region, expected);
                for (int batch = 0; batch < 5; batch++) {
                    Map<Integer, FarRegion.Write> writes = new HashMap<>();
                    for (int i = 0; i < 40; i++) {
                        int slot = random.nextInt(region.slots);
                        writes.put(slot, random.nextInt(4) == 0 ? uniform(random, slot) : blob(random, slot, 1 + random.nextInt(5 * SECTOR)));
                    }
                    region.write(new ArrayList<>(writes.values()), batch % 2 == 0);
                    expected.putAll(writes);
                    assertHolds(region, expected);
                }
            }
        }
    }

    @Test
    void freedSectorsAreUsedAgain() throws IOException {
        Random random = new Random(2);
        try (FarRegion region = open(0)) {
            for (int i = 0; i < 200; i++) {
                region.write(List.of(blob(random, 5, 10 * SECTOR)), false);
            }
            // The blob, and the free run the next copy of it goes to
            assertTrue(region.size() <= (region.headerSectors + 20L) * SECTOR, "the file grew to " + region.size() + " bytes");
            assertEquals(region.headerSectors + 10, region.usedSectors());
        }
    }

    @Test
    void nodesComeBackThroughARegionFile() throws IOException, DataFormatException {
        Random random = new Random(3);
        NodeCodec codec = new NodeCodec(NodeCodec.DEFAULT_LEVEL);
        List<Node> nodes = new ArrayList<>();
        List<FarRegion.Write> writes = new ArrayList<>();
        try (FarRegion region = open(0)) {
            for (TestNodes.Light light : TestNodes.Light.values()) {
                for (int states : new int[]{1, 2, 40, 700}) {
                    int i = nodes.size();
                    Node node = TestNodes.random(random, 0, RX * 8 + (i & 7), NODE_Y0 + i % YS, RZ * 8 + (i >> 3), states, 1 + i % 5, light);
                    nodes.add(node);
                    byte[] blob = codec.encode(node);
                    writes.add(new FarRegion.Write(region.slot(node.x, node.y, node.z), blob, codec.uniformState, codec.uniformBiome, codec.uniformLight, node.sectionHash));
                }
            }
            region.write(writes, true);
        }
        try (FarRegion region = open(0)) {
            for (Node node : nodes) {
                int slot = region.slot(node.x, node.y, node.z);
                Node decoded = new Node(0, node.x, node.y, node.z);
                if (region.kind[slot] == FarRegion.BLOB) {
                    codec.decode(region.read(slot), decoded);
                } else {
                    decoded.uniformState = region.uniformState[slot];
                    decoded.uniformBiome = region.uniformBiome[slot];
                    decoded.uniformLight = region.uniformLight[slot];
                    decoded.known = TestNodes.known(decoded);
                }
                TestNodes.assertSame(node, decoded);
            }
        }
    }

    @Test
    void heightsOutsideTheDimensionHaveNoSlot() throws IOException {
        try (FarRegion region = open(1)) {
            assertEquals(-1, region.slot(0, NODE_Y0 - 1, 0));
            assertEquals(-1, region.slot(0, NODE_Y0 + YS, 0));
            assertTrue(region.slot(0, NODE_Y0, 0) >= 0);
        }
    }

    @Test
    void damagedEntriesCostTheirNodesOnly() throws IOException {
        Random random = new Random(4);
        Map<Integer, FarRegion.Write> expected = new HashMap<>();
        for (int slot = 0; slot < 6; slot++) {
            expected.put(slot, blob(random, slot, 900));
        }
        try (FarRegion region = open(0)) {
            region.write(new ArrayList<>(expected.values()), true);
        }
        // Slot 1 past the end of the file, slot 2 into the header, slot 3 with no length, slot 4 over slot 0's sectors
        patchInt(entry(1), 1 << 20);
        patchInt(entry(2), 0);
        patchInt(entry(3) + 4, 0);
        try (RandomAccessFile raw = new RandomAccessFile(file.toFile(), "rw")) {
            byte[] first = new byte[4];
            raw.seek(entry(0));
            raw.readFully(first);
            raw.seek(entry(4));
            raw.write(first);
        }
        try (FarRegion region = open(0)) {
            assertEquals(4, region.damaged.cardinality());
            for (int slot : new int[]{0, 5}) {
                assertArrayEquals(expected.get(slot).blob(), region.read(slot));
            }
            for (int slot = 1; slot < 5; slot++) {
                assertEquals(FarRegion.NONE, region.kind[slot]);
                // Its sections' hashes went with it, so the next copy of them is stored again
                assertArrayEquals(new long[8], java.util.Arrays.copyOfRange(region.hashes, slot * 8, slot * 8 + 8));
            }
        }
    }

    @Test
    void aFileOfAnotherLayoutIsStartedOver() throws IOException {
        Random random = new Random(5);
        for (int damage = 0; damage < 4; damage++) {
            try (FarRegion region = open(0)) {
                region.write(List.of(blob(random, 3, 700)), true);
            }
            switch (damage) {
                case 0 -> patchInt(4, 99);          // another version
                case 1 -> patchInt(16, YS + 1);     // another build height
                default -> {                        // cut inside its own header, or before it
                    try (RandomAccessFile raw = new RandomAccessFile(file.toFile(), "rw")) {
                        raw.setLength(damage == 2 ? 500 : 10);
                    }
                }
            }
            try (FarRegion region = open(0)) {
                assertTrue(region.startedOver);
                assertHolds(region, Map.of());
            }
            try (FarRegion region = open(0)) {
                assertFalse(region.startedOver);
            }
            Files.delete(file);
        }
    }

    private static long entry(int slot) {
        return 64 + (long) slot * FarRegion.ENTRY_BYTES;
    }

    private void patchInt(long at, int value) throws IOException {
        try (RandomAccessFile raw = new RandomAccessFile(file.toFile(), "rw")) {
            raw.seek(at);
            raw.writeInt(Integer.reverseBytes(value));
        }
    }
}
