package com.rinkynooble.shaderscompanion.client.lattice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class BlockLooksTest {
    private static final BlockState STONE = Blocks.STONE.defaultBlockState();
    /** A block with a block entity: here its shape is the x it stands at. */
    private static final BlockState CHEST = Blocks.CHEST.defaultBlockState();

    private int described;
    private final BlockLooks looks = new BlockLooks(new BlockLooks.Describer() {
        @Override
        public long cells(BlockState state, BlockPos at) {
            return at.getX();
        }

        @Override
        public BlockLooks.Look describe(BlockState state, BlockPos at) {
            described++;
            return new BlockLooks.Look(at.getX(), BlockLooks.WATER, at.getX() + 1000, 5);
        }
    });

    @BeforeEach
    void withTime() {
        frame(true);
    }

    /** A new frame, with time for variants or none, and a section in it. */
    private void frame(boolean time) {
        looks.beginFrame(System.nanoTime() + (time ? 3_600_000_000_000L : -1L));
        looks.beginSection();
    }

    private int chest(int shape) {
        return looks.of(CHEST, shape, 0, 0);
    }

    @Test
    void aBlockWithoutABlockEntityIsLookedAtOnce() {
        int look = looks.of(STONE, 3, 0, 0);
        assertEquals(look, looks.of(STONE, 4, 0, 0));
        assertEquals(1, described);
        assertEquals(3, looks.shape(look));
        assertEquals(1003, looks.detail(look));
        assertEquals(5, looks.air(look));
    }

    @Test
    void heatIsTakenAgainWithoutLookingAtTheBlocksAgain() {
        int stone = looks.of(STONE, 3, 0, 0);
        chest(1);
        int variant = chest(2);
        assertTrue(looks.reheat(state -> state == CHEST ? 200 : 0));
        assertEquals(5, looks.air(stone));
        assertEquals(5 | 200 << BlockLooks.HEAT_SHIFT, looks.air(variant));
        assertFalse(looks.reheat(state -> state == CHEST ? 200 : 0));
        assertEquals(3, described);
    }

    @Test
    void eachShapeOfAStateIsALookOfItsOwn() {
        int first = chest(1);
        int second = chest(2);
        int third = chest(3);
        assertEquals(1, looks.shape(first));
        assertEquals(2, looks.shape(second));
        assertEquals(3, looks.shape(third));
        assertNotEquals(second, third);
        assertEquals(1003, looks.detail(third));
        assertEquals(second, chest(2));
        assertEquals(first, chest(1));
        assertEquals(3, described);
        assertEquals(3, looks.count());
    }

    @Test
    void shapesWaitForAFrameWithTimeButForOneASection() {
        int own = chest(1);
        frame(false);
        assertEquals(2, looks.shape(chest(2)));
        assertFalse(looks.unfinished());
        assertEquals(own, chest(3));
        assertTrue(looks.unfinished());
        // Known ones cost nothing
        assertEquals(2, looks.shape(chest(2)));
        looks.beginSection();
        assertFalse(looks.unfinished());
        assertEquals(3, looks.shape(chest(3)));
        frame(true);
        assertEquals(4, looks.shape(chest(4)));
        assertEquals(5, looks.shape(chest(5)));
        assertFalse(looks.unfinished());
    }

    @Test
    void noShapeIsTakenForAnotherHoweverManyThereAre() {
        chest(0);
        for (int shape = 1; shape <= BlockLooks.MAX_VARIANTS + 3; shape++) {
            assertEquals(shape, looks.shape(chest(shape)));
        }
        assertEquals(4, looks.count());
        assertEquals(1, looks.shape(chest(1)));
    }

    @Test
    void aNewPipelineGivesEveryLookItsClass() {
        int own = chest(1);
        int variant = chest(2);
        int stone = looks.of(STONE, 0, 0, 0);
        Object2IntOpenHashMap<BlockState> ids = new Object2IntOpenHashMap<>();
        ids.defaultReturnValue(-1);
        ids.put(CHEST, 16384 + 7);
        assertTrue(looks.reclass(ids));
        assertEquals(BlockLooks.WATER | 7 << 16, looks.bits(own));
        assertEquals(BlockLooks.WATER | 7 << 16, looks.bits(variant));
        assertEquals(BlockLooks.WATER, looks.bits(stone));
        assertFalse(looks.reclass(ids));
        // And those that come later have it at once
        assertEquals(BlockLooks.WATER | 7 << 16, looks.bits(chest(3)));
    }
}
