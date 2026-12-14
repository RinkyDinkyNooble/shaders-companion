package com.rinkynooble.shaderscompanion.client.far;

import com.rinkynooble.shaderscompanion.client.game.ClientCalls;
import com.rinkynooble.shaderscompanion.compat.LevelCalls;
import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.Fluid;

/**
 * What the far store needs to know about a block state ({@link FarNodes#OPEN}, {@link FarNodes#WATER}, {@link
 * FarNodes#THIN}, {@link FarNodes#SHEER}, {@link FarNodes#OPAQUE}, {@link FarNodes#CLEAR}), asked of
 * Minecraft. Modded blocks may want a real world for an answer, or were made for another version of their mod: they
 * throw then, and the store goes on without ({@link #answer}).
 */
final class StateFlags {
    private StateFlags() {
    }

    static byte of(BlockState state) {
        byte flags = 0;
        if (state.is(Blocks.WATER)) {
            flags |= FarNodes.WATER;
        }
        if (state.isAir()) {
            flags |= FarNodes.OPEN | FarNodes.CLEAR;
        } else if (state.getFluidState().is(FluidTags.WATER) && !state.canOcclude()) {
            // Water, and plants standing in it (kelp, seagrass): a face next to them is seen
            flags |= FarNodes.OPEN;
        } else if (state.getBlock() instanceof LiquidBlock && !state.getFluidState().isEmpty() && clearLiquid(state)) {
            // A modded liquid one sees through (brine): drawn as glass is, in its own colour
            flags |= FarNodes.SHEER;
        } else if (state.getFluidState().isEmpty() && !state.canOcclude()) {
            if (collides(state)) {
                flags |= FarNodes.SHEER;
            } else if (!(state.getBlock() instanceof SnowLayerBlock)) {
                flags |= FarNodes.THIN | FarNodes.CLEAR;
            }
        }
        return opaque(state) ? (byte) (flags | FarNodes.OPAQUE) : flags;
    }

    private static boolean collides(BlockState state) {
        return answer(() -> !state.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty(), true);
    }

    /** Whether it hides what is behind it: never, when it can't say. */
    private static boolean opaque(BlockState state) {
        return answer(() -> LevelCalls.isSolid(state), false);
    }

    /** A liquid block drawn in the translucent layer (not water, which has its own flag); false when it can't say. */
    private static boolean clearLiquid(BlockState state) {
        return answer(() -> {
            Fluid fluid = state.getFluidState().getType();
            if (fluid instanceof FlowingFluid flowing) {
                // Mods set the layer of the still fluid, sometimes only of it
                fluid = flowing.getSource();
            }
            return ClientCalls.isTranslucent(fluid.defaultFluidState());
        }, false);
    }

    /** What a block says, or {@code otherwise} when it throws, whatever it is: a missing method of its mod is an error, not an exception. */
    static boolean answer(BooleanSupplier question, boolean otherwise) {
        try {
            return question.getAsBoolean();
        } catch (Throwable t) {
            return otherwise;
        }
    }
}
