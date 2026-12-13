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

    private static Tile read(FarNodes store, int nodeX, int nodeZ) {
        int nodeBlocks = Node.SIZE << LEVEL;
        int bottom = Math.floorDiv(store.minY, nodeBlocks);
        int top = Math.floorDiv(store.maxY - 1, nodeBlocks);
        float[] height = new float[Node.SIZE * Node.SIZE];
        boolean[] wet = new boolean[height.length];
        int[] biomeAt = new int[height.length];
        Arrays.fill(height, Float.NaN);
        int found = 0;
        for (int ny = top; ny >= bottom && found < height.length; ny--) {
            Node node = store.read(LEVEL, nodeX, ny, nodeZ);
            if (node == null || node.known == 0) {
                continue;
            }
            for (int z = 0; z < Node.SIZE; z++) {
                for (int x = 0; x < Node.SIZE; x++) {
                    int column = x + Node.SIZE * z;
                    if (!Float.isNaN(height[column])) {
                        continue;
                    }
                    for (int y = Node.SIZE - 1; y >= 0; y--) {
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
                        height[column] = (ny * Node.SIZE + y + (water ? 0.9F : 0.6F)) * VOXEL;
                        wet[column] = water;
                        biomeAt[column] = node.biome(Node.biomeIndex(x >> 2, y >> 2, z >> 2));
                        found++;
                        break;
                    }
                }
            }
        }
        if (found == 0) {
            return null;
        }
        Tile tile = new Tile(new float[CELLS * CELLS], new float[CELLS * CELLS], new String[CELLS * CELLS]);
        for (int z = 0; z < CELLS; z++) {
            for (int x = 0; x < CELLS; x++) {
                float sum = 0.0F;
                int known = 0;
                int water = 0;
                int biome = BiomeIds.UNKNOWN;
                for (int i = 0; i < 4; i++) {
                    int column = 2 * x + (i & 1) + Node.SIZE * (2 * z + (i >> 1));
                    if (!Float.isNaN(height[column])) {
                        sum += height[column];
                        known++;
                        water += wet[column] ? 1 : 0;
                        biome = biomeAt[column] != BiomeIds.UNKNOWN ? biomeAt[column] : biome;
                    }
                }
                int cell = x + CELLS * z;
                tile.ground[cell] = known == 0 ? Float.NaN : sum / known;
                tile.water[cell] = known == 0 ? 0.0F : (float) water / known;
                tile.biome[cell] = store.biomes.name(biome);
            }
        }
        return tile;
    }

    private static boolean tree(BlockState state) {
        return state != null && (state.is(BlockTags.LEAVES) || state.is(BlockTags.LOGS));
    }
}
