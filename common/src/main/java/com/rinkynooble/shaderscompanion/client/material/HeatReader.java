package com.rinkynooble.shaderscompanion.client.material;

import java.util.List;
import java.util.function.Consumer;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;

/**
 * What an installed mod knows of heat, for {@link BlockHeat} and the hot air. The loader's code adds one per mod at the
 * client's start ({@link BlockHeat#add}); one that throws isn't asked again. Render thread only.
 */
public interface HeatReader {
    /**
     * A structure of many blocks that is hot from outside.
     *
     * @param min its lowest block
     * @param max its highest block
     * @param heat how much its sides heat the air, 0 to 1 (lava)
     */
    record Structure(BlockPos min, BlockPos max, float heat) {
    }

    /** The mod, as the log and the status line call it. */
    String name();

    /** Blocks the mod's own settings call hot, as lines of the user's heat.txt: they count where nothing else is known of a block. */
    default List<String> blocks() {
        return List.of();
    }

    /** How hot the open air is at a place in degrees Celsius, without what blocks near it add, or NaN for no answer. */
    default float outdoors(ClientLevel level, BlockPos at) {
        return Float.NaN;
    }

    /** Whether the world has no air that could shimmer. */
    default boolean airless(ClientLevel level) {
        return false;
    }

    /** The hot structures up to {@code reach} blocks from a place. Asked about once a second. */
    default void structures(ClientLevel level, BlockPos around, int reach, Consumer<Structure> found) {
    }
}
