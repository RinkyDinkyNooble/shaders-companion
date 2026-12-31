package com.rinkynooble.shaderscompanion.client.game;

import com.rinkynooble.shaderscompanion.mixin.SpriteContentsAccessor;
import com.rinkynooble.shaderscompanion.platform.ClientPlatform;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.builders.UVPair;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.ARGB;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3fc;

/**
 * A block's model in plain numbers, in the words of Minecraft 26.1 and later (a quad says its layer itself): its quads, its particle sprite and whether it is see-through.
 * A model that is picked at random is always the same one here.
 */
public final class BlockModels {
    private static final Direction[] DIRECTIONS = Direction.values();
    private static final long SEED = 42L;

    /**
     * One quad of a model.
     *
     * @param face      the side that culls it, else the side it looks to
     * @param corners   its four corners in the block, x y z each
     * @param uvs       the texture coordinates there (in its sprite's atlas), u v each
     * @param tintIndex what its tint provider is asked for, or -1 for none
     * @param light     the least light it is drawn with, whatever the light around it: block light in the low four bits, sky
     *                  light in the four above
     */
    public record Quad(Direction face, float[] corners, float[] uvs, TextureAtlasSprite sprite, int tintIndex, int light) {
    }

    private BlockModels() {
    }

    /** All quads of a block state's model as it stands alone: those each side culls (down to east), then those none does. Any thread with a random of its own. */
    public static List<Quad> quads(BlockState state, RandomSource random) {
        List<BlockStateModelPart> parts = parts(state, random, null, null);
        List<Quad> quads = new ArrayList<>();
        for (Direction side : DIRECTIONS) {
            for (BlockStateModelPart part : parts) {
                add(quads, part.getQuads(side), side, false);
            }
        }
        for (BlockStateModelPart part : parts) {
            add(quads, part.getQuads(null), null, false);
        }
        return quads;
    }

    /**
     * The quads of the block at this place that aren't see-through, as the chunk renderer draws them there; null when its
     * model is drawn in no chunk layer at all.
     */
    public static @Nullable List<Quad> opaqueQuads(BlockState state, ClientLevel level, BlockPos pos, RandomSource random) {
        List<BlockStateModelPart> parts = parts(state, random, level, pos);
        if (parts.isEmpty()) {
            return null;
        }
        List<Quad> quads = new ArrayList<>();
        for (BlockStateModelPart part : parts) {
            add(quads, part.getQuads(null), null, true);
            for (Direction side : DIRECTIONS) {
                add(quads, part.getQuads(side), side, true);
            }
        }
        return quads;
    }

    /** Whether a block state's model has see-through parts (stained glass, ice, slime). */
    public static boolean translucent(BlockState state, RandomSource random) {
        for (BlockStateModelPart part : parts(state, random, null, null)) {
            if (translucent(part.getQuads(null))) {
                return true;
            }
            for (Direction side : DIRECTIONS) {
                if (translucent(part.getQuads(side))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean translucent(List<BakedQuad> quads) {
        return quads.stream().anyMatch(quad -> quad.materialInfo().layer() == ChunkSectionLayer.TRANSLUCENT);
    }

    /** Whether a block state's model is drawn cut out, with holes and without shades between (grass, rails); so is one with no quads at all. */
    public static boolean cutOut(BlockState state, RandomSource random) {
        List<BakedQuad> quads = new ArrayList<>();
        for (BlockStateModelPart part : parts(state, random, null, null)) {
            quads.addAll(part.getQuads(null));
            for (Direction side : DIRECTIONS) {
                quads.addAll(part.getQuads(side));
            }
        }
        return quads.isEmpty() || quads.stream().map(quad -> quad.materialInfo().layer())
                .anyMatch(layer -> layer != ChunkSectionLayer.SOLID && layer != ChunkSectionLayer.TRANSLUCENT);
    }

    /** The sprite of a block state's break particles. */
    public static TextureAtlasSprite particle(BlockState state) {
        return model(state).particleMaterial().sprite();
    }

    /** A pixel of a sprite's first frame, ABGR (red in the low byte). */
    public static int pixel(TextureAtlasSprite sprite, int x, int y) {
        return ARGB.toABGR(((SpriteContentsAccessor) sprite.contents()).shaderscompanion$originalImage().getPixel(x, y));
    }

    private static BlockStateModel model(BlockState state) {
        return Minecraft.getInstance().getModelManager().getBlockStateModelSet().get(state);
    }

    private static List<BlockStateModelPart> parts(BlockState state, RandomSource random, @Nullable ClientLevel level, @Nullable BlockPos pos) {
        List<BlockStateModelPart> parts = new ArrayList<>(2);
        random.setSeed(SEED);
        ClientPlatform.INSTANCE.collectParts(model(state), state, random, level, pos, parts);
        return parts;
    }

    private static void add(List<Quad> quads, List<BakedQuad> baked, @Nullable Direction side, boolean onlyOpaque) {
        for (BakedQuad quad : baked) {
            if (onlyOpaque && quad.materialInfo().layer() == ChunkSectionLayer.TRANSLUCENT) {
                continue;
            }
            float[] corners = new float[12];
            float[] uvs = new float[8];
            for (int v = 0; v < 4; v++) {
                Vector3fc corner = quad.position(v);
                corners[v * 3] = corner.x();
                corners[v * 3 + 1] = corner.y();
                corners[v * 3 + 2] = corner.z();
                uvs[v * 2] = UVPair.unpackU(quad.packedUV(v));
                uvs[v * 2 + 1] = UVPair.unpackV(quad.packedUV(v));
            }
            quads.add(new Quad(side != null ? side : quad.direction(), corners, uvs, quad.materialInfo().sprite(), quad.materialInfo().tintIndex(),
                    quad.materialInfo().lightEmission() * 0x11));
        }
    }
}
