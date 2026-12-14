package com.rinkynooble.shaderscompanion.client.game;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.lighting.LightEngine;
import net.minecraft.world.phys.shapes.Shapes;

/** How blocks hold light back, as Minecraft's light engine asks them, in the words of Minecraft 1.20.1 to 1.21.1. */
public final class LightCalls {
    private LightCalls() {
    }

    /** How much light a block takes away, 0 to 15. */
    public static int opacity(BlockState state, BlockGetter level, BlockPos pos) {
        return state.getLightBlock(level, pos);
    }

    /** Whether light can go from one block to the next in this direction: their shapes don't close the side between them. */
    public static boolean passes(BlockGetter level, BlockPos from, BlockState fromState, BlockPos to, BlockState toState, Direction direction) {
        return !Shapes.faceShapeOccludes(LightEngine.getOcclusionShape(level, from, fromState, direction),
                LightEngine.getOcclusionShape(level, to, toState, direction.getOpposite()));
    }

    /** Whether a block is a full opaque cube where it stands. */
    public static boolean solid(BlockState state, BlockGetter level, BlockPos pos) {
        return state.isSolidRender(level, pos);
    }
}
