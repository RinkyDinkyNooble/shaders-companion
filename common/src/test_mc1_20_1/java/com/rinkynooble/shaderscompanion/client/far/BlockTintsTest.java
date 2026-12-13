package com.rinkynooble.shaderscompanion.client.far;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import net.minecraft.client.color.block.BlockColor;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.renderer.BiomeColors;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.Test;

/** What tint providers of every sort are taken for: a biome's colour only when it comes through untouched. */
class BlockTintsTest {
    private static final BlockState STONE = Blocks.STONE.defaultBlockState();
    /** Minecraft's plains colours. */
    private static final int GRASS = 0x91BD59;

    private static BlockTints with(BlockColor provider) {
        return new BlockTints(new BlockColors() {
            @Override
            public int getColor(BlockState state, net.minecraft.world.level.BlockAndTintGetter world, net.minecraft.core.BlockPos pos, int tintIndex) {
                return provider.getColor(state, world, pos, tintIndex);
            }
        }, null);
    }

    @Test
    void aBiomesColourIsFoundWhateverItsAlpha() {
        assertEquals(BlockTints.GRASS, with((s, w, p, i) -> BiomeColors.getAverageGrassColor(w, p)).kind(STONE, 0));
        assertEquals(BlockTints.FOLIAGE, with((s, w, p, i) -> BiomeColors.getAverageFoliageColor(w, p)).kind(STONE, 0));
        assertEquals(BlockTints.WATER, with((s, w, p, i) -> BiomeColors.getAverageWaterColor(w, p)).kind(STONE, 0));
        assertEquals(BlockTints.GRASS, with((s, w, p, i) -> 0xFF000000 | BiomeColors.getAverageGrassColor(w, p)).kind(STONE, 0));
        assertEquals(BlockTints.NONE, with((s, w, p, i) -> -1).kind(STONE, 0));
    }

    /** A provider that answers for another tint index alone, and leaves the first one as it is. */
    @Test
    void eachTintIndexIsAskedFor() {
        BlockTints tints = with((s, w, p, i) -> i == 1 ? BiomeColors.getAverageGrassColor(w, p) : -1);
        assertEquals(BlockTints.NONE, tints.kind(STONE, 0));
        assertEquals(BlockTints.GRASS, tints.kind(STONE, 1));
    }

    /** A biome's colour the provider darkens (reinforced grass) is baked as that of the plains, never as the marker. */
    @Test
    void aChangedBiomeColourIsBakedInThePlains() {
        BlockTints tints = with((s, w, p, i) -> BiomeColors.getAverageGrassColor(w, p) >> 1 & 0x7F7F7F);
        assertEquals(BlockTints.BAKED, tints.kind(STONE, 0));
        assertEquals(GRASS >> 1 & 0x7F7F7F, tints.baked(STONE, 0));
    }

    /** A mod's own resolver gives its own colour (white without a biome to ask, so the texture as it is). */
    @Test
    void ownColoursAndResolversAreBaked() {
        ColorResolver own = (biome, x, z) -> 0x123456;
        BlockTints resolver = with((s, w, p, i) -> w.getBlockTint(p, own));
        assertEquals(BlockTints.BAKED, resolver.kind(STONE, 0));
        assertEquals(0xFFFFFF, resolver.baked(STONE, 0));
        BlockTints fixed = with((s, w, p, i) -> 0x619961);
        assertEquals(BlockTints.BAKED, fixed.kind(STONE, 0));
        assertEquals(0x619961, fixed.baked(STONE, 0));
    }

    /** A provider that can't do with the stand-in world is asked without one; one that can't at all has no tint. */
    @Test
    void aProviderThatThrowsIsAskedWithoutAWorld() {
        BlockTints picky = with((s, w, p, i) -> {
            if (w != null) {
                throw new NoSuchMethodError("another version's");
            }
            return 0x80A755;
        });
        assertEquals(BlockTints.BAKED, picky.kind(STONE, 0));
        assertEquals(0x80A755, picky.baked(STONE, 0));
        assertEquals(BlockTints.NONE, with((s, w, p, i) -> {
            throw new IllegalStateException();
        }).kind(STONE, 0));
    }

    @Test
    void withoutABiomeTheColoursAreThePlains() {
        assertArrayEquals(new int[]{GRASS, 0x77AB2F, 0x3F76E4}, BlockTints.of(null));
    }
}
