package com.rinkynooble.shaderscompanion.compat;

import net.minecraft.world.level.ChunkPos;

/** A ChunkPos's coordinates and packed form: up to 1.21.11 its public fields, toLong() and asLong() (since 26.1 a record's). */
public final class ChunkCoords {
    private ChunkCoords() {
    }

    public static int x(ChunkPos pos) {
        return pos.x;
    }

    public static int z(ChunkPos pos) {
        return pos.z;
    }

    /** The position packed in one long, as Minecraft keys its chunk maps. */
    public static long pack(ChunkPos pos) {
        return pos.toLong();
    }

    public static long pack(int x, int z) {
        return ChunkPos.asLong(x, z);
    }

    public static ChunkPos unpack(long packed) {
        return new ChunkPos(packed);
    }
}
