package com.rinkynooble.shaderscompanion.far;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.rinkynooble.shaderscompanion.TestGame;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Random;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterOutputStream;
import net.minecraft.core.Holder;
import net.minecraft.core.IdMap;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.DataLayer;
import org.junit.jupiter.api.Test;

/** Columns of far terrain on the network: what goes in comes out, and whatever else a server sends is turned down. */
class ColumnWireTest {
    private static final int MIN = -4;
    private static final int COUNT = 24;

    /** Two biomes, without the game's registry. */
    private static final class Biomes implements IdMap<Holder<Biome>> {
        private final List<Holder<Biome>> holders = List.of(Holder.Reference.createStandAlone(null, null), Holder.Reference.createStandAlone(null, null));

        @Override
        public int getId(Holder<Biome> holder) {
            return holders.get(0) == holder ? 0 : holders.get(1) == holder ? 1 : -1;
        }

        @Override
        public Holder<Biome> byId(int id) {
            return id >= 0 && id < holders.size() ? holders.get(id) : null;
        }

        @Override
        public int size() {
            return holders.size();
        }

        @Override
        public Iterator<Holder<Biome>> iterator() {
            return holders.iterator();
        }
    }

    private static final Biomes BIOMES = new Biomes();
    private static final ColumnWire.Expect EXPECT = new ColumnWire.Expect(MIN, COUNT, BIOMES);

    /** Sections of air in every light mode: none and uniform, whole arrays, and sky light from above by column. */
    private static List<CapturedSection> sections() {
        byte[] noise = new byte[2048];
        new Random(3).nextBytes(noise);
        byte[] fromAbove = new byte[256];
        for (int i = 0; i < 256; i++) {
            fromAbove[i] = (byte) (i % 16);
        }
        Object[] one = new Object[64];
        Arrays.fill(one, BIOMES.byId(1));
        Object[] mixed = new Object[64];
        for (int i = 0; i < 64; i++) {
            mixed[i] = BIOMES.byId(i % 3 == 0 ? 0 : 1);
        }
        return List.of(section(MIN, one, null, null, null, 15), section(MIN + 1, mixed, new DataLayer(7), null, fromAbove, 0),
                section(MIN + 23, mixed, new DataLayer(noise.clone()), new DataLayer(noise.clone()), null, 0));
    }

    private static CapturedSection section(int y, Object[] biomes, DataLayer block, DataLayer sky, byte[] column, int uniform) {
        return new CapturedSection(0, 5, y, -6, null, null, null, biomes, block, sky, column, uniform, false);
    }

    private static byte[] deflate(byte[] raw) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (DeflaterOutputStream deflater = new DeflaterOutputStream(out)) {
            deflater.write(raw);
        }
        return out.toByteArray();
    }

    private static byte[] inflate(byte[] data) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (InflaterOutputStream inflater = new InflaterOutputStream(out)) {
            inflater.write(data);
        }
        return out.toByteArray();
    }

    private static void turnedDown(byte[] data, String what) {
        assertNotNull(assertThrows(ColumnWire.Rejected.class, () -> ColumnWire.decode(data, 5, -6, 1, EXPECT), what).getMessage());
    }

    @Test
    void aColumnComesBackAsItWas() throws ColumnWire.Rejected {
        List<CapturedSection> sent = sections();
        List<CapturedSection> read = ColumnWire.decode(ColumnWire.encode(sent, MIN, COUNT, BIOMES, true), 5, -6, 1, EXPECT);
        assertEquals(sent.size(), read.size());
        for (int s = 0; s < sent.size(); s++) {
            CapturedSection a = sent.get(s);
            CapturedSection b = read.get(s);
            assertEquals(List.of(5, a.y, -6, 1), List.of(b.x, b.y, b.z, b.generation));
            assertArrayEquals(a.biomes, b.biomes);
            for (int i = 0; i < 4096; i++) {
                int x = i & 15;
                int y = i >> 8;
                int z = i >> 4 & 15;
                assertEquals(a.sky(x, y, z), b.sky(x, y, z));
                assertEquals(a.blockLight == null ? 0 : a.blockLight.get(x, y, z), b.blockLight == null ? 0 : b.blockLight.get(x, y, z));
            }
        }
    }

    @Test
    void blocksComeBackWithTheOresHiddenWhenAsked() throws ColumnWire.Rejected {
        TestGame.start();
        BlockState[] palette = {Blocks.STONE.defaultBlockState(), Blocks.DIAMOND_ORE.defaultBlockState(), Blocks.CHEST.defaultBlockState()};
        for (BlockState state : palette) {
            // Forge numbers the block states only as a game starts
            if (Block.BLOCK_STATE_REGISTRY.getId(state) < 0) {
                Block.BLOCK_STATE_REGISTRY.add(state);
            }
        }
        short[] indices = new short[4096];
        // An ore and a chest in the rock, an ore at the top under the open air
        int ore = 5 | 5 << 4 | 5 << 8;
        int chest = 9 | 9 << 4 | 9 << 8;
        int top = 5 | 5 << 4 | 15 << 8;
        indices[ore] = 1;
        indices[top] = 1;
        indices[chest] = 2;
        Object[] biomes = new Object[64];
        Arrays.fill(biomes, BIOMES.byId(0));
        List<CapturedSection> sent = List.of(new CapturedSection(0, 5, MIN, -6, null, palette, indices, biomes, new DataLayer(9), null, null, 15, false));
        for (boolean hide : new boolean[]{false, true}) {
            CapturedSection read = ColumnWire.decode(ColumnWire.encode(sent, MIN, COUNT, BIOMES, hide), 5, -6, 1, EXPECT).get(0);
            assertEquals(hide ? palette[0] : palette[1], read.state(ore));
            assertEquals(hide ? palette[0] : palette[2], read.state(chest));
            assertEquals(palette[1], read.state(top));
            // Its light goes with it
            assertEquals(hide ? 0 : 9, read.blockLight.get(9, 9, 9));
            assertEquals(hide ? 0 : 15, read.sky(9, 9, 9));
            assertEquals(9, read.blockLight.get(5, 15, 5));
            assertEquals(15, read.sky(5, 15, 5));
        }
    }

    @Test
    void aColumnCutShortIsTurnedDown() throws IOException {
        byte[] data = ColumnWire.encode(sections(), MIN, COUNT, BIOMES, false);
        byte[] raw = inflate(data);
        for (int length = 0; length < raw.length; length += length < 200 ? 1 : 37) {
            turnedDown(deflate(Arrays.copyOf(raw, length)), "the first " + length + " bytes");
        }
        for (int length = 0; length < data.length; length++) {
            turnedDown(Arrays.copyOf(data, length), "the first " + length + " bytes as sent");
        }
        turnedDown(deflate(Arrays.copyOf(raw, raw.length + 1)), "a byte too many");
        turnedDown(Arrays.copyOf(data, data.length + 1), "a byte too many as sent");
    }

    @Test
    void aColumnThatInflatesWithoutEndIsTurnedDown() throws IOException {
        byte[] bomb = deflate(new byte[200 << 20]);
        assertTrue(bomb.length < 1_000_000);
        turnedDown(bomb, "200 MB of nothing");
    }

    @Test
    void aColumnForAnotherLevelIsTurnedDown() {
        byte[] data = ColumnWire.encode(sections(), MIN, COUNT, BIOMES, false);
        for (ColumnWire.Expect other : new ColumnWire.Expect[]{new ColumnWire.Expect(0, COUNT, BIOMES), new ColumnWire.Expect(MIN, 16, BIOMES),
                new ColumnWire.Expect(MIN, 0, BIOMES), new ColumnWire.Expect(MIN, 5000, BIOMES)}) {
            assertThrows(ColumnWire.Rejected.class, () -> ColumnWire.decode(data, 5, -6, 1, other));
        }
    }

    /** Changed bytes may still make a column, but never anything other than one or a refusal. */
    @Test
    void damagedColumnsNeverThrowAnythingElse() throws IOException {
        byte[] raw = inflate(ColumnWire.encode(sections(), MIN, COUNT, BIOMES, false));
        Random random = new Random(11);
        int refused = 0;
        for (int round = 0; round < 3000; round++) {
            byte[] damaged = raw.clone();
            for (int n = random.nextInt(4); n >= 0; n--) {
                // Mostly the first bytes, where the counts, flags and palettes are. No section comes to hold blocks:
                // their states need the game's registry
                int at = random.nextInt(round % 3 == 0 ? damaged.length : 60);
                damaged[at] = (byte) (random.nextInt() & ~1);
            }
            try {
                ColumnWire.decode(deflate(damaged), 5, -6, 1, EXPECT);
            } catch (ColumnWire.Rejected e) {
                refused++;
            }
        }
        assertTrue(refused > 500, refused + " refused");
    }

    @Test
    void savesAMomentApartAreOne() {
        assertTrue(ColumnWire.sameSave(100, 105));
        assertFalse(ColumnWire.sameSave(100, 106));
        assertFalse(ColumnWire.sameSave(Integer.MIN_VALUE, Integer.MIN_VALUE + 1));
        assertFalse(ColumnWire.sameSave(Integer.MAX_VALUE, Integer.MIN_VALUE + 2));
    }
}
