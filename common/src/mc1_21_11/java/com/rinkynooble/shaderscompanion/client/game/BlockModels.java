package com.rinkynooble.shaderscompanion.client.game;

import com.rinkynooble.shaderscompanion.mixin.SpriteContentsAccessor;
import com.rinkynooble.shaderscompanion.platform.ClientPlatform;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.builders.UVPair;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.BlockModelPart;
import net.minecraft.client.renderer.block.model.BlockStateModel;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.ARGB;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3fc;

/**
 * A block's model in plain numbers, in the words of Minecraft 1.21.11: its quads, its particle sprite and whether it is see-through.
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
        List<BlockModelPart> parts = parts(state, random, null, null);
        List<Quad> quads = new ArrayList<>();
        for (Direction side : DIRECTIONS) {
            for (BlockModelPart part : parts) {
                add(quads, part.getQuads(side), side);
            }
        }
        for (BlockModelPart part : parts) {
            add(quads, part.getQuads(null), null);
        }
        return quads;
    }

    /**
     * The quads of the block at this place that aren't see-through, as the chunk renderer draws them there; null when its
     * model is drawn in no chunk layer at all.
     */
    public static @Nullable List<Quad> opaqueQuads(BlockState state, ClientLevel level, BlockPos pos, RandomSource random) {
        List<BlockModelPart> parts = parts(state, random, level, pos);
        if (parts.isEmpty()) {
            return null;
        }
        List<Quad> quads = new ArrayList<>();
        for (BlockModelPart part : parts) {
            if (ClientPlatform.INSTANCE.layer(part, state) == ChunkSectionLayer.TRANSLUCENT) {
                continue;
            }
            add(quads, part.getQuads(null), null);
            for (Direction side : DIRECTIONS) {
                add(quads, part.getQuads(side), side);
            }
        }
        return quads;
    }

    /** Whether a block state's model has see-through parts (stained glass, ice, slime). */
    public static boolean translucent(BlockState state, RandomSource random) {
        return parts(state, random, null, null).stream().anyMatch(part -> ClientPlatform.INSTANCE.layer(part, state) == ChunkSectionLayer.TRANSLUCENT);
    }

    /** Whether a block state's model is drawn cut out, with holes and without shades between (grass, rails); so is one with no parts at all. */
    public static boolean cutOut(BlockState state, RandomSource random) {
        List<BlockModelPart> parts = parts(state, random, null, null);
        return parts.isEmpty() || parts.stream().anyMatch(part -> cutOut(ClientPlatform.INSTANCE.layer(part, state)));
    }

    private static boolean cutOut(ChunkSectionLayer layer) {
        return layer != ChunkSectionLayer.SOLID && layer != ChunkSectionLayer.TRANSLUCENT;
    }

    /** The sprite of a block state's break particles. */
    public static TextureAtlasSprite particle(BlockState state) {
        return model(state).particleIcon();
    }

    /** A pixel of a sprite's first frame, ABGR (red in the low byte). */
    public static int pixel(TextureAtlasSprite sprite, int x, int y) {
        return ARGB.toABGR(((SpriteContentsAccessor) sprite.contents()).shaderscompanion$originalImage().getPixel(x, y));
    }

    private static BlockStateModel model(BlockState state) {
        return Minecraft.getInstance().getBlockRenderer().getBlockModel(state);
    }

    private static List<BlockModelPart> parts(BlockState state, RandomSource random, @Nullable ClientLevel level, @Nullable BlockPos pos) {
        List<BlockModelPart> parts = new ArrayList<>(2);
        random.setSeed(SEED);
        ClientPlatform.INSTANCE.collectParts(model(state), state, random, level, pos, parts);
        return parts;
    }

    private static void add(List<Quad> quads, List<BakedQuad> baked, @Nullable Direction side) {
        for (BakedQuad quad : baked) {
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
            quads.add(new Quad(side != null ? side : quad.direction(), corners, uvs, quad.sprite(), quad.tintIndex(), quad.lightEmission() * 0x11));
        }
    }
}
