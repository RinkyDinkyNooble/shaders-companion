package com.rinkynooble.shaderscompanion.platform;

import java.util.List;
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
 * The client's part of {@link Platform}, loaded only in a game with a client: block models, where NeoForge adds
 * models that depend on where they are (connected and modded models) and per-part chunk layers to vanilla's (Fabric
 * models are vanilla's, with their chunk layer from the block). Since 1.21.5 a block model is a list of parts, each with
 * its own quads.
 */
public interface ClientPlatform {
    ClientPlatform INSTANCE = Platform.load(ClientPlatform.class);

    /**
     * A block model's parts. With a level and position, the model as it is there (NeoForge's connected and modded
     * models); else as it is alone.
     */
    void collectParts(BlockStateModel model, BlockState state, RandomSource random, @Nullable BlockAndTintGetter level, @Nullable BlockPos pos,
                      List<BlockModelPart> out);

    /** The chunk layer a part is drawn in (NeoForge's parts have their own; Fabric's is the block's). */
    ChunkSectionLayer layer(BlockModelPart part, BlockState state);

    /** The light a block gives at a position (NeoForge lets a block's light depend on where it is; Fabric's is the state's). */
    int lightEmission(BlockState state, BlockGetter level, BlockPos pos);

    /** Every liquid, water and lava included; none where this loader's liquids aren't read yet (packs then have no fluid table). */
    default List<Liquid> liquids() {
        return List.of();
    }
}
