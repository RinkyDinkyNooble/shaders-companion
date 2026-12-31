package com.rinkynooble.shaderscompanion.client.game;

import com.rinkynooble.shaderscompanion.platform.ClientPlatform;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

/**
 * A block's model in plain numbers, in the words of Minecraft 1.20.1 to 1.21.1: its quads, its particle sprite and whether it is see-through.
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
        BakedModel model = model(state);
        List<Quad> quads = new ArrayList<>();
        for (Direction side : DIRECTIONS) {
            add(quads, model, state, side, random, null, null);
        }
        add(quads, model, state, null, random, null, null);
        return quads;
    }

    /**
     * The quads of the block at this place that aren't see-through, as the chunk renderer draws them there; null when its
     * model is drawn in no chunk layer at all.
     */
    public static @Nullable List<Quad> opaqueQuads(BlockState state, ClientLevel level, BlockPos pos, RandomSource random) {
        BakedModel model = model(state);
        Object data = ClientPlatform.INSTANCE.modelData(model, state, level, pos);
        random.setSeed(SEED);
        List<RenderType> layers = ClientPlatform.INSTANCE.blockRenderTypes(model, state, random, data);
        if (layers.isEmpty()) {
            return null;
        }
        List<Quad> quads = new ArrayList<>();
        for (RenderType layer : layers) {
            if (layer == RenderType.translucent()) {
                continue;
            }
            add(quads, model, state, null, random, data, layer);
            for (Direction side : DIRECTIONS) {
                add(quads, model, state, side, random, data, layer);
            }
        }
        return quads;
    }

    /** Whether a block state's model has see-through parts (stained glass, ice, slime). */
    public static boolean translucent(BlockState state, RandomSource random) {
        random.setSeed(SEED);
        return ClientPlatform.INSTANCE.blockRenderTypes(model(state), state, random, null).contains(RenderType.translucent());
    }

    /** Whether a block state's model is drawn cut out, with holes and without shades between (grass, rails); so is one with no layer at all. */
    public static boolean cutOut(BlockState state, RandomSource random) {
        random.setSeed(SEED);
        List<RenderType> layers = ClientPlatform.INSTANCE.blockRenderTypes(model(state), state, random, null);
        return layers.isEmpty() || layers.contains(RenderType.cutout()) || layers.contains(RenderType.cutoutMipped());
    }

    /** The sprite of a block state's break particles. */
    public static TextureAtlasSprite particle(BlockState state) {
        return ClientPlatform.INSTANCE.particleIcon(model(state));
    }

    /** A pixel of a sprite's first frame, ABGR (red in the low byte). */
    public static int pixel(TextureAtlasSprite sprite, int x, int y) {
        return ClientPlatform.INSTANCE.pixel(sprite, x, y);
    }

    private static BakedModel model(BlockState state) {
        return Minecraft.getInstance().getBlockRenderer().getBlockModel(state);
    }

    /** The model's quads a side culls (null: none does) in one layer (null: all of them). */
    private static void add(List<Quad> quads, BakedModel model, BlockState state, @Nullable Direction side, RandomSource random, @Nullable Object data,
                            @Nullable RenderType layer) {
        random.setSeed(SEED);
        for (BakedQuad quad : ClientPlatform.INSTANCE.blockQuads(model, state, side, random, data, layer)) {
            int[] vertices = quad.getVertices();
            int stride = vertices.length / 4;
            float[] corners = new float[12];
            float[] uvs = new float[8];
            for (int v = 0; v < 4; v++) {
                for (int a = 0; a < 3; a++) {
                    corners[v * 3 + a] = Float.intBitsToFloat(vertices[v * stride + a]);
                }
                uvs[v * 2] = Float.intBitsToFloat(vertices[v * stride + 4]);
                uvs[v * 2 + 1] = Float.intBitsToFloat(vertices[v * stride + 5]);
            }
            quads.add(new Quad(side != null ? side : quad.getDirection(), corners, uvs, quad.getSprite(), quad.getTintIndex(), light(vertices, stride)));
        }
    }

    /** The light a quad's vertices hold, its corners' mean: a model file's or a model loader's, 0 for most. */
    static int light(int[] vertices, int stride) {
        int block = 0;
        int sky = 0;
        for (int v = 0; v < 4; v++) {
            int packed = vertices[v * stride + 6];
            block += LightTexture.block(packed) & 15;
            sky += LightTexture.sky(packed) & 15;
        }
        return (block + 2) / 4 | (sky + 2) / 4 << 4;
    }
}
