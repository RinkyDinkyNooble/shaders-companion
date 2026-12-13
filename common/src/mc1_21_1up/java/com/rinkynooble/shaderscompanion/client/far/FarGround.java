package com.rinkynooble.shaderscompanion.client.far;

import java.util.concurrent.CompletableFuture;

/**
 * The lie of the land out of the far store, for the fog's ground map and the clouds' climate map (FarTiles). This
 * version's far worker can't be asked for it yet (FarWorker.ask), so there is none: both maps know the loaded chunks only.
 */
public final class FarGround {
    /** Cells per side of a tile. */
    public static final int CELLS = 16;

    /** One tile: per cell (x + 16 z) the ground's height (NaN unknown), the water's share and the biome's name ("" unknown). */
    public record Tile(float[] ground, float[] water, String[] biome) {
    }

    private FarGround() {
    }

    /** Whether the far store runs (asking is pointless otherwise). */
    public static boolean available() {
        return false;
    }

    /** The tile at (tileX, tileZ) * 256 blocks; null in the future when the store holds nothing there. */
    public static CompletableFuture<Tile> ask(int tileX, int tileZ) {
        return CompletableFuture.completedFuture(null);
    }
}
