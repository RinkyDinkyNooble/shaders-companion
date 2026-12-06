package com.rinkynooble.shaderscompanion.neoforge;

import com.rinkynooble.shaderscompanion.platform.ClientPlatform;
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
    private static ModelData data(BakedModel model, BlockState state, @Nullable BlockAndTintGetter level, @Nullable BlockPos pos) {
        if (level == null || pos == null) {
            return ModelData.EMPTY;
        }
        try {
            return model.getModelData(level, pos, state, ModelData.EMPTY);
        } catch (RuntimeException e) {
            return ModelData.EMPTY;
        }
    }

    @Override
    public List<BakedQuad> blockQuads(BakedModel model, BlockState state, @Nullable Direction side, RandomSource random, @Nullable BlockAndTintGetter level,
                                      @Nullable BlockPos pos, @Nullable RenderType type) {
        return model.getQuads(state, side, random, data(model, state, level, pos), type);
    }

    @Override
    public List<RenderType> blockRenderTypes(BakedModel model, BlockState state, RandomSource random, @Nullable BlockAndTintGetter level, @Nullable BlockPos pos) {
        List<RenderType> types = new ArrayList<>(2);
        for (RenderType type : model.getRenderTypes(state, random, data(model, state, level, pos))) {
            types.add(type);
        }
        return types;
    }

    @Override
    public TextureAtlasSprite particleIcon(BakedModel model) {
        return model.getParticleIcon(ModelData.EMPTY);
    }

    @Override
    public int lightEmission(BlockState state, BlockGetter level, BlockPos pos) {
        return state.getLightEmission(level, pos);
    }
}
