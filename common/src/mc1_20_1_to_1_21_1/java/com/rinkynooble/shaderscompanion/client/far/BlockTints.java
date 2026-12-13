package com.rinkynooble.shaderscompanion.client.far;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.BiomeColors;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;

/**
 * What a block's tint provider does to its colour, found by asking it: a colour of the biome as it is ({@link #GRASS},
 * {@link #FOLIAGE}, {@link #WATER}), or one that is baked into the block's colour ({@link #BAKED}), worked out in the
 * plains.
 * <p>
 * A provider is asked in a stand-in world that answers each of Minecraft's biome colour resolvers with a marker. A
 * marker that comes back, whatever its alpha, is that resolver's colour untouched. Any other answer is the provider's
 * own colour, or a biome's colour it changed or mixed, or a resolver of its mod's: then it is asked again in a stand-in
 * world of real plains, where every resolver gives its true colour there. The biomes' colours are asked of the
 * resolvers too, which mods replace (the seasons of Serene Seasons). Any thread.
 */
final class BlockTints {
    static final int NONE = 0;
    static final int GRASS = 1;
    static final int FOLIAGE = 2;
    static final int WATER = 3;
    /** A tint that isn't a biome's colour as it is. */
    static final int BAKED = -1;

    private static final int GRASS_MARK = 0x01FE01;
    private static final int FOLIAGE_MARK = 0x02FE02;
    private static final int WATER_MARK = 0x03FE03;
    private static final int WHITE = 0xFFFFFF;
    /** What {@code BlockColors} answers for a block without a provider, and a provider for a face it leaves alone. */
    private static final int NO_TINT = -1;

    /** Minecraft's plains colours, for a biome or a world that can't be asked. */
    private static final int PLAINS_GRASS = 0x91BD59;
    private static final int PLAINS_FOLIAGE = 0x77AB2F;
    private static final int PLAINS_WATER = 0x3F76E4;

    private BlockTints() {
    }

    /** Whose colour a face with this tint index takes: {@link #NONE}, a biome's or {@link #BAKED}. */
    static int kind(BlockState state, int tintIndex) {
        int answer = ask(state, MARKERS, tintIndex);
        if (answer == NO_TINT) {
            return NONE;
        }
        return switch (answer & WHITE) {
            case GRASS_MARK -> GRASS;
            case FOLIAGE_MARK -> FOLIAGE;
            case WATER_MARK -> WATER;
            default -> BAKED;
        };
    }

    /** The colour (0xRRGGBB) to bake into a face whose {@link #kind} is {@link #BAKED}. */
    static int baked(BlockState state, int tintIndex) {
        return ask(state, PLAINS, tintIndex) & WHITE;
    }

    private static int ask(BlockState state, BlockAndTintGetter world, int tintIndex) {
        var colours = Minecraft.getInstance().getBlockColors();
        try {
            return colours.getColor(state, world, BlockPos.ZERO, tintIndex);
        } catch (Throwable t) {
            // A provider that wants more of a world: most answer without one, with their default colour
            try {
                return colours.getColor(state, null, null, tintIndex);
            } catch (Throwable t2) {
                return NO_TINT;
            }
        }
    }

    /** A biome's grass, foliage and water colours (0xRRGGBB), as the chunk terrain gets them; the plains' without a biome. */
    static int[] of(Biome biome) {
        return new int[]{colour(BiomeColors.GRASS_COLOR_RESOLVER, biome), colour(BiomeColors.FOLIAGE_COLOR_RESOLVER, biome),
                colour(BiomeColors.WATER_COLOR_RESOLVER, biome)};
    }

    private static int colour(ColorResolver resolver, Biome biome) {
        if (biome != null) {
            try {
                return resolver.getColor(biome, 0.0, 0.0) & WHITE;
            } catch (Throwable t) {
                // A mod's resolver or biome that can't say
            }
        }
        return resolver == BiomeColors.GRASS_COLOR_RESOLVER ? PLAINS_GRASS : resolver == BiomeColors.FOLIAGE_COLOR_RESOLVER ? PLAINS_FOLIAGE
                : resolver == BiomeColors.WATER_COLOR_RESOLVER ? PLAINS_WATER : WHITE;
    }

    private static final StandIn MARKERS = new StandIn() {
        @Override
        public int getBlockTint(BlockPos pos, ColorResolver resolver) {
            return resolver == BiomeColors.GRASS_COLOR_RESOLVER ? GRASS_MARK : resolver == BiomeColors.FOLIAGE_COLOR_RESOLVER ? FOLIAGE_MARK
                    : resolver == BiomeColors.WATER_COLOR_RESOLVER ? WATER_MARK : WHITE;
        }
    };

    private static final StandIn PLAINS = new StandIn() {
        @Override
        public int getBlockTint(BlockPos pos, ColorResolver resolver) {
            ClientLevel level = Minecraft.getInstance().level;
            Biome plains = level == null ? null : level.registryAccess().registry(Registries.BIOME).map(biomes -> biomes.get(Biomes.PLAINS)).orElse(null);
            return colour(resolver, plains);
        }
    };

    /** An empty world of air. */
    private abstract static class StandIn implements BlockAndTintGetter {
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
