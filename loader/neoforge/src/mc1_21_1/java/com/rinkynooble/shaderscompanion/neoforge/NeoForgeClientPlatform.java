package com.rinkynooble.shaderscompanion.neoforge;

import com.rinkynooble.shaderscompanion.mixin.SpriteContentsAccessor;
import com.rinkynooble.shaderscompanion.platform.ClientPlatform;
import com.rinkynooble.shaderscompanion.platform.Liquid;
import java.util.ArrayList;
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
import net.neoforged.neoforge.client.model.data.ModelData;
import org.jetbrains.annotations.Nullable;

/** {@link ClientPlatform} on NeoForge: models with their model data and their own render types. */
public final class NeoForgeClientPlatform implements ClientPlatform {
    private static ModelData orEmpty(@Nullable Object data) {
        return data instanceof ModelData given ? given : ModelData.EMPTY;
    }

    @Override
    public @Nullable Object modelData(BakedModel model, BlockState state, BlockAndTintGetter level, BlockPos pos) {
        try {
            // A modded shape can ask its block entity, whose data the level holds for the chunk renderer
            ModelData given = state.hasBlockEntity() ? level.getModelData(pos) : null;
            return model.getModelData(level, pos, state, given == null ? ModelData.EMPTY : given);
        } catch (RuntimeException | LinkageError e) {
            return null;
        }
    }

    @Override
    public List<BakedQuad> blockQuads(BakedModel model, BlockState state, @Nullable Direction side, RandomSource random, @Nullable Object data, @Nullable RenderType type) {
        return model.getQuads(state, side, random, orEmpty(data), type);
    }

    @Override
    public List<RenderType> blockRenderTypes(BakedModel model, BlockState state, RandomSource random, @Nullable Object data) {
        List<RenderType> types = new ArrayList<>(2);
        for (RenderType type : model.getRenderTypes(state, random, orEmpty(data))) {
            types.add(type);
        }
        return types;
    }

    @Override
    public int pixel(TextureAtlasSprite sprite, int x, int y) {
        return ((SpriteContentsAccessor) sprite.contents()).shaderscompanion$originalImage().getPixelRGBA(x, y);
    }

    @Override
    public TextureAtlasSprite particleIcon(BakedModel model) {
        return model.getParticleIcon(ModelData.EMPTY);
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
