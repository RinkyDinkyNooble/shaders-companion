package com.rinkynooble.shaderscompanion.client.light;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayDeque;
import java.util.Random;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/** The flood against the light worked out from nothing in a whole small world, with every door in it solid. */
class DoorFloodTest {
    private static final int CHUNKS = 5;
    private static final int WIDTH = CHUNKS * 16;
    private static final int HEIGHT = 12;
    /** The chunk the flood is asked for: in the middle, so doors stand beyond its reach on every side. */
    private static final int CHUNK = 2;

    private static final class Blocks implements DoorFlood.World {
        final boolean sky;
        final int[] opacity = new int[WIDTH * WIDTH * HEIGHT];
        final int[] emission = new int[opacity.length];
        final LongOpenHashSet doors = new LongOpenHashSet();
        int[] light;

        /** Rubble: each block at random. */
        static Blocks rubble(long seed, boolean sky, double walls) {
            Blocks blocks = new Blocks(sky);
            Random random = new Random(seed);
            for (int y = 0; y < HEIGHT - 2; y++) {
                for (int z = 0; z < WIDTH; z++) {
                    for (int x = 0; x < WIDTH; x++) {
                        double kind = random.nextDouble();
                        int i = index(x, y, z);
                        if (kind < walls) {
                            blocks.opacity[i] = 15;
                        } else if (kind < walls + 0.05) {
                            blocks.opacity[i] = 1;
                        } else if (kind < walls + 0.08) {
                            blocks.doors.add(BlockPos.asLong(x, y, z));
                        } else if (kind < walls + 0.085) {
                            blocks.emission[i] = 1 + random.nextInt(15);
                        }
                    }
                }
            }
            blocks.light = blocks.spread(false);
            return blocks;
        }

        /** Tunnels through solid rock, with doors, lamps and shafts up to the sky: light goes as far in them as it can. */
        static Blocks tunnels(long seed, boolean sky) {
            Blocks blocks = new Blocks(sky);
            Random random = new Random(seed);
            for (int i = 0; i < index(0, HEIGHT - 2, 0); i++) {
                blocks.opacity[i] = 15;
            }
            for (int y = 1; y < HEIGHT - 2; y += 3) {
                for (int line = 2; line < WIDTH; line += 4) {
                    for (int axis = 0; axis < 2; axis++) {
                        if (random.nextInt(3) == 0) {
                            for (int along = 0; along < WIDTH; along++) {
                                blocks.dig(random, axis == 0 ? along : line, y, axis == 0 ? line : along);
                            }
                        }
                    }
                }
            }
            blocks.light = blocks.spread(false);
            return blocks;
        }

        private void dig(Random random, int x, int y, int z) {
            opacity[index(x, y, z)] = 0;
            int kind = random.nextInt(60);
            if (kind < 4) {
                doors.add(BlockPos.asLong(x, y, z));
            } else if (kind == 4) {
                emission[index(x, y, z)] = 15;
            } else if (kind == 5) {
                for (int up = y + 1; up < HEIGHT; up++) {
                    opacity[index(x, up, z)] = 0;
                }
            }
        }

        private Blocks(boolean sky) {
            this.sky = sky;
        }

        static int index(int x, int y, int z) {
            return (y * WIDTH + z) * WIDTH + x;
        }

        static int index(long pos) {
            return index(BlockPos.getX(pos), BlockPos.getY(pos), BlockPos.getZ(pos));
        }

        /** The light engine's light, or with the doors solid. */
        int[] spread(boolean doorsClosed) {
            int[] light = new int[opacity.length];
            ArrayDeque<Long> queue = new ArrayDeque<>();
            for (int y = 0; y < HEIGHT; y++) {
                for (int z = 0; z < WIDTH; z++) {
                    for (int x = 0; x < WIDTH; x++) {
                        int source = sky ? (y == HEIGHT - 1 ? 15 : 0) : emission[index(x, y, z)];
                        if (source > 0) {
                            light[index(x, y, z)] = source;
                            queue.add(BlockPos.asLong(x, y, z));
                        }
                    }
                }
            }
            while (!queue.isEmpty()) {
                long pos = queue.poll();
                int value = light[index(pos)];
                for (Direction direction : Direction.values()) {
                    long next = BlockPos.offset(pos, direction);
                    if (!loaded(next) || doorsClosed && doors.contains(next)) {
                        continue;
                    }
                    int dims = opacity[index(next)];
                    int there = sky && direction == Direction.DOWN && value == 15 && dims == 0 ? 15 : value - Math.max(1, dims);
                    if (there > light[index(next)]) {
                        light[index(next)] = there;
                        queue.add(next);
                    }
                }
            }
            return light;
        }

        @Override
        public boolean sky() {
            return sky;
        }

        @Override
        public boolean loaded(long pos) {
            int x = BlockPos.getX(pos);
            int y = BlockPos.getY(pos);
            int z = BlockPos.getZ(pos);
            return x >= 0 && y >= 0 && z >= 0 && x < WIDTH && y < HEIGHT && z < WIDTH;
        }

        @Override
        public int light(long pos) {
            return light[index(pos)];
        }

        @Override
        public int emission(long pos) {
            return sky ? 0 : emission[index(pos)];
        }

        @Override
        public int opacity(long pos) {
            return opacity[index(pos)];
        }

        @Override
        public boolean passes(long from, long to, Direction direction) {
            return true;
        }
    }

    /** Returns how many cells of the chunk the doors darken. */
    private static int check(Blocks blocks) {
        LongArrayList near = new LongArrayList();
        for (long door : blocks.doors) {
            if (Math.abs((BlockPos.getX(door) >> 4) - CHUNK) <= 1 && Math.abs((BlockPos.getZ(door) >> 4) - CHUNK) <= 1) {
                near.add(door);
            }
        }
        DoorFlood flood = new DoorFlood(blocks, blocks.doors, near, CHUNK, CHUNK);
        int[] truth = blocks.spread(true);
        int darker = 0;
        for (int y = 0; y < HEIGHT; y++) {
            for (int z = CHUNK * 16 - 1; z <= CHUNK * 16 + 16; z++) {
                for (int x = CHUNK * 16 - 1; x <= CHUNK * 16 + 16; x++) {
                    long pos = BlockPos.asLong(x, y, z);
                    if (blocks.doors.contains(pos)) {
                        continue;
                    }
                    assertEquals(truth[Blocks.index(pos)], flood.light(pos), "at " + x + " " + y + " " + z);
                    darker += truth[Blocks.index(pos)] < blocks.light(pos) ? 1 : 0;
                }
            }
        }
        return darker;
    }

    @Test
    void lampLightIsTheSameAsWorkedOutFromNothing() {
        this.checkAll(false);
    }

    @Test
    void skyLightIsTheSameAsWorkedOutFromNothing() {
        this.checkAll(true);
    }

    private void checkAll(boolean sky) {
        int rubble = 0;
        int tunnels = 0;
        for (int seed = 0; seed < 12; seed++) {
            rubble += check(Blocks.rubble(seed, sky, 0.1 + 0.05 * seed));
        }
        for (int seed = 0; seed < 60; seed++) {
            tunnels += check(Blocks.tunnels(seed, sky));
        }
        assertTrue(rubble > 1000 && tunnels > 1000, "the doors should close something: " + rubble + ", " + tunnels);
    }
}
