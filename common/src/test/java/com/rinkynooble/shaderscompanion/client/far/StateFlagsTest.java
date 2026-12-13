package com.rinkynooble.shaderscompanion.client.far;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.Test;

class StateFlagsTest {
    private static int flags(Block block) {
        return StateFlags.of(block.defaultBlockState());
    }

    @Test
    void whatBlocksCountAs() {
        // Not water: its tag comes with a world
        assertEquals(FarNodes.OPEN | FarNodes.CLEAR, flags(Blocks.AIR));
        assertEquals(FarNodes.OPAQUE, flags(Blocks.STONE));
        assertEquals(FarNodes.SHEER, flags(Blocks.GLASS));
        assertEquals(FarNodes.SHEER, flags(Blocks.OAK_LEAVES));
        assertEquals(FarNodes.THIN | FarNodes.CLEAR, flags(Blocks.TORCH));
        assertEquals(0, flags(Blocks.SNOW), "a snow layer covers the ground");
    }

    /** A block of a mod made for another version of its library lacks a method: the far store must go on. */
    @Test
    void aBlockThatFailsCountsAsWhatIsSafest() {
        assertTrue(StateFlags.answer(() -> {
            throw new NoSuchMethodError("some.mod.Shape.of()");
        }, true));
        assertFalse(StateFlags.answer(() -> {
            throw new IllegalStateException("no world");
        }, false));
        assertTrue(StateFlags.answer(() -> true, false));
    }
}
