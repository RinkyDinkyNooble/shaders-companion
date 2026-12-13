package com.rinkynooble.shaderscompanion.client.far;

import java.util.function.Supplier;
import java.util.function.ToIntFunction;
import net.minecraft.client.Minecraft;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.color.block.BlockTintSource;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.CardinalLighting;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;

/**
 * Asks the blocks' tint providers in a stand-in world, an empty one of air where the biomes' colours are given, in the
 * words of Minecraft 26.1 and later. Any thread.
 */
record TintProviders(Supplier<BlockColors> colours) implements BlockTints.Providers {
    static final TintProviders OF_THE_GAME = new TintProviders(() -> Minecraft.getInstance().getBlockColors());

    @Override
    public int colour(BlockState state, ToIntFunction<ColorResolver> world, int tintIndex) {
        // The providers are sources now, one a tint index
        BlockTintSource source = colours.get().getTintSource(state, tintIndex);
        if (source == null) {
            return -1;
        }
        if (world == null) {
            return source.color(state);
        }
        // A liquid's surface is drawn from its fluid model; of its block only the particles are tinted, in the same colour
        return state.getBlock() instanceof LiquidBlock ? source.colorAsTerrainParticle(state, new StandIn(world), BlockPos.ZERO)
                : source.colorInWorld(state, new StandIn(world), BlockPos.ZERO);
    }

    private record StandIn(ToIntFunction<ColorResolver> tint) implements BlockAndTintGetter {
        @Override
        public int getBlockTint(BlockPos pos, ColorResolver resolver) {
            return tint.applyAsInt(resolver);
        }

        @Override
        public CardinalLighting cardinalLighting() {
            return CardinalLighting.DEFAULT;
        }

        @Override
        public LevelLightEngine getLightEngine() {
            return null;
        }

        @Override
        public BlockEntity getBlockEntity(BlockPos pos) {
            return null;
        }

        @Override
        public BlockState getBlockState(BlockPos pos) {
            return Blocks.AIR.defaultBlockState();
        }

        @Override
        public FluidState getFluidState(BlockPos pos) {
            return Fluids.EMPTY.defaultFluidState();
        }

        @Override
        public int getHeight() {
            return 384;
        }

        @Override
        public int getMinY() {
            return -64;
        }
    }
}
