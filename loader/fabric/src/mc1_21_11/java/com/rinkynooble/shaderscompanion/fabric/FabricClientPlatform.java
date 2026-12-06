package com.rinkynooble.shaderscompanion.fabric;

import com.rinkynooble.shaderscompanion.platform.ClientPlatform;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.renderer.ItemBlockRenderTypes;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.BlockModelPart;
import net.minecraft.client.renderer.block.model.BlockStateModel;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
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
    public List<BakedQuad> blockQuads(BlockStateModel model, BlockState state, @Nullable Direction side, RandomSource random, @Nullable BlockAndTintGetter level,
                                      @Nullable BlockPos pos, @Nullable ChunkSectionLayer layer) {
        if (layer != null && layer != ItemBlockRenderTypes.getChunkRenderType(state)) {
            return List.of();
        }
        List<BlockModelPart> parts = model.collectParts(random);
        if (parts.size() == 1) {
            return parts.get(0).getQuads(side);
        }
        List<BakedQuad> quads = new ArrayList<>();
        for (BlockModelPart part : parts) {
            quads.addAll(part.getQuads(side));
        }
        return quads;
    }

    @Override
    public List<ChunkSectionLayer> blockLayers(BlockStateModel model, BlockState state, RandomSource random, @Nullable BlockAndTintGetter level, @Nullable BlockPos pos) {
        return List.of(ItemBlockRenderTypes.getChunkRenderType(state));
    }

    @Override
    public TextureAtlasSprite particleIcon(BlockStateModel model) {
        return model.particleIcon();
    }

    @Override
    public int lightEmission(BlockState state, BlockGetter level, BlockPos pos) {
        return state.getLightEmission();
    }
}
