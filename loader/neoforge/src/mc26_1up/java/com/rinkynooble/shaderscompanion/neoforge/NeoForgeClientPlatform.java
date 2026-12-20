package com.rinkynooble.shaderscompanion.neoforge;

import com.rinkynooble.shaderscompanion.platform.ClientPlatform;
import com.rinkynooble.shaderscompanion.platform.Liquid;
import java.util.List;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

/**
 * {@link ClientPlatform} on NeoForge: a model's parts as they are at a position (connected and data-driven models, from
 * the block entity's model data the level hands out).
 */
public final class NeoForgeClientPlatform implements ClientPlatform {
    @Override
    public void collectParts(BlockStateModel model, BlockState state, RandomSource random, @Nullable BlockAndTintGetter level, @Nullable BlockPos pos,
                             List<BlockStateModelPart> out) {
        if (level != null && pos != null) {
            int size = out.size();
            try {
                model.collectParts(level, pos, state, random, out);
                return;
            } catch (RuntimeException | LinkageError e) {
                // A modded model that can't be asked from here: as it is alone
                out.subList(size, out.size()).clear();
            }
        }
        model.collectParts(random, out);
    }

    @Override
    public int lightEmission(BlockState state, BlockGetter level, BlockPos pos) {
        return state.getLightEmission(level, pos);
    }

    @Override
    public List<Liquid> liquids() {
        return NeoForgeLiquid.all();
    }
}
