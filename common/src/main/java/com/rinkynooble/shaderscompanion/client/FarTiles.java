package com.rinkynooble.shaderscompanion.client;

import com.rinkynooble.shaderscompanion.client.far.FarGround;
import java.util.Arrays;
import net.minecraft.client.Minecraft;

/**
 * Land beyond the loaded chunks for a map around the camera: asks the far store for its tiles ({@link FarGround}), nearest
 * first, a few at a time, and for each again after a while, as land is explored or shared by a server. Main thread only.
 */
final class FarTiles {
    /** Tiles on each side of the window around the camera: 8 km. */
    private static final int ACROSS = 32;
    private static final int AT_ONCE = 4;
    private static final long AGAIN_UNKNOWN = 30_000_000_000L;
    private static final long AGAIN_KNOWN = 300_000_000_000L;

    /** Takes a tile, the {@code tileX}th and {@code tileZ}th of 256 blocks. */
    @FunctionalInterface
    interface Taker {
        void take(int tileX, int tileZ, FarGround.Tile tile);
    }

    private final Taker taker;
    /** Per place of the window: the tile asked for last, and when to ask for it again. */
    private final long[] asked = new long[ACROSS * ACROSS];
    private final long[] again = new long[ACROSS * ACROSS];
    private int asking;
    /** Another one for each world: answers for the last one don't count. */
    private int world;
    private int read;

    FarTiles(Taker taker) {
        this.taker = taker;
    }

    /** Starts over: another world, or none. */
    void clear() {
        this.world++;
        this.asking = 0;
        this.read = 0;
        Arrays.fill(this.asked, Long.MIN_VALUE);
    }

    /** How many tiles with land in them came since the start. */
    int read() {
        return this.read;
    }

    /** Each client tick, with the camera's block. */
    void tick(int blockX, int blockZ) {
        if (this.asking >= AT_ONCE || !FarGround.available()) {
            return;
        }
        long now = System.nanoTime();
        int size = FarGround.CELLS * 16;
        int tileX = Math.floorDiv(blockX, size);
        int tileZ = Math.floorDiv(blockZ, size);
        for (int ring = 0; ring < ACROSS / 2 && this.asking < AT_ONCE; ring++) {
            for (int dz = -ring; dz <= ring && this.asking < AT_ONCE; dz++) {
                for (int dx = -ring; dx <= ring && this.asking < AT_ONCE; dx += Math.abs(dz) == ring ? 1 : 2 * ring) {
                    this.ask(tileX + dx, tileZ + dz, now);
                }
            }
        }
    }

    private void ask(int x, int z, long now) {
        int place = Math.floorMod(z, ACROSS) * ACROSS + Math.floorMod(x, ACROSS);
        long key = (long) x << 32 | z & 0xFFFFFFFFL;
        if (this.asked[place] == key && now - this.again[place] < 0L) {
            return;
        }
        this.asked[place] = key;
        this.again[place] = now + AGAIN_UNKNOWN;
        this.asking++;
        int askedIn = this.world;
        FarGround.ask(x, z).whenCompleteAsync((tile, error) -> {
            if (askedIn != this.world) {
                return;
            }
            this.asking--;
            if (error == null && tile != null) {
                this.read++;
                this.again[place] = System.nanoTime() + AGAIN_KNOWN;
                this.taker.take(x, z, tile);
            }
        }, Minecraft.getInstance());
    }
}
