package com.rinkynooble.shaderscompanion.client.far;

import com.rinkynooble.shaderscompanion.client.game.BlockModels;
import com.rinkynooble.shaderscompanion.client.game.BlockModels.Quad;
import com.rinkynooble.shaderscompanion.client.liquid.Fluids;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;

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
 * uses the colours; any other tint is multiplied in ({@link BlockTints}).
 * <p>
 * A model may say how brightly its quads are drawn at least ({@link Quad#light}); a face's own light is the mean of that over
 * the quads its colour comes from, each by what it covers.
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
    /** The faces' own block light and sky light in the last {@link #of}, 4 bits a face. */
    private static int blockLight;
    private static int skyLight;

    private record Region(TextureAtlasSprite sprite, int x0, int y0, int x1, int y1) {
    }

    /** What a face's quads of one kind, tinted or not, come to: colour times alpha, alpha and own light times alpha, by area, and the area. */
    static final class Sum {
        double r;
        double g;
        double b;
        double alpha;
        double block;
        double sky;
        double area;
        int tintIndex = -1;

        /** Adds a quad of this area, its mean colour times alpha and its mean alpha ({@link LinearLight#mean}), and its light ({@link Quad#light}). */
        void add(double size, float[] mean, int tintIndex, int light) {
            r += mean[0] * size;
            g += mean[1] * size;
            b += mean[2] * size;
            alpha += mean[3] * size;
            block += (light & 15) * mean[3] * size;
            sky += (light >> 4) * mean[3] * size;
            area += size;
            if (this.tintIndex < 0) {
                this.tintIndex = tintIndex;
            }
        }
    }

    /**
     * What a face shows: the kind of its quads that covers more of it, alone, as much as both cover.
     *
     * @param rgba      its colour, before any tint
     * @param tintIndex the tint it takes, or -1 for none
     * @param block     its own block light, 0 to 15
     * @param sky       its own sky light, 0 to 15
     */
    record Shown(int rgba, int tintIndex, int block, int sky) {
        /** {@code own}: the quads are the face's own; else the whole model's, which cover their share of it. */
        static Shown of(Sum plain, Sum tinted, boolean own) {
            Sum use = tinted.alpha > plain.alpha ? tinted : plain;
            if (use.alpha <= 0) {
                return new Shown(0, -1, 0, 0);
            }
            double covered = plain.alpha + tinted.alpha;
            return new Shown(LinearLight.rgba(use.r, use.g, use.b, use.alpha, own ? covered : covered / (plain.area + tinted.area)), use == tinted ? tinted.tintIndex : -1,
                    (int) Math.round(use.block / use.alpha), (int) Math.round(use.sky / use.alpha));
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
        blockLight = 0;
        skyLight = 0;
        float[] liquid = state.getBlock() instanceof LiquidBlock ? Fluids.liquidColour(state.getFluidState()) : null;
        if (liquid != null) {
            // Its texture is often grey, tinted only when drawn; the table has it in linear light
            Arrays.fill(colours, base, base + 6, LinearLight.rgba(liquid[0] * 255.0, liquid[1] * 255.0, liquid[2] * 255.0, 1.0, liquid[3]));
            return 0;
        }
        List<Quad> all = BlockModels.quads(state, random);
        List<List<Quad>> byFace = new ArrayList<>(6);
        for (Direction face : DIRECTIONS) {
            byFace.add(all.stream().filter(quad -> quad.face() == face).toList());
        }
        BlockTints tints = BlockTints.now();
        int kinds = 0;
        if (all.isEmpty() || state.getBlock() instanceof LiquidBlock) {
            TextureAtlasSprite sprite = BlockModels.particle(state);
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
            for (Quad quad : own ? byFace.get(f) : all) {
                double size = area(quad);
                if (size > 0) {
                    (quad.tintIndex() != -1 ? tinted : plain).add(size, region(quad), quad.tintIndex(), quad.light());
                }
            }
            Shown shown = Shown.of(plain, tinted, own);
            colours[base + f] = shown.rgba;
            blockLight |= shown.block << 4 * f;
            skyLight |= shown.sky << 4 * f;
            if (shown.tintIndex != -1) {
                int kind = tints.kind(state, shown.tintIndex);
                colours[base + f] = tinted(tints, state, shown.tintIndex, kind, shown.rgba);
                kinds |= Math.max(kind, BlockTints.NONE) << 2 * f;
            }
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

    /** The own block light of each face of the last state {@link #of} was asked for, 4 bits a face (Direction ordinal, down lowest). */
    static int blockLight() {
        return blockLight;
    }

    /** Its faces' own sky light, likewise. */
    static int skyLight() {
        return skyLight;
    }

    /** Whether any face of a state can take a biome's colour (any thread). */
    static boolean biomeTinted(BlockState state) {
        List<Quad> all = BlockModels.quads(state, RandomSource.create());
        BlockTints tints = BlockTints.now();
        if (all.isEmpty() || state.getBlock() instanceof LiquidBlock) {
            return tints.kind(state, 0) > BlockTints.NONE;
        }
        int asked = -1;
        for (Quad quad : all) {
            if (quad.tintIndex() != -1 && quad.tintIndex() != asked) {
                asked = quad.tintIndex();
                if (tints.kind(state, asked) > BlockTints.NONE) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * A block's colour for the lattice (API.md, "Lattice", "Block colours") from its faces ({@link #of}) and the place's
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

    /** A quad's area in blocks squared (a parallelogram from its first corner). */
    private static double area(Quad quad) {
        float[] c = quad.corners();
        float ax = c[3] - c[0];
        float ay = c[4] - c[1];
        float az = c[5] - c[2];
        float bx = c[9] - c[0];
        float by = c[10] - c[1];
        float bz = c[11] - c[2];
        double cx = ay * bz - az * by;
        double cy = az * bx - ax * bz;
        double cz = ax * by - ay * bx;
        return Math.sqrt(cx * cx + cy * cy + cz * cz);
    }

    /** The mean of the sprite pixels a quad's UVs cover. */
    private static float[] region(Quad quad) {
        TextureAtlasSprite sprite = quad.sprite();
        float uMin = Float.MAX_VALUE;
        float uMax = -Float.MAX_VALUE;
        float vMin = Float.MAX_VALUE;
        float vMax = -Float.MAX_VALUE;
        for (int i = 0; i < 4; i++) {
            float u = quad.uvs()[i * 2];
            float w = quad.uvs()[i * 2 + 1];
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
        return regions.computeIfAbsent(new Region(sprite, x0, y0, x1, y1), key -> LinearLight.mean((x, y) -> BlockModels.pixel(sprite, x, y), x0, y0, x1, y1));
    }
}
