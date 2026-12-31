package com.rinkynooble.shaderscompanion.client.pack;

import it.unimi.dsi.fastutil.objects.Object2IntMap;
import net.minecraft.world.level.block.state.BlockState;

/** The id the mod gives foliage in a pipeline's block ids (API.md, "Lamps"), and what reads the ids without it. Main thread. */
public final class BlockIds {
    /** Foliage the shader pack doesn't list. In Sundial's special range (8192-9999), which leaves it unused. */
    public static final int FOLIAGE = 8211;

    /** Whether the ids of the pipeline in use have it: only then does the number mean that. */
    private static boolean foliageGiven;

    private BlockIds() {
    }

    public static void foliageGiven(boolean given) {
        foliageGiven = given;
    }

    /** A block state's id for all that asks for no foliage: foliage has the one of any block that isn't in the map. */
    public static int of(Object2IntMap<BlockState> ids, BlockState state) {
        int id = ids.getInt(state);
        return foliageGiven && id == FOLIAGE ? ids.defaultReturnValue() : id;
    }
}
