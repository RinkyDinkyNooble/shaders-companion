package com.rinkynooble.shaderscompanion.fabric;

import com.rinkynooble.shaderscompanion.mixin.SpriteContentsAccessor;
import com.rinkynooble.shaderscompanion.platform.ClientPlatform;
import com.rinkynooble.shaderscompanion.platform.Liquid;
import java.util.List;
import net.minecraft.client.renderer.ItemBlockRenderTypes;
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
 * {@link ClientPlatform} on Fabric: vanilla's models, which draw in their block's one chunk render type (Fabric has no
 * model data; a model's quads are all its render type's).
 */
public final class FabricClientPlatform implements ClientPlatform {
    @Override
    public @Nullable Object modelData(BakedModel model, BlockState state, BlockAndTintGetter level, BlockPos pos) {
        return null;
    }

    @Override
    public List<BakedQuad> blockQuads(BakedModel model, BlockState state, @Nullable Direction side, RandomSource random, @Nullable Object data, @Nullable RenderType type) {
        if (type != null && type != ItemBlockRenderTypes.getChunkRenderType(state)) {
            return List.of();
        }
        return model.getQuads(state, side, random);
    }

    @Override
    public List<RenderType> blockRenderTypes(BakedModel model, BlockState state, RandomSource random, @Nullable Object data) {
        return List.of(ItemBlockRenderTypes.getChunkRenderType(state));
    }

    @Override
    public int pixel(TextureAtlasSprite sprite, int x, int y) {
        return ((SpriteContentsAccessor) sprite.contents()).shaderscompanion$originalImage().getPixelRGBA(x, y);
    }

    @Override
    public TextureAtlasSprite particleIcon(BakedModel model) {
        return model.getParticleIcon();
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
