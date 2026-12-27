package com.rinkynooble.shaderscompanion.client.material;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.client.game.BlockModels;
import com.rinkynooble.shaderscompanion.compat.LevelCalls;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.Direction;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.stb.STBImage;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

/**
 * Where the blocks of the mirror class ({@link Materials#MIRROR}) are mirrors: the faces of their models that lie along the
 * block's axes, and the part of each that is mirror. A pixel is mirror by the texture's LabPBR map ({@code <texture>_s.png}), a
 * metal of at least {@link #SMOOTH}, or for want of a map, as a shader pack gives it the class's own values then. The same rule
 * tells a shader pack which pixels of the block may show a mirror view, so frames and shelves take no part on either side.
 * Main thread, but for {@link #modelsChanged}.
 */
public final class MirrorSurfaces {
    /** The least LabPBR smoothness (0.92) and the least F0 (the first metal) of a mirror's pixel, as bytes. */
    static final int SMOOTH = 235;
    static final int METAL = 230;
    /** Narrower than this (blocks) either way, a mirroring face is an edge, a shelf or a fitting. */
    private static final double LEAST_WIDTH = 0.25;
    /** How far a face's corners may lie off its plane, in blocks. */
    private static final float FLAT = 1.0E-4F;

    private static final RandomSource RANDOM = RandomSource.create(42L);
    /** Each texture's map by the texture's name; null for one without. */
    private static final Map<String, Pixels> maps = new HashMap<>();
    /** The textures were loaded again: their maps are read anew. */
    private static volatile boolean mapsStale;

    /**
     * A mirror on a block: the side it faces, its plane's coordinate on that side's axis, and its extent along the two other
     * axes (in the order x, y, z), all in blocks from the block's corner.
     */
    public record Surface(Direction face, double at, double minA, double minB, double maxA, double maxB) {
        /** Whether a ray from a point before the mirror meets it (the point from the block's corner). */
        public boolean meets(double fromX, double fromY, double fromZ, double dirX, double dirY, double dirZ) {
            int axis = this.face.getAxis().ordinal();
            double from = axis == 0 ? fromX : axis == 1 ? fromY : fromZ;
            double dir = axis == 0 ? dirX : axis == 1 ? dirY : dirZ;
            int side = this.face.getAxisDirection().getStep();
            if (dir * side >= 0.0 || (from - this.at) * side <= 0.0) {
                return false;
            }
            double t = (this.at - from) / dir;
            double a = axis == 0 ? fromY + dirY * t : fromX + dirX * t;
            double b = axis == 2 ? fromY + dirY * t : fromZ + dirZ * t;
            return a >= this.minA && a <= this.maxA && b >= this.minB && b <= this.maxB;
        }
    }

    /** A LabPBR map's pixels, RGBA8 row by row. */
    record Pixels(int width, int height, byte[] rgba) {
        /** Whether a pixel is mirror; one that says nothing (all 0) takes the class's values, unless {@code marked}. */
        boolean mirror(int x, int y, boolean marked) {
            int i = (y * this.width + x) * 4;
            int smoothness = this.rgba[i] & 0xFF;
            int metal = this.rgba[i + 1] & 0xFF;
            boolean empty = smoothness == 0 && metal == 0 && this.rgba[i + 2] == 0 && this.rgba[i + 3] == 0;
            return empty ? !marked : smoothness >= SMOOTH && metal >= METAL;
        }
    }

    private MirrorSurfaces() {
    }

    /** Minecraft's textures and models were loaded again (any thread). */
    public static void modelsChanged() {
        mapsStale = true;
    }

    /** The mirrors of a block of the mirror class in this state; none where its model can't be read. */
    public static List<Surface> of(BlockState state) {
        try {
            return surfaces(state, false);
        } catch (RuntimeException | LinkageError e) {
            return List.of();
        }
    }

    /** Whether every texture of a block has a LabPBR map, and those mark a mirror on it in any of its states. */
    static boolean marked(Block block) {
        try {
            boolean found = false;
            for (BlockState state : block.getStateDefinition().getPossibleStates()) {
                for (BlockModels.Quad quad : BlockModels.quads(state, RANDOM)) {
                    if (map(quad.sprite()) == null) {
                        return false;
                    }
                }
                found |= !surfaces(state, true).isEmpty();
            }
            return found;
        } catch (RuntimeException | LinkageError e) {
            return false;
        }
    }

    private static List<Surface> surfaces(BlockState state, boolean marked) {
        List<Surface> surfaces = new ArrayList<>(1);
        for (BlockModels.Quad quad : BlockModels.quads(state, RANDOM)) {
            TextureAtlasSprite sprite = quad.sprite();
            float u0 = sprite.getU0();
            float v0 = sprite.getV0();
            float du = sprite.getU1() - u0;
            float dv = sprite.getV1() - v0;
            if (du == 0.0F || dv == 0.0F) {
                continue;
            }
            float[] uvs = quad.uvs().clone();
            for (int v = 0; v < 4; v++) {
                uvs[v * 2] = (uvs[v * 2] - u0) / du;
                uvs[v * 2 + 1] = (uvs[v * 2 + 1] - v0) / dv;
            }
            Surface surface = surface(quad.corners(), uvs, map(sprite), (float) sprite.contents().height() / sprite.contents().width(), marked);
            if (surface != null) {
                surfaces.add(surface);
            }
        }
        return surfaces;
    }

    /**
     * The mirror on one quad, or null: it doesn't lie along the block's axes, or none of it is mirror, or too little.
     *
     * @param corners the quad's corners in the block, x y z each, counter-clockwise from the side it faces
     * @param uvs     the texture coordinates there, 0 to 1 across the texture (one frame of it)
     * @param map     the texture's map, or null: all of the quad is mirror
     * @param shape   the texture's height over its width: the map may hold several frames, one under the other
     * @param marked  whether only pixels count that the map says are mirror
     */
    static @Nullable Surface surface(float[] corners, float[] uvs, @Nullable Pixels map, float shape, boolean marked) {
        int axis = flatAxis(corners);
        if (axis < 0 || map == null && marked) {
            return null;
        }
        // Along the quad's edges from its first corner: s to the second, t to the last
        double su = uvs[2] - uvs[0];
        double sv = uvs[3] - uvs[1];
        double tu = uvs[6] - uvs[0];
        double tv = uvs[7] - uvs[1];
        double[] seen = {0.0, 0.0, 1.0, 1.0};
        if (map != null) {
            double det = su * tv - sv * tu;
            if (Math.abs(det) < 1.0E-9) {
                return null;
            }
            seen = new double[]{Double.MAX_VALUE, Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE};
            int rows = Math.max(1, Math.min(map.height, Math.round(map.width * shape)));
            int x0 = pixel(Math.min(uvs[0], uvs[4]) * map.width, false, map.width);
            int x1 = pixel(Math.max(uvs[0], uvs[4]) * map.width, true, map.width);
            int y0 = pixel(Math.min(uvs[1], uvs[5]) * rows, false, rows);
            int y1 = pixel(Math.max(uvs[1], uvs[5]) * rows, true, rows);
            for (int y = y0; y < y1; y++) {
                for (int x = x0; x < x1; x++) {
                    if (!map.mirror(x, y, marked)) {
                        continue;
                    }
                    for (int corner = 0; corner < 2; corner++) {
                        double u = (double) (x + corner) / map.width - uvs[0];
                        double v = (double) (y + corner) / rows - uvs[1];
                        double s = Math.max(0.0, Math.min(1.0, (u * tv - v * tu) / det));
                        double t = Math.max(0.0, Math.min(1.0, (v * su - u * sv) / det));
                        seen[0] = Math.min(seen[0], s);
                        seen[1] = Math.min(seen[1], t);
                        seen[2] = Math.max(seen[2], s);
                        seen[3] = Math.max(seen[3], t);
                    }
                }
            }
            if (seen[0] > seen[2]) {
                return null;
            }
        }
        int a = axis == 0 ? 1 : 0;
        int b = axis == 2 ? 1 : 2;
        double a0 = along(corners, a, seen[0], seen[1]);
        double a1 = along(corners, a, seen[2], seen[3]);
        double b0 = along(corners, b, seen[0], seen[1]);
        double b1 = along(corners, b, seen[2], seen[3]);
        if (Math.abs(a1 - a0) < LEAST_WIDTH || Math.abs(b1 - b0) < LEAST_WIDTH) {
            return null;
        }
        return new Surface(Direction.get(facing(corners, a, b, axis), Direction.Axis.VALUES[axis]), corners[axis],
                Math.min(a0, a1), Math.min(b0, b1), Math.max(a0, a1), Math.max(b0, b1));
    }

    /** A texture coordinate in pixels as the first pixel it takes in, or the one after the last ({@code end}). */
    private static int pixel(double at, boolean end, int size) {
        return Math.max(0, Math.min(size, end ? (int) Math.ceil(at - 0.05) : (int) Math.floor(at + 0.05)));
    }

    /** The coordinate of the quad's point s of the way to its second corner and t to its last. */
    private static double along(float[] corners, int axis, double s, double t) {
        return corners[axis] + (corners[3 + axis] - corners[axis]) * s + (corners[9 + axis] - corners[axis]) * t;
    }

    /** The axis all four corners have the same coordinate on, or -1. */
    private static int flatAxis(float[] corners) {
        for (int axis = 0; axis < 3; axis++) {
            boolean flat = true;
            for (int v = 1; v < 4; v++) {
                flat &= Math.abs(corners[v * 3 + axis] - corners[axis]) < FLAT;
            }
            if (flat) {
                return axis;
            }
        }
        return -1;
    }

    /** The side a flat quad's front faces, by the turn of its corners. */
    private static Direction.AxisDirection facing(float[] c, int a, int b, int axis) {
        double cross = (double) (c[3 + a] - c[a]) * (c[9 + b] - c[b]) - (double) (c[3 + b] - c[b]) * (c[9 + a] - c[a]);
        // (x, z) turns the other way round y than (y, z) does round x and (x, y) round z
        return (axis == 1 ? -cross : cross) > 0.0 ? Direction.AxisDirection.POSITIVE : Direction.AxisDirection.NEGATIVE;
    }

    /** The LabPBR map beside a texture, or null for one without. */
    private static @Nullable Pixels map(TextureAtlasSprite sprite) {
        if (mapsStale) {
            mapsStale = false;
            maps.clear();
        }
        String texture = sprite.contents().name().toString();
        if (!maps.containsKey(texture)) {
            maps.put(texture, read(texture));
        }
        return maps.get(texture);
    }

    private static @Nullable Pixels read(String texture) {
        int colon = texture.indexOf(':');
        String file = texture.substring(0, colon) + ":textures/" + texture.substring(colon + 1) + "_s.png";
        Optional<Resource> resource = Minecraft.getInstance().getResourceManager().getResource(LevelCalls.location(file));
        if (resource.isEmpty()) {
            return null;
        }
        ByteBuffer packed = null;
        ByteBuffer pixels = null;
        try (InputStream in = resource.get().open(); MemoryStack stack = MemoryStack.stackPush()) {
            byte[] bytes = in.readAllBytes();
            packed = MemoryUtil.memAlloc(bytes.length);
            packed.put(bytes).flip();
            IntBuffer width = stack.mallocInt(1);
            IntBuffer height = stack.mallocInt(1);
            pixels = STBImage.stbi_load_from_memory(packed, width, height, stack.mallocInt(1), 4);
            if (pixels == null) {
                throw new IOException(STBImage.stbi_failure_reason());
            }
            byte[] rgba = new byte[pixels.remaining()];
            pixels.get(rgba).rewind();
            return new Pixels(width.get(0), height.get(0), rgba);
        } catch (IOException e) {
            ShadersCompanion.LOGGER.warn("Shaders Companion: can't read {}, so it marks no mirrors: {}", file, e.toString());
            return null;
        } finally {
            if (pixels != null) {
                STBImage.stbi_image_free(pixels);
            }
            MemoryUtil.memFree(packed);
        }
    }
}
