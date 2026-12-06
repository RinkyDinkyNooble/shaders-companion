package com.rinkynooble.shaderscompanion.platform;

import java.util.List;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

/**
 * The client's part of {@link Platform}, loaded only in a game with a client: block models, where Forge and NeoForge add
 * model data and per-model render types to vanilla's (Fabric models are vanilla's, with their render type from the
 * block).
 */
public interface ClientPlatform {
    ClientPlatform INSTANCE = Platform.load(ClientPlatform.class);

    /**
     * A block model's quads on one side (null: the quads not culled by any side) for one render type (null: all of them).
     * With a level and position, the model's data from there (Forge's and NeoForge's connected and modded models); else
     * none.
     */
    List<BakedQuad> blockQuads(BakedModel model, BlockState state, @Nullable Direction side, RandomSource random,
                               @Nullable BlockAndTintGetter level, @Nullable BlockPos pos, @Nullable RenderType type);

    /** The chunk render types a block model draws in (solid, cutout, translucent ...). */
    List<RenderType> blockRenderTypes(BakedModel model, BlockState state, RandomSource random, @Nullable BlockAndTintGetter level, @Nullable BlockPos pos);

    /** The model's particle sprite, without model data. */
    TextureAtlasSprite particleIcon(BakedModel model);

    /** The light a block gives at a position (NeoForge lets a block's light depend on where it is; Fabric's is the state's). */
    int lightEmission(BlockState state, BlockGetter level, BlockPos pos);
}
