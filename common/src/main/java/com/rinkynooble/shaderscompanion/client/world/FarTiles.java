package com.rinkynooble.shaderscompanion.client.world;

import com.rinkynooble.shaderscompanion.client.far.FarGround;
import net.minecraft.client.Minecraft;

/**
 * Land beyond the loaded chunks for a map around the camera: asks the far store for its tiles ({@link FarGround}), nearest
 * first, a few at a time, and for each again after a while, as land is explored or shared by a server. One per world.
 * Main thread only.
 */
public final class FarTiles {
    private static final int TILE_BLOCKS = FarGround.CELLS * 16;
    /** Tiles on each side of the window around the camera: 8 km. */
    private static final int ACROSS = 32;
    private static final int AT_ONCE = 4;
    private static final long AGAIN_UNKNOWN = 30_000_000_000L;
    private static final long AGAIN_KNOWN = 300_000_000_000L;

    /** Takes a tile, the {@code tileX}th and {@code tileZ}th of 256 blocks. */
    @FunctionalInterface
    public interface Taker {
        void take(int tileX, int tileZ, FarGround.Tile tile);
    }

    private final Taker taker;
    /** The tiles asked for, and per slot when to ask for its tile again. */
    private final RingWindow asked = new RingWindow(ACROSS, 1, ACROSS);
    private final long[] again = new long[this.asked.cells()];
    private int asking;
    private int read;

    public FarTiles(Taker taker) {
        this.taker = taker;
    }

    /** How many tiles with land in them have come. */
    public int read() {
        return this.read;
    }

    /** Each client tick, with the camera's block. */
    public void tick(int blockX, int blockZ) {
        if (!FarGround.available()) {
            return;
        }
        long now = System.nanoTime();
        int tileX = Math.floorDiv(blockX, TILE_BLOCKS);
        int tileZ = Math.floorDiv(blockZ, TILE_BLOCKS);
        for (int i = 0; i < this.asked.cells() && this.asking < AT_ONCE; i++) {
            this.ask(tileX + this.asked.x(i), tileZ + this.asked.z(i), now);
        }
    }

    private void ask(int x, int z, long now) {
        int known = this.asked.find(x, 0, z);
        if (known >= 0 && now - this.again[known] < 0L) {
            return;
        }
        int slot = this.asked.take(x, 0, z);
        this.again[slot] = now + AGAIN_UNKNOWN;
        this.asking++;
        FarGround.ask(x, z).whenCompleteAsync((tile, error) -> {
            this.asking--;
            if (error == null && tile != null) {
                this.read++;
                this.again[slot] = System.nanoTime() + AGAIN_KNOWN;
                this.taker.take(x, z, tile);
            }
        }, Minecraft.getInstance());
    }
}
