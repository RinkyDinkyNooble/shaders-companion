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
     * What the block at a place tells its model (Forge's and NeoForge's model data: the arms of a cable, what a frame block
     * looks like), for the two methods below; null when nothing does.
     */
    @Nullable Object modelData(BakedModel model, BlockState state, BlockAndTintGetter level, BlockPos pos);

    /**
     * A block model's quads on one side (null: the quads not culled by any side) for one render type (null: all of them),
     * with the model data of the place it stands at (null: as it is alone).
     */
    List<BakedQuad> blockQuads(BakedModel model, BlockState state, @Nullable Direction side, RandomSource random, @Nullable Object data, @Nullable RenderType type);

    /** The chunk render types a block model draws in (solid, cutout, translucent ...). */
    List<RenderType> blockRenderTypes(BakedModel model, BlockState state, RandomSource random, @Nullable Object data);

    /** The model's particle sprite, without model data. */
    TextureAtlasSprite particleIcon(BakedModel model);

    /** A pixel of a sprite's first frame, ABGR (red in the low byte). */
    int pixel(TextureAtlasSprite sprite, int x, int y);

    /** The light a block gives at a position (NeoForge lets a block's light depend on where it is; Fabric's is the state's). */
    int lightEmission(BlockState state, BlockGetter level, BlockPos pos);

    /** Every liquid, water and lava included; none where this loader's liquids aren't read yet (packs then have no fluid table). */
    default List<Liquid> liquids() {
        return List.of();
    }
}
