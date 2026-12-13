package com.rinkynooble.shaderscompanion.client.far;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.rinkynooble.shaderscompanion.far.CapturedSection;
import java.nio.file.Path;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** How far up a change goes. */
class CoarseLevelsTest {
    /** Sunlit air with a cube of planks standing in it, this many blocks wide. */
    private static CapturedSection cube(int blocks) {
        BlockState[] palette = {Blocks.AIR.defaultBlockState(), Blocks.OAK_PLANKS.defaultBlockState()};
        short[] indices = new short[4096];
        for (int i = 0; i < 4096; i++) {
            indices[i] = (short) ((i & 15) < blocks && (i >> 4 & 15) < blocks && i >> 8 < blocks ? 1 : 0);
        }
        return new CapturedSection(1, 0, 5, 0, null, palette, indices, TestStore.section(0, 0, 0, null, 0).biomes, null, null, null, 15, false);
    }

    @Test
    void onlyTheLevelsThatShowAChangeAreToldOfIt(@TempDir Path folder) {
        TestStore store = new TestStore(folder);
        store.ingest(TestStore.section(0, 4, 0, Blocks.STONE, 1), TestStore.section(0, 5, 0, null, 0));
        store.pass(60);
        int[] told = new int[Node.LEVELS];
        store.nodes.changeListener = key -> told[Node.keyLevel(key)]++;

        store.ingest(cube(1));
        store.pass(60);
        assertArrayEquals(new int[]{1, 0, 0, 0, 0, 0, 0}, told, "a lone block is air from level 1 on");
        store.ingest(cube(4));
        store.pass(60);
        assertEquals(Blocks.OAK_PLANKS.defaultBlockState(), store.at(2, 1, 81, 1));
        assertEquals(2, told[0]);
        assertEquals(1, told[1]);
        assertEquals(1, told[2]);
        assertEquals(0, told[4] + told[5] + told[6], "four blocks are lost in a voxel of sixteen");
        store.nodes.close();
    }
}
