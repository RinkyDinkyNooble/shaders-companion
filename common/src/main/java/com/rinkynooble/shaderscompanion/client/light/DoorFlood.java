package com.rinkynooble.shaderscompanion.client.light;

import it.unimi.dsi.fastutil.ints.IntArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.LongIterable;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

/**
 * One kind of light around a chunk as it would be with the closed doors solid, worked out from the light engine's the way
 * the engine takes light out when a block turns solid: from each door the light that could have come through it is taken
 * away (every cell darker than the cell it was reached from, out to where the light runs out), and then the cells around
 * that area light it again from what is left, never through a closed door.
 * <p>
 * Light goes no further than {@link #REACH} blocks sideways (only sky light falling straight down does, and the flood has
 * no limit up or down), so what it finds for the chunk is exact when it knows the doors within that distance, whatever
 * stands further away.
 */
final class DoorFlood {
    /** Light of 15 is gone after this many blocks. */
    static final int REACH = 15;
    private static final Direction[] DIRECTIONS = Direction.values();

    /** The world and one layer of the engine's light, by packed block positions. */
    interface World {
        boolean sky();

        boolean loaded(long pos);

        int light(long pos);

        /** The light a cell gives itself (none in the sky's layer). */
        int emission(long pos);

        /** How much light a cell's block takes from what comes in. */
        int opacity(long pos);

        /** Whether the faces between two cells let light through. */
        boolean passes(long from, long to, Direction direction);
    }

    private final World world;
    private final LongSet closed;
    private final int minX;
    private final int minZ;
    private final int maxX;
    private final int maxZ;
    /** The cells whose light isn't the engine's (some of those far from the chunk aren't right: see {@link #light}). */
    private final Long2ByteOpenHashMap cells = new Long2ByteOpenHashMap();

    /**
     * @param closed every closed door (packed positions) within {@link #REACH} blocks of the chunk, at least
     * @param doors  those doors again, to go through
     */
    DoorFlood(World world, LongSet closed, LongIterable doors, int chunkX, int chunkZ) {
        this.world = world;
        this.closed = closed;
        this.minX = chunkX * 16 - REACH;
        this.minZ = chunkZ * 16 - REACH;
        this.maxX = chunkX * 16 + 15 + REACH;
        this.maxZ = chunkZ * 16 + 15 + REACH;
        this.cells.defaultReturnValue((byte) -1);
        LongArrayFIFOQueue brighter = new LongArrayFIFOQueue();
        this.takeOut(doors, brighter);
        this.lightAgain(brighter);
    }

    /** The cells whose light isn't the engine's, some in the chunks around too. */
    LongSet changed() {
        return this.cells.keySet();
    }

    /** A cell's light with the doors solid: right for every cell of the chunk and one block around it, but for the doors themselves. */
    int light(long pos) {
        byte value = this.cells.get(pos);
        return value >= 0 ? value : this.world.light(pos);
    }

    /**
     * A neighbour darker than the cell it was reached from may have had its light from it, so it goes too (down to its
     * own emission); a neighbour as bright or brighter has light of its own and lights the area again.
     */
    private void takeOut(LongIterable doors, LongArrayFIFOQueue brighter) {
        LongArrayFIFOQueue darker = new LongArrayFIFOQueue();
        IntArrayFIFOQueue darkerLevels = new IntArrayFIFOQueue();
        for (long door : doors) {
            int value = this.reaches(door) ? this.world.light(door) : 0;
            if (value > 0) {
                darker.enqueue(door);
                darkerLevels.enqueue(value);
                // A door that shines itself goes on doing so
                int emission = this.world.emission(door);
                if (emission > 0) {
                    this.cells.put(door, (byte) emission);
                    brighter.enqueue(door);
                }
            }
        }
        while (!darker.isEmpty()) {
            long pos = darker.dequeueLong();
            int value = darkerLevels.dequeueInt();
            for (Direction direction : DIRECTIONS) {
                long next = BlockPos.offset(pos, direction);
                if (!this.open(next)) {
                    continue;
                }
                int nextValue = this.light(next);
                if (nextValue == 0) {
                    continue;
                }
                // Full sky light falls straight down without losing any (under a closed trapdoor too): the cell below
                // a full cell taken out had its light from it
                boolean skyFall = this.world.sky() && direction == Direction.DOWN && value == 15 && nextValue == 15;
                if (nextValue >= value && !skyFall) {
                    brighter.enqueue(next);
                    continue;
                }
                if (!this.world.passes(pos, next, direction)) {
                    continue;
                }
                int emission = this.world.emission(next);
                this.cells.put(next, (byte) emission);
                darker.enqueue(next);
                darkerLevels.enqueue(nextValue);
                if (emission > 0) {
                    brighter.enqueue(next);
                }
            }
        }
    }

    /** As the light engine spreads it: losing at least 1 a cell, but for full sky light straight down through what doesn't dim it. */
    private void lightAgain(LongArrayFIFOQueue brighter) {
        while (!brighter.isEmpty()) {
            long pos = brighter.dequeueLong();
            int value = this.light(pos);
            if (value <= 1) {
                continue;
            }
            for (Direction direction : DIRECTIONS) {
                long next = BlockPos.offset(pos, direction);
                if (!this.open(next)) {
                    continue;
                }
                int opacity = this.world.opacity(next);
                int nextValue = this.world.sky() && direction == Direction.DOWN && value == 15 && opacity == 0 ? 15 : value - Math.max(1, opacity);
                if (nextValue <= 0 || nextValue <= this.light(next) || !this.world.passes(pos, next, direction)) {
                    continue;
                }
                this.cells.put(next, (byte) nextValue);
                brighter.enqueue(next);
            }
        }
    }

    private boolean open(long pos) {
        return this.reaches(pos) && !this.closed.contains(pos) && this.world.loaded(pos);
    }

    private boolean reaches(long pos) {
        int x = BlockPos.getX(pos);
        int z = BlockPos.getZ(pos);
        return x >= this.minX && x <= this.maxX && z >= this.minZ && z <= this.maxZ;
    }
}
