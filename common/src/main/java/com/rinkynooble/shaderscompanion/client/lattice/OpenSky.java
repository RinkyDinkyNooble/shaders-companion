package com.rinkynooble.shaderscompanion.client.lattice;

import com.rinkynooble.shaderscompanion.client.world.RingWindow;
import com.rinkynooble.shaderscompanion.compat.LevelCalls;
import java.util.Arrays;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * How far down the open sky reaches in each block column, for the lattice's air flags: to the rain's height (glass stops
 * rain), and further down through leaves, plants and whatever else lets air through from above, so a forest's floor
 * counts as outside. Kept a few seconds per chunk column, since its sections are read one by one. Render thread.
 */
final class OpenSky {
    /** Chunk columns kept, each way. */
    private static final int COLUMNS = 16;
    private static final long KEEP_NANOS = 10_000_000_000L;
    /** How far down from the rain's height the open sky is followed, in blocks. */
    private static final int DESCENT = 48;

    private final BlockLooks looks;
    private final RingWindow columns = new RingWindow(COLUMNS, 1, COLUMNS);
    private final int[][] heights = new int[COLUMNS * COLUMNS][];
    private final long[] readAt = new long[COLUMNS * COLUMNS];
    private final BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();

    OpenSky(BlockLooks looks) {
        this.looks = looks;
    }

    void clear() {
        this.columns.clear();
    }

    /** Blocks of the column changed. */
    void forget(int chunkX, int chunkZ) {
        int slot = this.columns.find(chunkX, 0, chunkZ);
        if (slot >= 0) {
            this.readAt[slot] = System.nanoTime() - KEEP_NANOS;
        }
    }

    /** The lowest height open to the sky of a chunk's 256 columns (x + 16 z). */
    int[] heights(ClientLevel level, LevelChunk chunk, int chunkX, int chunkZ) {
        long now = System.nanoTime();
        int slot = this.columns.find(chunkX, 0, chunkZ);
        if (slot >= 0 && now - this.readAt[slot] < KEEP_NANOS) {
            return this.heights[slot];
        }
        slot = this.columns.take(chunkX, 0, chunkZ);
        if (this.heights[slot] == null) {
            this.heights[slot] = new int[256];
        }
        int[] lowest = this.heights[slot];
        if (level.dimensionType().hasCeiling()) {
            // A closed dimension has no outside
            Arrays.fill(lowest, Integer.MAX_VALUE);
        } else {
            this.read(level, chunk, chunkX, chunkZ, lowest);
        }
        // With a shape there was no time for, it is for this reading only
        this.readAt[slot] = this.looks.unfinished() ? now - KEEP_NANOS : now;
        return lowest;
    }

    private void read(ClientLevel level, LevelChunk chunk, int chunkX, int chunkZ, int[] lowest) {
        Heightmap rain = chunk.getOrCreateHeightmapUnprimed(Heightmap.Types.MOTION_BLOCKING);
        int bottom = LevelCalls.lowestY(level);
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                int top = rain.getFirstAvailable(x, z);
                int y = top;
                while (y > bottom && top - y < DESCENT) {
                    BlockState state = chunk.getBlockState(this.at.set(chunkX * 16 + x, y - 1, chunkZ * 16 + z));
                    if (!state.isAir() && (!state.getFluidState().isEmpty()
                            || (this.looks.air(this.looks.of(state, this.at.getX(), y - 1, this.at.getZ())) & BlockLooks.AIR_STOPS_Y) != 0)) {
                        break;
                    }
                    y--;
                }
                // Nothing solid that far down: the rain's height as it is
                lowest[x + 16 * z] = top - y >= DESCENT ? top : y;
            }
        }
    }
}
