package com.rinkynooble.shaderscompanion.client.far;

import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The lie of the land out of the far store, for the fog's ground map ({@code FogGround}): the ground's height, how much of
 * it is water and the biome per 16-block cell of a 256-block square, read from the store's level 3 (8-block voxels) on its
 * worker. Trees are looked through. Heights are good to a few blocks; the cells near the camera come from the chunks.
 */
public final class FarGround {
    /** Cells per side of a tile. */
    public static final int CELLS = 16;
    private static final int LEVEL = 3;
    private static final int VOXEL = 1 << LEVEL;

    /** One tile: per cell (x + 16 z) the ground's height (NaN unknown), the water's share and the biome's name ("" unknown). */
    public record Tile(float[] ground, float[] water, String[] biome) {
    }

    private FarGround() {
    }

    /** Whether the far store runs (asking is pointless otherwise). */
    public static boolean available() {
        return FarStore.active && FarStore.worker != null;
    }

    /** The tile at (tileX, tileZ) * 256 blocks, from the worker; null in the future when the store holds nothing there. */
    public static CompletableFuture<Tile> ask(int tileX, int tileZ) {
        FarWorker worker = FarStore.worker;
        if (!FarStore.active || worker == null) {
            return CompletableFuture.completedFuture(null);
        }
        return worker.ask(store -> store == null ? null : read(store, tileX, tileZ));
    }

    /** What lies on top in each voxel column of the tile's nodes: its height (NaN: nothing known), whether it is water, its biome. */
    private static final class Columns {
        final float[] height = new float[Node.SIZE * Node.SIZE];
        final boolean[] wet = new boolean[height.length];
        final int[] biome = new int[height.length];
        int found;

        Columns() {
            Arrays.fill(height, Float.NaN);
        }
    }

    private static Tile read(FarNodes store, int nodeX, int nodeZ) {
        int nodeBlocks = Node.SIZE << LEVEL;
        int bottom = Math.floorDiv(store.minY, nodeBlocks);
        Columns columns = new Columns();
        for (int ny = Math.floorDiv(store.maxY - 1, nodeBlocks); ny >= bottom && columns.found < columns.height.length; ny--) {
            Node node = store.read(LEVEL, nodeX, ny, nodeZ);
            if (node != null && node.known != 0) {
                scan(store, node, columns);
            }
        }
        return columns.found == 0 ? null : cells(store, columns);
    }

    /** Takes a node's ground and water into the columns nothing above it was found in. */
    private static void scan(FarNodes store, Node node, Columns columns) {
        for (int column = 0; column < columns.height.length; column++) {
            int x = column % Node.SIZE;
            int z = column / Node.SIZE;
            for (int y = Node.SIZE - 1; y >= 0 && Float.isNaN(columns.height[column]); y--) {
                int id = node.state(Node.index(x, y, z));
                if (id == StateIds.UNKNOWN || id == StateIds.AIR) {
                    continue;
                }
                byte flags = store.flags(id);
                boolean water = (flags & FarNodes.WATER) != 0;
                if (!water && ((flags & (FarNodes.OPEN | FarNodes.THIN)) != 0 || tree(store.states.state(id)))) {
                    continue;
                }
                // A voxel is as high as whatever fills it: water's surface lies near its top, ground a bit below
                columns.height[column] = (node.y * Node.SIZE + y + (water ? 0.9F : 0.6F)) * VOXEL;
                columns.wet[column] = water;
                columns.biome[column] = node.biome(Node.biomeIndex(x >> 2, y >> 2, z >> 2));
                columns.found++;
            }
        }
    }

    /** The tile's cells, each from 2 x 2 voxel columns. */
    private static Tile cells(FarNodes store, Columns columns) {
        Tile tile = new Tile(new float[CELLS * CELLS], new float[CELLS * CELLS], new String[CELLS * CELLS]);
        for (int cell = 0; cell < CELLS * CELLS; cell++) {
            int x = cell % CELLS;
            int z = cell / CELLS;
            float sum = 0.0F;
            int known = 0;
            int water = 0;
            int biome = BiomeIds.UNKNOWN;
            for (int i = 0; i < 4; i++) {
                int column = 2 * x + (i & 1) + Node.SIZE * (2 * z + (i >> 1));
                if (!Float.isNaN(columns.height[column])) {
                    sum += columns.height[column];
                    known++;
                    water += columns.wet[column] ? 1 : 0;
                    biome = columns.biome[column] != BiomeIds.UNKNOWN ? columns.biome[column] : biome;
                }
            }
            tile.ground[cell] = known == 0 ? Float.NaN : sum / known;
            tile.water[cell] = known == 0 ? 0.0F : (float) water / known;
            tile.biome[cell] = store.biomes.name(biome);
        }
        return tile;
    }

    private static boolean tree(BlockState state) {
        return state != null && (state.is(BlockTags.LEAVES) || state.is(BlockTags.LOGS));
    }
}
