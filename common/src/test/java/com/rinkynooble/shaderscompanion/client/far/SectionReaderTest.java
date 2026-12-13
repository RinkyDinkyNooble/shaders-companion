package com.rinkynooble.shaderscompanion.client.far;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.rinkynooble.shaderscompanion.far.CapturedSection;
import java.util.List;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.Test;

class SectionReaderTest {
    private static SectionReader reader(String... hiddenBlocks) {
        return new SectionReader(new StateIds(), new BiomeIds(), new FarBlockFilter(List.of(hiddenBlocks)));
    }

    /** Stored in every region file: were it to change, every section of every store would count as changed. */
    @Test
    void theHashIsPartOfTheFormat() {
        SectionReader reader = reader();
        reader.read(TestStore.section(3, 4, 5, Blocks.STONE, 1));
        assertEquals(-8391148093305689749L, reader.hash());
    }

    @Test
    void everyPartOfASectionIsInItsHash() {
        SectionReader reader = reader();
        reader.read(TestStore.section(0, 0, 0, Blocks.STONE, 1));
        long hash = reader.hash();
        reader.ids[4095]++;
        assertTrue(reader.hash() != hash);
        reader.ids[4095]--;
        reader.light[9] ^= 1;
        assertTrue(reader.hash() != hash);
        reader.light[9] ^= 1;
        reader.biomes[63]++;
        assertTrue(reader.hash() != hash);
        reader.biomes[63]--;
        assertEquals(hash, reader.hash());
    }

    @Test
    void blocksTheConfigLeavesOutBecomeTheAirAroundThem() {
        // Open sky with a command block in it, dark inside, and one closed in by stone
        BlockState[] palette = {Blocks.AIR.defaultBlockState(), Blocks.COMMAND_BLOCK.defaultBlockState(), Blocks.STONE.defaultBlockState()};
        short[] indices = new short[4096];
        int open = 8 + 16 * 8 + 256 * 12;
        int closed = 8 + 16 * 8 + 256 * 4;
        indices[open] = 1;
        indices[closed] = 1;
        for (int step : new int[]{1, -1, 16, -16, 256, -256}) {
            indices[closed + step] = 2;
        }
        net.minecraft.world.level.chunk.DataLayer sky = new net.minecraft.world.level.chunk.DataLayer(15);
        sky.set(8, 12, 8, 0);
        sky.set(8, 4, 8, 0);
        for (int[] step : new int[][]{{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}}) {
            sky.set(8 + step[0], 4 + step[1], 8 + step[2], 0);
        }
        CapturedSection section = new CapturedSection(1, 0, 0, 0, null, palette, indices, TestStore.section(0, 0, 0, null, 0).biomes, null, sky, null, 0, false);
        SectionReader reader = reader("minecraft:command_block");
        reader.read(section);
        assertEquals(StateIds.AIR, reader.ids[open]);
        assertEquals(0xF0, reader.light[open] & 0xFF);
        assertEquals(StateIds.AIR, reader.ids[closed]);
        assertEquals(0, reader.light[closed]);
        assertEquals(2, reader.hiddenByConfig);

        SectionReader all = reader();
        all.read(section);
        assertTrue(all.ids[open] > StateIds.AIR);
        assertEquals(0, all.light[open]);
    }

    @Test
    void aSectionOfOneStateAndLightIsUniform() {
        SectionReader reader = reader();
        reader.read(TestStore.section(0, 0, 0, null, 0));
        assertTrue(reader.uniform());
        reader.read(TestStore.section(0, 0, 0, Blocks.STONE, 1));
        assertFalse(reader.uniform());
    }
}
