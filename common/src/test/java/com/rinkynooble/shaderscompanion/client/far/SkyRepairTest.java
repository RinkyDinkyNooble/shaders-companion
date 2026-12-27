package com.rinkynooble.shaderscompanion.client.far;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.rinkynooble.shaderscompanion.far.CapturedSection;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.DataLayer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The sky light of stored sections: mended where the world left it unspread, and as the world has it once the world changes. */
class SkyRepairTest {
    /** The land is this many chunks either way from the middle, from the section with the ground up to the one with the roof. */
    private static final int HALF = 3;
    private static final int LOWEST = 4;
    private static final int HIGHEST = 7;

    @TempDir
    Path folder;

    private static boolean underRoof(int x, int z) {
        return Math.abs(x) < 32 && Math.abs(z) < 32;
    }

    /** The light under a square roof as the game has it, or without the roof. */
    private static int light(int x, int z, boolean roof) {
        int in = Math.min(32 - Math.abs(x), 32 - Math.abs(z));
        return roof && underRoof(x, z) ? Math.max(0, 15 - in) : 15;
    }

    private static CapturedSection section(int cx, int cy, int cz, boolean roof) {
        BlockState[] palette = {Blocks.AIR.defaultBlockState(), Blocks.DIRT.defaultBlockState()};
        short[] indices = new short[4096];
        DataLayer sky = new DataLayer();
        for (int i = 0; i < 4096; i++) {
            int x = cx * 16 + (i & 15);
            int y = cy * 16 + (i >> 8);
            int z = cz * 16 + (i >> 4 & 15);
            boolean solid = y < LOWEST * 16 + 2 || roof && underRoof(x, z) && y == HIGHEST * 16 + 8;
            indices[i] = (short) (solid ? 1 : 0);
            sky.set(i & 15, i >> 8, i >> 4 & 15, solid ? 0 : y > HIGHEST * 16 + 8 ? 15 : light(x, z, roof));
        }
        return new CapturedSection(1, cx, cy, cz, null, palette, indices, TestStore.section(0, 0, 0, null, 0).biomes, null, sky, null, 0, true);
    }

    private static List<CapturedSection> land(boolean roof, Random random) {
        List<CapturedSection> out = new ArrayList<>();
        for (int cx = -HALF; cx < HALF; cx++) {
            for (int cz = -HALF; cz < HALF; cz++) {
                for (int cy = LOWEST; cy <= HIGHEST; cy++) {
                    out.add(section(cx, cy, cz, roof));
                }
            }
        }
        Collections.shuffle(out, random);
        return out;
    }

    private static int sky(TestStore store, int x, int y, int z) {
        return store.nodes.read(0, x >> 5, y >> 5, z >> 5).light(Node.index(x & 31, y & 31, z & 31)) >> 4;
    }

    /** Copies the sections again that the store asks for, as the main thread does. */
    private static void copyAgain(TestStore store) {
        Long at;
        while ((at = store.nodes.recaptures.poll()) != null) {
            store.ingest(section(SectionPos.x(at), SectionPos.y(at), SectionPos.z(at), true));
        }
    }

    private static void assertDarkUnderRoof(TestStore store, String where) {
        int wrong = 0;
        for (int x = -HALF * 16; x < HALF * 16; x++) {
            for (int z = -HALF * 16; z < HALF * 16; z++) {
                for (int y = LOWEST * 16 + 2; y < HIGHEST * 16 + 8; y++) {
                    wrong += sky(store, x, y, z) != light(x, z, true) ? 1 : 0;
                }
            }
        }
        assertEquals(0, wrong, where + ": voxels with another light than the game's");
    }

    /** A roof goes up over stored land: under it the light is the game's, in whatever order the sections are copied again. */
    @Test
    void aNewRoofDarkensWhatIsUnderIt() {
        for (int seed = 0; seed < 5; seed++) {
            TestStore store = new TestStore(folder.resolve("roof" + seed));
            Random random = new Random(seed);
            store.ingest(land(false, random).toArray(new CapturedSection[0]));
            store.ingest(land(true, random).toArray(new CapturedSection[0]));
            copyAgain(store);
            assertDarkUnderRoof(store, "order " + seed);
            store.nodes.close();
        }
    }

    /** The same where part of the land is stored for the first time once the roof is up, beside sections from before. */
    @Test
    void whatIsNewBesideOldDaylightIsMendedLater() {
        for (int seed = 0; seed < 5; seed++) {
            TestStore store = new TestStore(folder.resolve("part" + seed));
            Random random = new Random(seed);
            List<CapturedSection> before = land(false, random);
            store.ingest(before.subList(0, before.size() / 2).toArray(new CapturedSection[0]));
            store.ingest(land(true, random).toArray(new CapturedSection[0]));
            copyAgain(store);
            assertDarkUnderRoof(store, "order " + seed);
            store.nodes.close();
        }
    }

    /** Light the world left unspread at a chunk's side is spread when the sections are stored first. */
    @Test
    void lightLeftUnspreadIsSpread() {
        TestStore store = new TestStore(folder);
        CapturedSection dark = new CapturedSection(1, 0, 5, 0, null, null, null, TestStore.section(0, 0, 0, null, 0).biomes, null, null, null, 0, false);
        store.ingest(dark, TestStore.section(1, 5, 0, null, 0));
        for (int x = 0; x < 16; x++) {
            assertEquals(Math.max(0, x - 1), sky(store, x, 85, 7), "sky light at " + x);
        }
        store.nodes.close();
    }
}
