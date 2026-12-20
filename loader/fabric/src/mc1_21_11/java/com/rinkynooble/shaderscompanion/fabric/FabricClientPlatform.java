package com.rinkynooble.shaderscompanion.fabric;

import com.rinkynooble.shaderscompanion.platform.ClientPlatform;
import com.rinkynooble.shaderscompanion.platform.Liquid;
import java.util.List;
import net.minecraft.client.renderer.ItemBlockRenderTypes;
import net.minecraft.client.renderer.block.model.BlockModelPart;
import net.minecraft.client.renderer.block.model.BlockStateModel;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

/**
 * {@link ClientPlatform} on Fabric: vanilla's models, which draw in their block's one chunk layer (a model's quads are
 * all that layer's), the same wherever they are.
 */
public final class FabricClientPlatform implements ClientPlatform {
    @Override
    public void collectParts(BlockStateModel model, BlockState state, RandomSource random, @Nullable BlockAndTintGetter level, @Nullable BlockPos pos,
                             List<BlockModelPart> out) {
        out.addAll(model.collectParts(random));
    }

    @Override
    public ChunkSectionLayer layer(BlockModelPart part, BlockState state) {
        return ItemBlockRenderTypes.getChunkRenderType(state);
    }

    @Override
    public int lightEmission(BlockState state, BlockGetter level, BlockPos pos) {
        return state.getLightEmission();
    }

    @Override
    public List<Liquid> liquids() {
        return FabricLiquid.all();
    }
}
