package com.rinkynooble.shaderscompanion.neoforge;

import com.rinkynooble.shaderscompanion.platform.ClientPlatform;
import java.util.ArrayList;
import java.util.List;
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
 * {@link ClientPlatform} on NeoForge: a model's parts as they are at a position (connected and data-driven models, from
 * the block entity's model data the level hands out), each part in its own chunk layer.
 */
public final class NeoForgeClientPlatform implements ClientPlatform {
    private static List<BlockModelPart> parts(BlockStateModel model, BlockState state, RandomSource random, @Nullable BlockAndTintGetter level, @Nullable BlockPos pos) {
        if (level != null && pos != null) {
            try {
                return model.collectParts(level, pos, state, random);
            } catch (RuntimeException e) {
                // A modded model that can't be asked from here: as it is alone
            }
        }
        return model.collectParts(random);
    }

    @Override
    public List<BakedQuad> blockQuads(BlockStateModel model, BlockState state, @Nullable Direction side, RandomSource random, @Nullable BlockAndTintGetter level,
                                      @Nullable BlockPos pos, @Nullable ChunkSectionLayer layer) {
        List<BakedQuad> quads = new ArrayList<>();
        for (BlockModelPart part : parts(model, state, random, level, pos)) {
            if (layer == null || part.getRenderType(state) == layer) {
                quads.addAll(part.getQuads(side));
            }
        }
        return quads;
    }

    @Override
    public List<ChunkSectionLayer> blockLayers(BlockStateModel model, BlockState state, RandomSource random, @Nullable BlockAndTintGetter level, @Nullable BlockPos pos) {
        List<ChunkSectionLayer> layers = new ArrayList<>(2);
        for (BlockModelPart part : parts(model, state, random, level, pos)) {
            ChunkSectionLayer layer = part.getRenderType(state);
            if (!layers.contains(layer)) {
                layers.add(layer);
            }
        }
        return layers;
    }

    @Override
    public TextureAtlasSprite particleIcon(BlockStateModel model) {
        return model.particleIcon();
    }

    @Override
    public int lightEmission(BlockState state, BlockGetter level, BlockPos pos) {
        return state.getLightEmission(level, pos);
    }
}
