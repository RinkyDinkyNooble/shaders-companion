package com.rinkynooble.shaderscompanion.client.far;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.Random;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import org.junit.jupiter.api.Test;

class NodeCodecTest {
    /** Palette sizes around every width an index can take (1, 2, 4, 8 and 16 bits), up to a state a voxel. */
    private static final int[] STATES = {1, 2, 3, 4, 5, 16, 17, 256, 257, 5000, Node.VOXELS};
    private static final int[] BIOMES = {1, 2, 3, 16, 17, 300, Node.BIOME_CELLS};

    private final NodeCodec codec = new NodeCodec(NodeCodec.DEFAULT_LEVEL);

    @Test
    void everyPaletteWidthAndLightModeComesBack() throws DataFormatException {
        Random random = new Random(1);
        for (int states : STATES) {
            for (TestNodes.Light light : TestNodes.Light.values()) {
                for (int biomes : BIOMES) {
                    roundTrip(TestNodes.random(random, 0, 3, -2, 5, states, biomes, light));
                }
            }
        }
    }

    @Test
    void exactIndexWidthsComeBack() throws DataFormatException {
        codec.pow2Bits = false;
        Random random = new Random(2);
        for (int states : STATES) {
            roundTrip(TestNodes.random(random, 1, 0, 0, 0, states, 7, TestNodes.Light.BOTH));
        }
    }

    private void roundTrip(Node node) throws DataFormatException {
        byte[] blob = codec.encode(node);
        if (blob == null) {
            assertEquals(node.state(0), codec.uniformState);
            assertEquals((byte) node.light(0), codec.uniformLight);
            assertEquals((short) node.biome(0), codec.uniformBiome);
            return;
        }
        Node decoded = new Node(node.level, node.x, node.y, node.z);
        codec.decode(blob, decoded);
        TestNodes.assertSame(node, decoded);
        // The same into given arrays, which hold something else before
        int[] state = new int[Node.VOXELS];
        byte[] light = new byte[Node.VOXELS];
        short[] biome = new short[Node.BIOME_CELLS];
        Arrays.fill(state, 77);
        Arrays.fill(light, (byte) 0x5A);
        Arrays.fill(biome, (short) 9);
        Node into = new Node(node.level, node.x, node.y, node.z);
        codec.decodeInto(blob, into, state, light, biome);
        TestNodes.assertSame(node, into);
        if (into.state != null) {
            assertSame(state, into.state);
            assertSame(light, into.light);
        }
    }

    @Test
    void aNodeOfOneValueHasNoBlob() {
        Random random = new Random(3);
        Node compact = TestNodes.random(random, 0, 0, 0, 0, 1, 1, TestNodes.Light.UNIFORM);
        assertNull(codec.encode(compact));
        // The same when its arrays happen to hold one value
        compact.expand();
        assertNull(codec.encode(compact));
        compact.biome[40]++;
        assertNotNull(codec.encode(compact));
    }

    @Test
    void cutOrFlippedBlobsThrow() {
        Random random = new Random(4);
        for (TestNodes.Light light : TestNodes.Light.values()) {
            byte[] blob = codec.encode(TestNodes.random(random, 0, 0, 0, 0, 12, 3, light));
            for (int k = 0; k < 60; k++) {
                byte[] cut = Arrays.copyOf(blob, k < 20 ? k : random.nextInt(blob.length));
                assertThrows(DataFormatException.class, () -> decode(cut), () -> "cut to " + cut.length + " of " + blob.length);
                byte[] flipped = blob.clone();
                int at = k < 20 ? k : random.nextInt(blob.length);
                flipped[at] ^= (byte) (1 << random.nextInt(8));
                assertThrows(DataFormatException.class, () -> decode(flipped), () -> "flipped byte " + at + " of " + blob.length);
            }
        }
    }

    @Test
    void blobsWithABadInsideThrow() throws DataFormatException {
        // A correct one first: version, a palette of one state, one biome, one light
        decode(deflate(1, 1, 5, 1, 2, 0, 15));
        int[][] bad = {
                {},
                {2, 1, 5, 1, 2, 0, 15},                  // another version
                {1, 0, 5, 1, 2, 0, 15},                  // an empty palette
                {1, 0x81, 0x80, 2, 5, 1, 2, 0, 15},      // a palette larger than a node
                {1, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 1, 1}, // a number that never ends
                {1, 1, 0xFF, 0xFF, 0xFF, 0xFF, 0x0F, 1, 2, 0, 15}, // a state id below 0
                {1, 2, 5, 6, 0, 1, 2, 0, 15},            // indices of no bits
                {1, 2, 5, 6, 17, 1, 2, 0, 15},           // and of too many
                {1, 2, 5, 6, 1, 0xAA},                   // not an index for every voxel
                {1, 1, 5, 1, 2, 0},                      // no light
                {1, 1, 5, 1, 2, 1, 15},                  // a light array that isn't there
        };
        for (int[] bytes : bad) {
            assertThrows(DataFormatException.class, () -> decode(deflate(bytes)), () -> Arrays.toString(bytes));
        }
        // An index past the palette: 3 states take 2 bits, every index is 3
        int[] past = new int[6 + Node.VOXELS / 4 + 4];
        Arrays.fill(past, 0xFF);
        System.arraycopy(new int[]{1, 3, 5, 6, 7, 2}, 0, past, 0, 6);
        System.arraycopy(new int[]{1, 2, 0, 15}, 0, past, past.length - 4, 4);
        assertThrows(DataFormatException.class, () -> decode(deflate(past)));
    }

    @Test
    void aBlobThatInflatesWithoutEndThrows() {
        // Zeros, a few KB of them deflated: far more than any node holds
        byte[] blob = deflate(new byte[16 << 20]);
        assertThrows(DataFormatException.class, () -> decode(blob));
        assertTrue(codec.lastRawLength() <= 1 << 20, "read " + codec.lastRawLength() + " bytes of it");
    }

    private void decode(byte[] blob) throws DataFormatException {
        codec.decode(blob, new Node(0, 0, 0, 0));
    }

    private static byte[] deflate(int... bytes) {
        byte[] raw = new byte[bytes.length];
        for (int i = 0; i < raw.length; i++) {
            raw[i] = (byte) bytes[i];
        }
        return deflate(raw);
    }

    private static byte[] deflate(byte[] raw) {
        Deflater deflater = new Deflater();
        deflater.setInput(raw);
        deflater.finish();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] part = new byte[8192];
        while (!deflater.finished()) {
            out.write(part, 0, deflater.deflate(part));
        }
        deflater.end();
        return out.toByteArray();
    }
}
