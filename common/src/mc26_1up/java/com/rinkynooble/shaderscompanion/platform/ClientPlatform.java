package com.rinkynooble.shaderscompanion.platform;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

/**
 * The client's part of {@link Platform}, loaded only in a game with a client: block models, where NeoForge adds
 * models that depend on where they are (connected and modded models) to vanilla's. Since Minecraft 26.1 a block model is
 * a list of parts whose quads each carry their own chunk layer (in its material), so the layers are read from the quads
 * on both loaders.
 */
public interface ClientPlatform {
    ClientPlatform INSTANCE = Platform.load(ClientPlatform.class);

    /**
     * A block model's parts. With a level and position, the model as it is there (NeoForge's connected and modded
     * models); else as it is alone.
     */
    void collectParts(BlockStateModel model, BlockState state, RandomSource random, @Nullable BlockAndTintGetter level, @Nullable BlockPos pos,
                      List<BlockStateModelPart> out);

    /** The light a block gives at a position (NeoForge lets a block's light depend on where it is; Fabric's is the state's). */
    int lightEmission(BlockState state, BlockGetter level, BlockPos pos);

    /** A block state's model, as the chunk renderer draws it. */
    static BlockStateModel blockModel(BlockState state) {
        return Minecraft.getInstance().getModelManager().getBlockStateModelSet().get(state);
    }

    /**
     * A block model's quads on one side (null: the quads not culled by any side) in one chunk layer (null: all of them).
     * With a level and position, the model as it is there; else as it is alone.
     */
    default List<BakedQuad> blockQuads(BlockStateModel model, BlockState state, @Nullable Direction side, RandomSource random,
                                       @Nullable BlockAndTintGetter level, @Nullable BlockPos pos, @Nullable ChunkSectionLayer layer) {
        List<BlockStateModelPart> parts = new ArrayList<>(2);
        this.collectParts(model, state, random, level, pos, parts);
        if (parts.size() == 1 && layer == null) {
            return parts.get(0).getQuads(side);
        }
        List<BakedQuad> quads = new ArrayList<>();
        for (BlockStateModelPart part : parts) {
            for (BakedQuad quad : part.getQuads(side)) {
                if (layer == null || quad.materialInfo().layer() == layer) {
                    quads.add(quad);
                }
            }
        }
        return quads;
    }

    /** The chunk layers a block model draws in (solid, cutout, translucent ...), from its quads on every side. */
    default List<ChunkSectionLayer> blockLayers(BlockStateModel model, BlockState state, RandomSource random, @Nullable BlockAndTintGetter level,
                                                @Nullable BlockPos pos) {
        List<BlockStateModelPart> parts = new ArrayList<>(2);
        this.collectParts(model, state, random, level, pos, parts);
        List<ChunkSectionLayer> layers = new ArrayList<>(2);
        for (BlockStateModelPart part : parts) {
            addLayers(part.getQuads(null), layers);
            for (Direction side : Direction.values()) {
                addLayers(part.getQuads(side), layers);
            }
        }
        return layers;
    }

    private static void addLayers(List<BakedQuad> quads, List<ChunkSectionLayer> layers) {
        for (BakedQuad quad : quads) {
            ChunkSectionLayer layer = quad.materialInfo().layer();
            if (!layers.contains(layer)) {
                layers.add(layer);
            }
        }
    }

    /** The model's particle sprite, as it is alone. */
    default TextureAtlasSprite particleIcon(BlockStateModel model) {
        return model.particleMaterial().sprite();
    }
}
