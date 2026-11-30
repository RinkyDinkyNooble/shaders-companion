package com.rinkynooble.shaderscompanion.platform;

import java.util.List;
import net.minecraft.client.renderer.block.model.BakedQuad;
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
 * The client's part of {@link Platform}, loaded only in a game with a client: block models, where NeoForge adds
 * models that depend on where they are (connected and modded models) and per-part chunk layers to vanilla's (Fabric
 * models are vanilla's, with their chunk layer from the block). Since 1.21.5 a block model is a list of parts, each with
 * its own quads.
 */
public interface ClientPlatform {
    ClientPlatform INSTANCE = Platform.load(ClientPlatform.class);

    /**
     * A block model's quads on one side (null: the quads not culled by any side) in one chunk layer (null: all of them).
     * With a level and position, the model as it is there (NeoForge's connected and modded models); else as it is alone.
     */
    List<BakedQuad> blockQuads(BlockStateModel model, BlockState state, @Nullable Direction side, RandomSource random,
                               @Nullable BlockAndTintGetter level, @Nullable BlockPos pos, @Nullable ChunkSectionLayer layer);

    /** The chunk layers a block model draws in (solid, cutout, translucent ...). */
    List<ChunkSectionLayer> blockLayers(BlockStateModel model, BlockState state, RandomSource random, @Nullable BlockAndTintGetter level, @Nullable BlockPos pos);

    /** The model's particle sprite, as it is alone. */
    TextureAtlasSprite particleIcon(BlockStateModel model);

    /** The light a block gives at a position (NeoForge lets a block's light depend on where it is; Fabric's is the state's). */
    int lightEmission(BlockState state, BlockGetter level, BlockPos pos);
}
