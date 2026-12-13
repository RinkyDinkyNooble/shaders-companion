package com.rinkynooble.shaderscompanion.client.far;

import com.rinkynooble.shaderscompanion.client.Fluids;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.client.model.data.ModelData;

/**
 * One colour per face of a block state, for what is too far or too coarse for its textures: the far terrain
 * ({@link StateColors}) and the lattice.
 * <p>
 * A face's colour is the average, in linear light ({@link LinearLight}), of the state's baked model quads on it: its
 * culled quads for that side and its unculled ones facing that way, each by its sprite's pixels in its UV rectangle (the
 * first frame), their alpha and the quad's area. The colour's alpha is how much of the face they cover (leaves about
 * 0.8, a fence post less). A face without quads takes the whole model's average; a block without any (drawn by a block
 * entity renderer, or a vanilla liquid) its particle sprite, for water and lava the still texture. A modded liquid takes
 * its colour and opacity from the fluid table on every face.
 * <p>
 * A face with tinted and untinted quads takes the kind that covers more of it, alone: a grass block's side is dirt with
 * a little tinted grass over it, the top of a hedge is leaves around a bit of log. A biome's tint is left to whoever
 * uses the colours ({@link #biomeKinds}); any other tint is multiplied in ({@link BlockTints}).
 * <p>
 * The colours are worked out on the render thread and throw what a model or a tint provider throws.
 */
public final class FaceColours {
    private static final Direction[] DIRECTIONS = Direction.values();
    private static final RandomSource random = RandomSource.create();
    /** Means of sprite rectangles ({@link LinearLight#mean}), good until the resources are loaded again. */
    private static final Map<Region, float[]> regions = new HashMap<>();
    private static volatile boolean regionsStale;
    /** The last {@link #of} multiplied a tint in. */
    private static boolean bakedTint;

    private record Region(TextureAtlasSprite sprite, int x0, int y0, int x1, int y1) {
    }

    /** What a face's quads of one kind, tinted or not, come to: colour times alpha and alpha, by area, and the area. */
    private static final class Sum {
        double r;
        double g;
        double b;
        double alpha;
        double area;
        int tintIndex = -1;

        void add(BakedQuad quad) {
            double size = area(quad);
            if (size <= 0) {
                return;
            }
            float[] mean = region(quad);
            r += mean[0] * size;
            g += mean[1] * size;
            b += mean[2] * size;
            alpha += mean[3] * size;
            area += size;
            if (tintIndex < 0) {
                tintIndex = quad.getTintIndex();
            }
        }
    }

    private FaceColours() {
    }

    /** The textures and models were loaded again (any thread). */
    static void resourcesChanged() {
        regionsStale = true;
    }

    /**
     * A state's faces (Direction ordinal) into {@code colours} from {@code base}, RGBA8 with red in the low byte; returns
     * whose biome colour each still has to be multiplied by, 2 bits a face ({@link BlockTints#GRASS} and so on).
     */
    public static int of(BlockState state, int[] colours, int base) {
        if (regionsStale) {
            regionsStale = false;
            regions.clear();
        }
        bakedTint = false;
        float[] liquid = state.getBlock() instanceof LiquidBlock ? Fluids.liquidColour(state.getFluidState().getFluidType()) : null;
        if (liquid != null) {
            // Its texture is often grey, tinted only when drawn; the table has it in linear light
            Arrays.fill(colours, base, base + 6, LinearLight.rgba(liquid[0] * 255.0, liquid[1] * 255.0, liquid[2] * 255.0, 1.0, liquid[3]));
            return 0;
        }
        BakedModel model = Minecraft.getInstance().getBlockRenderer().getBlockModel(state);
        List<BakedQuad> all = new ArrayList<>();
        List<List<BakedQuad>> byFace = quads(model, state, random, all);
        BlockTints tints = BlockTints.now();
        int kinds = 0;
        if (all.isEmpty() || state.getBlock() instanceof LiquidBlock) {
            TextureAtlasSprite sprite = model.getParticleIcon(ModelData.EMPTY);
            float[] mean = region(sprite, 0, 0, sprite.contents().width(), sprite.contents().height());
            int kind = tints.kind(state, 0);
            int rgba = tinted(tints, state, 0, kind, LinearLight.rgba(mean[0], mean[1], mean[2], mean[3], mean[3]));
            for (int f = 0; f < 6; f++) {
                colours[base + f] = rgba;
                kinds |= Math.max(kind, BlockTints.NONE) << 2 * f;
            }
            return kinds;
        }
        for (int f = 0; f < 6; f++) {
            boolean own = !byFace.get(f).isEmpty();
            Sum plain = new Sum();
            Sum tinted = new Sum();
            for (BakedQuad quad : own ? byFace.get(f) : all) {
                (quad.isTinted() ? tinted : plain).add(quad);
            }
            Sum use = tinted.alpha > plain.alpha ? tinted : plain;
            int rgba = 0;
            if (use.alpha > 0) {
                double covered = plain.alpha + tinted.alpha;
                rgba = LinearLight.rgba(use.r, use.g, use.b, use.alpha, own ? covered : covered / (plain.area + tinted.area));
                if (use == tinted) {
                    int kind = tints.kind(state, tinted.tintIndex);
                    rgba = tinted(tints, state, tinted.tintIndex, kind, rgba);
                    kinds |= Math.max(kind, BlockTints.NONE) << 2 * f;
                }
            }
            colours[base + f] = rgba;
        }
        return kinds;
    }

    /** A colour with the tint that isn't a biome's multiplied in. */
    private static int tinted(BlockTints tints, BlockState state, int tintIndex, int kind, int rgba) {
        if (kind != BlockTints.BAKED) {
            return rgba;
        }
        bakedTint = true;
        return LinearLight.multiply(rgba, tints.baked(state, tintIndex));
    }

    /** Whether the last state {@link #of} was asked for had a tint multiplied in, which may change with the seasons. */
    static boolean bakedTint() {
        return bakedTint;
    }

    /** Whether any face of a state can take a biome's colour (any thread). */
    static boolean biomeTinted(BlockState state) {
        List<BakedQuad> all = new ArrayList<>();
        quads(Minecraft.getInstance().getBlockRenderer().getBlockModel(state), state, RandomSource.create(), all);
        BlockTints tints = BlockTints.now();
        if (all.isEmpty() || state.getBlock() instanceof LiquidBlock) {
            return tints.kind(state, 0) > BlockTints.NONE;
        }
        int asked = -1;
        for (BakedQuad quad : all) {
            if (quad.isTinted() && quad.getTintIndex() != asked) {
                asked = quad.getTintIndex();
                if (tints.kind(state, asked) > BlockTints.NONE) {
                    return true;
                }
            }
        }
        return false;
    }

    /** A model's quads by the direction they face, and all of them into {@code all}. */
    private static List<List<BakedQuad>> quads(BakedModel model, BlockState state, RandomSource random, List<BakedQuad> all) {
        List<List<BakedQuad>> byFace = new ArrayList<>(6);
        for (Direction d : DIRECTIONS) {
            random.setSeed(42L);
            byFace.add(new ArrayList<>(model.getQuads(state, d, random, ModelData.EMPTY, null)));
            all.addAll(byFace.get(d.ordinal()));
        }
        random.setSeed(42L);
        for (BakedQuad quad : model.getQuads(state, null, random, ModelData.EMPTY, null)) {
            byFace.get(quad.getDirection().ordinal()).add(quad);
            all.add(quad);
        }
        return byFace;
    }

    /**
     * A block's colour for the lattice (API.md, "Lattice", "Block colors") from its faces ({@link #of}) and the place's
     * grass, foliage and water colours (0xRRGGBB): the top face's in bits 0 to 14, the other faces' average, by how much
     * each covers and in linear light, in bits 15 to 29 (RGB555, red lowest, encoded as the textures are), how much of a
     * face it covers in thirds in bits 30 and 31.
     */
    public static int blockColour(int[] faces, int kinds, int[] tints) {
        int top = 0;
        double r = 0;
        double g = 0;
        double b = 0;
        double weight = 0;
        double covered = 0;
        for (int f = 0; f < 6; f++) {
            int rgba = faces[f];
            int kind = kinds >> 2 * f & 3;
            if (kind != BlockTints.NONE) {
                rgba = LinearLight.multiply(rgba, tints[kind - 1]);
            }
            double alpha = (rgba >>> 24) / 255.0;
            covered += alpha / 6.0;
            if (f == Direction.UP.ordinal()) {
                top = rgba;
            } else {
                r += LinearLight.linear(rgba) * alpha;
                g += LinearLight.linear(rgba >> 8) * alpha;
                b += LinearLight.linear(rgba >> 16) * alpha;
                weight += alpha;
            }
        }
        int others = weight > 0 ? LinearLight.rgba(r / weight, g / weight, b / weight, 1.0, 1.0) : top;
        return packed(top >>> 24 == 0 ? others : top) | packed(others) << 15 | (int) Math.round(3.0 * Math.min(1.0, covered)) << 30;
    }

    /** RGBA8 (red in the low byte) as RGB555, red lowest. */
    private static int packed(int rgba) {
        return ((rgba & 0xFF) * 31 + 127) / 255 | ((rgba >> 8 & 0xFF) * 31 + 127) / 255 << 5 | ((rgba >> 16 & 0xFF) * 31 + 127) / 255 << 10;
    }

    /** A quad's area in blocks squared (its first three corners as a parallelogram). */
    private static double area(BakedQuad quad) {
        int[] v = quad.getVertices();
        int stride = v.length / 4;
        float x0 = Float.intBitsToFloat(v[0]);
        float y0 = Float.intBitsToFloat(v[1]);
        float z0 = Float.intBitsToFloat(v[2]);
        float ax = Float.intBitsToFloat(v[stride]) - x0;
        float ay = Float.intBitsToFloat(v[stride + 1]) - y0;
        float az = Float.intBitsToFloat(v[stride + 2]) - z0;
        float bx = Float.intBitsToFloat(v[3 * stride]) - x0;
        float by = Float.intBitsToFloat(v[3 * stride + 1]) - y0;
        float bz = Float.intBitsToFloat(v[3 * stride + 2]) - z0;
        double cx = ay * bz - az * by;
        double cy = az * bx - ax * bz;
        double cz = ax * by - ay * bx;
        return Math.sqrt(cx * cx + cy * cy + cz * cz);
    }

    /** The mean of the sprite pixels a quad's UVs cover. */
    private static float[] region(BakedQuad quad) {
        TextureAtlasSprite sprite = quad.getSprite();
        int[] v = quad.getVertices();
        int stride = v.length / 4;
        float uMin = Float.MAX_VALUE;
        float uMax = -Float.MAX_VALUE;
        float vMin = Float.MAX_VALUE;
        float vMax = -Float.MAX_VALUE;
        for (int i = 0; i < 4; i++) {
            float u = Float.intBitsToFloat(v[i * stride + 4]);
            float w = Float.intBitsToFloat(v[i * stride + 5]);
            uMin = Math.min(uMin, u);
            uMax = Math.max(uMax, u);
            vMin = Math.min(vMin, w);
            vMax = Math.max(vMax, w);
        }
        int width = sprite.contents().width();
        int height = sprite.contents().height();
        float du = sprite.getU1() - sprite.getU0();
        float dv = sprite.getV1() - sprite.getV0();
        int x0 = 0;
        int x1 = width;
        int y0 = 0;
        int y1 = height;
        if (du != 0 && dv != 0) {
            x0 = clamp((int) Math.floor((uMin - sprite.getU0()) / du * width + 1e-3), 0, width - 1);
            x1 = clamp((int) Math.ceil((uMax - sprite.getU0()) / du * width - 1e-3), x0 + 1, width);
            y0 = clamp((int) Math.floor((vMin - sprite.getV0()) / dv * height + 1e-3), 0, height - 1);
            y1 = clamp((int) Math.ceil((vMax - sprite.getV0()) / dv * height - 1e-3), y0 + 1, height);
        }
        return region(sprite, x0, y0, x1, y1);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static float[] region(TextureAtlasSprite sprite, int x0, int y0, int x1, int y1) {
        return regions.computeIfAbsent(new Region(sprite, x0, y0, x1, y1), key -> LinearLight.mean((x, y) -> sprite.getPixelRGBA(0, x, y), x0, y0, x1, y1));
    }
}
