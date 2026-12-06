package com.rinkynooble.shaderscompanion.compat;

import net.minecraft.world.level.ChunkPos;

/** A ChunkPos's coordinates and packed form: since 26.1 a record's accessors and pack() (up to 1.21.11 its fields). */
public final class ChunkCoords {
    private ChunkCoords() {
    }

    public static int x(ChunkPos pos) {
        return pos.x();
    }

    public static int z(ChunkPos pos) {
        return pos.z();
    }

    /** The position packed in one long, as Minecraft keys its chunk maps. */
    public static long pack(ChunkPos pos) {
        return pos.pack();
    }
}
