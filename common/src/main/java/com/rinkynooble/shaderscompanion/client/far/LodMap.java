package com.rinkynooble.shaderscompanion.client.far;

import com.rinkynooble.shaderscompanion.client.game.ClientCalls;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.MapColor;

/**
 * The {@code /shaderscompanion lod map} picture of one level of the far store, for checking the coarser levels by eye:
 * one pixel per voxel column, north up, coloured like a vanilla map by the top known voxel that isn't air (see-through
 * blocks such as glass are looked through), shaded by its height against the pixel to the north, water by its depth,
 * unknown columns dark grey. Built and written on the worker
 * thread, from the nodes in memory and, for the rest, from disk (read one node column at a time, not kept).
 */
final class LodMap {
    private static final int UNKNOWN_COLOUR = 0x3A3A3A;
    private static final int EMPTY_COLOUR = 0x000000;
    static final int UNKNOWN_BLOCK_COLOUR = 0xFF00FF;
    /** A state with no map colour (glass, barriers): the map looks through it. */
    static final int SEE_THROUGH = -2;

    private final FarNodes nodes;
    private final int level;
    /** The voxel at the north-west corner, and the picture's size in voxels. */
    private final int minX;
    private final int minZ;
    private final int width;
    private final int height;
    /** The nodes of a column, the lowest in the build height first, and that one's y. */
    private final Node[] column;
    private final int lowestNode;
    // Per pixel: the top voxel's y (in voxels; MIN_VALUE when nothing known was found) and id, the depth of water there in
    // voxels, and whether anything is known
    private final int[] top;
    private final int[] topId;
    private final int[] depth;
    private final boolean[] known;
    /** Map colours by id (the worker assigns no ids while this runs). */
    private final int[] colours;
    private int unknownPixels;
    private int waterPixels;

    /** The map of the blocks from (blockX, blockZ), widthX by widthZ of them (whole voxels). */
    private LodMap(FarNodes nodes, int level, int blockX, int blockZ, int widthX, int widthZ) {
        this.nodes = nodes;
        this.level = level;
        int voxel = 1 << level;
        this.minX = Math.floorDiv(blockX, voxel);
        this.minZ = Math.floorDiv(blockZ, voxel);
        this.width = Math.max(1, Math.floorDiv(blockX + widthX - 1, voxel) - this.minX + 1);
        this.height = Math.max(1, Math.floorDiv(blockZ + widthZ - 1, voxel) - this.minZ + 1);
        int nodeBlocks = Node.SIZE << level;
        this.lowestNode = Math.floorDiv(nodes.minY, nodeBlocks);
        this.column = new Node[Math.floorDiv(nodes.maxY - 1, nodeBlocks) - this.lowestNode + 1];
        this.top = new int[this.width * this.height];
        this.topId = new int[this.width * this.height];
        this.depth = new int[this.width * this.height];
        this.known = new boolean[this.width * this.height];
        Arrays.fill(this.top, Integer.MIN_VALUE);
        this.colours = new int[nodes.states.size()];
        Arrays.fill(this.colours, -1);
    }

    /**
     * Writes the map of a level over the blocks from (minX, minZ), widthX by widthZ blocks (whole voxels), to a PNG;
     * returns a line for the chat.
     */
    static String write(FarNodes nodes, int level, int minX, int minZ, int widthX, int widthZ, Path file) throws IOException {
        LodMap map = new LodMap(nodes, level, minX, minZ, widthX, widthZ);
        int columns = map.read();
        int[] pixels = map.paint();
        Files.createDirectories(file.getParent());
        ClientCalls.savePicture(pixels, map.width, file.toFile());
        return String.format("level %d: %d x %d voxels of %d blocks from %d, %d (%d node columns stored): %d%% unknown, %d%% water",
                level, map.width, map.height, 1 << level, minX, minZ, columns, Math.round(100.0 * map.unknownPixels / pixels.length),
                Math.round(100.0 * map.waterPixels / pixels.length));
    }

    /** Reads every node column under the picture, from the top down; how many have a node stored. */
    private int read() {
        int columns = 0;
        for (int nz = Math.floorDiv(minZ, Node.SIZE); nz <= Math.floorDiv(minZ + height - 1, Node.SIZE); nz++) {
            for (int nx = Math.floorDiv(minX, Node.SIZE); nx <= Math.floorDiv(minX + width - 1, Node.SIZE); nx++) {
                for (int i = 0; i < column.length; i++) {
                    column[i] = nodes.read(level, nx, lowestNode + i, nz);
                }
                boolean any = false;
                for (int i = column.length - 1; i >= 0; i--) {
                    if (column[i] != null && column[i].known != 0) {
                        any = true;
                        lookDown(column[i], nx, lowestNode + i, nz);
                    }
                }
                columns += any ? 1 : 0;
            }
        }
        return columns;
    }

    /** Looks down through a node for the top voxels of the pixels that have none yet. */
    private void lookDown(Node node, int nx, int ny, int nz) {
        for (int lz = 0; lz < Node.SIZE; lz++) {
            int pz = nz * Node.SIZE + lz - minZ;
            for (int lx = 0; lx < Node.SIZE; lx++) {
                int px = nx * Node.SIZE + lx - minX;
                int pixel = px + width * pz;
                if (px < 0 || px >= width || pz < 0 || pz >= height || top[pixel] != Integer.MIN_VALUE) {
                    continue;
                }
                for (int ly = Node.SIZE - 1; ly >= 0 && top[pixel] == Integer.MIN_VALUE; ly--) {
                    int id = node.state(Node.index(lx, ly, lz));
                    known[pixel] |= id != StateIds.UNKNOWN;
                    if (id != StateIds.UNKNOWN && id != StateIds.AIR && colour(nodes, id, colours) != SEE_THROUGH) {
                        top[pixel] = ny * Node.SIZE + ly;
                        topId[pixel] = id;
                        depth[pixel] = isWater(id) ? waterDepth(lx, top[pixel], lz) : 0;
                    }
                }
            }
        }
    }

    private boolean isWater(int id) {
        return (nodes.flags(id) & FarNodes.WATER) != 0;
    }

    /** The picture's pixels, counting the unknown ones and those of water. */
    private int[] paint() {
        int[] pixels = new int[top.length];
        for (int i = 0; i < pixels.length; i++) {
            int rgb;
            if (top[i] == Integer.MIN_VALUE) {
                rgb = known[i] ? EMPTY_COLOUR : UNKNOWN_COLOUR;
                unknownPixels += known[i] ? 0 : 1;
            } else if (isWater(topId[i])) {
                rgb = shadeWater(colour(nodes, topId[i], colours), depth[i] << level);
                waterPixels++;
            } else {
                rgb = shadeGround(colour(nodes, topId[i], colours), top[i], i >= width ? top[i - width] : Integer.MIN_VALUE);
            }
            pixels[i] = pixel(rgb);
        }
        return pixels;
    }

    /** Water voxels from the top one down (at most 64 blocks' worth) in one node column, in voxels. */
    private int waterDepth(int lx, int vy, int lz) {
        int depth = 0;
        int limit = Math.max(2, 64 >> level);
        while (depth < limit) {
            int y = vy - depth;
            int ny = Math.floorDiv(y, Node.SIZE) - lowestNode;
            Node node = ny >= 0 && ny < column.length ? column[ny] : null;
            if (node == null || !isWater(node.state(Node.index(lx, Math.floorMod(y, Node.SIZE), lz)))) {
                break;
            }
            depth++;
        }
        return depth;
    }

    /** A state's map colour (0xRRGGBB, or SEE_THROUGH), worked out once per id. */
    static int colour(FarNodes nodes, int id, int[] colours) {
        if (colours[id] == -1) {
            colours[id] = colourOf(nodes, id);
        }
        return colours[id];
    }

    private static int colourOf(FarNodes nodes, int id) {
        BlockState state = nodes.states.state(id);
        if (state == null) {
            return UNKNOWN_BLOCK_COLOUR;
        }
        MapColor colour = state.getMapColor(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
        return colour == MapColor.NONE ? SEE_THROUGH : colour.col;
    }

    /** Water is darker the deeper it is (in blocks). */
    static int shadeWater(int rgb, int depth) {
        return shade(rgb, depth < 5 ? 255 : depth < 10 ? 220 : depth < 20 ? 180 : 135);
    }

    /** Ground is brighter where it rises from north to south, darker where it falls; {@code north} is Integer.MIN_VALUE without any there. */
    static int shadeGround(int rgb, int top, int north) {
        return shade(rgb, north == Integer.MIN_VALUE || north == top ? 220 : top > north ? 255 : 180);
    }

    /** A colour as the picture takes it: ABGR, opaque. */
    static int pixel(int rgb) {
        return 0xFF000000 | (rgb & 0xFF) << 16 | (rgb & 0xFF00) | (rgb >> 16 & 0xFF);
    }

    private static int shade(int rgb, int brightness) {
        int r = (rgb >> 16 & 0xFF) * brightness / 255;
        int g = (rgb >> 8 & 0xFF) * brightness / 255;
        int b = (rgb & 0xFF) * brightness / 255;
        return r << 16 | g << 8 | b;
    }
}
