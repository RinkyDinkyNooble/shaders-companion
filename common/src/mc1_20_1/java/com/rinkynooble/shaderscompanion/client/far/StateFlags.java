package com.rinkynooble.shaderscompanion.client.far;

import net.minecraft.client.renderer.ItemBlockRenderTypes;
import net.minecraft.client.renderer.RenderType;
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
 * FarNodes#THIN}, {@link FarNodes#SHEER}, {@link FarNodes#OPAQUE}, {@link FarNodes#CLEAR}), asked of Minecraft: the part
 * of {@link FarNodes} that depends on its version. Modded blocks may want a real world for an answer: they throw then.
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
        try {
            return !state.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty();
        } catch (RuntimeException e) {
            return true;
        }
    }

    private static boolean opaque(BlockState state) {
        try {
            return state.isSolidRender(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
        } catch (RuntimeException e) {
            // Never counted as hiding anything
            return false;
        }
    }

    /** A liquid block drawn in the translucent layer (not water, which has its own flag); false when it can't say. */
    private static boolean clearLiquid(BlockState state) {
        try {
            Fluid fluid = state.getFluidState().getType();
            if (fluid instanceof FlowingFluid flowing) {
                // Mods set the layer of the still fluid, sometimes only of it
                fluid = flowing.getSource();
            }
            return ItemBlockRenderTypes.getRenderLayer(fluid.defaultFluidState()) == RenderType.translucent();
        } catch (RuntimeException e) {
            return false;
        }
    }
}
