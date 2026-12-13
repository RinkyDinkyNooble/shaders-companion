package com.rinkynooble.shaderscompanion.client.far;

import java.util.function.Supplier;
import java.util.function.ToIntFunction;
import net.minecraft.client.Minecraft;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;

/**
 * Asks the blocks' tint providers in a stand-in world, an empty one of air where the biomes' colours are given, in the
 * words of Minecraft 1.20.1 to 1.21.1. Any thread.
 */
record TintProviders(Supplier<BlockColors> colours) implements BlockTints.Providers {
    static final TintProviders OF_THE_GAME = new TintProviders(() -> Minecraft.getInstance().getBlockColors());

    @Override
    public int colour(BlockState state, ToIntFunction<ColorResolver> world, int tintIndex) {
        return world == null ? colours.get().getColor(state, null, null, tintIndex)
                : colours.get().getColor(state, new StandIn(world), BlockPos.ZERO, tintIndex);
    }

    private record StandIn(ToIntFunction<ColorResolver> tint) implements BlockAndTintGetter {
        @Override
        public int getBlockTint(BlockPos pos, ColorResolver resolver) {
            return tint.applyAsInt(resolver);
        }

        @Override
        public float getShade(Direction direction, boolean shade) {
            return 1.0F;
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
        public int getMinBuildHeight() {
            return -64;
        }
    }
}
