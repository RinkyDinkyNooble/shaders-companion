package com.rinkynooble.shaderscompanion.far;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** What the server hides in a column: ids below 10 are opaque full blocks here, the others aren't. */
class EnclosedBlocksTest {
    private static final int STONE = 1;
    private static final int ORE = 2;
    private static final int PLANKS = 3;
    private static final int AIR = 10;
    private static final int CHEST = 11;
    private static final int DOOR = 12;

    private static int[][] column(int sections, int id) {
        int[][] column = new int[sections][4096];
        for (int[] section : column) {
            Arrays.fill(section, id);
        }
        return column;
    }

    private static void set(int[][] column, int x, int y, int z, int id) {
        column[y >> 4][x | z << 4 | (y & 15) << 8] = id;
    }

    private static int get(int[][] column, int x, int y, int z) {
        return column[y >> 4][x | z << 4 | (y & 15) << 8];
    }

    private static void box(int[][] column, int x0, int y0, int z0, int x1, int y1, int z1, int id) {
        for (int x = x0; x <= x1; x++) {
            for (int y = y0; y <= y1; y++) {
                for (int z = z0; z <= z1; z++) {
                    set(column, x, y, z, id);
                }
            }
        }
    }

    private static boolean[][] hide(int[][] column) {
        return EnclosedBlocks.hide(column, id -> id < 10);
    }

    @Test
    void oresInTheRockAreHiddenAndOresInViewStay() {
        int[][] column = column(2, STONE);
        set(column, 5, 5, 5, ORE);
        // At the column's side, and on the top, under the open air
        set(column, 0, 9, 3, ORE);
        set(column, 8, 31, 8, ORE);
        // On the wall of a shaft open to the sky
        box(column, 3, 20, 10, 3, 31, 10, AIR);
        set(column, 4, 25, 10, ORE);
        boolean[][] hidden = hide(column);
        assertEquals(STONE, get(column, 5, 5, 5));
        assertTrue(hidden[0][5 | 5 << 4 | 5 << 8]);
        assertEquals(STONE, get(column, 0, 9, 3));
        assertEquals(ORE, get(column, 8, 31, 8));
        assertEquals(ORE, get(column, 4, 25, 10));
    }

    @Test
    void aClosedRoomInsideTheColumnIsFilledWithWhatStandsInIt() {
        int[][] column = column(3, STONE);
        // Across two sections, with planks for walls
        box(column, 3, 12, 3, 9, 19, 9, PLANKS);
        box(column, 4, 13, 4, 8, 18, 8, AIR);
        set(column, 5, 13, 5, CHEST);
        set(column, 6, 13, 5, ORE);
        hide(column);
        for (int[] section : Arrays.copyOf(column, 2)) {
            for (int id : section) {
                assertEquals(STONE, id);
            }
        }
    }

    @Test
    void aRoomWithAWayOutIsSentAsItIs() {
        for (int way = 0; way < 3; way++) {
            int[][] column = column(2, STONE);
            box(column, 4, 13, 4, 8, 18, 8, AIR);
            set(column, 5, 13, 5, CHEST);
            switch (way) {
                // A door to a shaft, a way to the column's side, a hole in the roof
                case 0 -> {
                    set(column, 9, 14, 6, DOOR);
                    box(column, 10, 14, 6, 10, 31, 6, AIR);
                }
                case 1 -> box(column, 0, 14, 6, 3, 14, 6, AIR);
                default -> box(column, 6, 19, 6, 6, 31, 6, AIR);
            }
            hide(column);
            assertEquals(CHEST, get(column, 5, 13, 5), "way " + way);
            assertEquals(AIR, get(column, 7, 17, 7), "way " + way);
        }
    }

    @Test
    void aRoomUnderAnEmptySectionIsOpenOnlyWithoutARoof() {
        int[][] column = column(3, STONE);
        column[1] = null;
        box(column, 5, 10, 5, 7, 15, 7, AIR);
        set(column, 6, 10, 6, CHEST);
        box(column, 10, 34, 10, 12, 36, 12, AIR);
        set(column, 11, 34, 11, CHEST);
        hide(column);
        assertNull(column[1]);
        assertEquals(CHEST, get(column, 6, 10, 6));
        assertEquals(STONE, get(column, 11, 34, 11));
    }

    /** A building that fills its chunk: its corner columns have the next chunks beside them, and walls like themselves. */
    @Test
    void theCornersOfABuildingAtTheBorderStay() {
        int[][] column = column(3, STONE);
        box(column, 0, 16, 0, 15, 40, 15, PLANKS);
        box(column, 1, 17, 1, 14, 39, 14, AIR);
        box(column, 0, 41, 0, 15, 47, 15, AIR);
        // A way out, so its rooms are no secret
        set(column, 0, 20, 7, DOOR);
        hide(column);
        for (int y = 16; y <= 40; y++) {
            for (int corner = 0; corner < 4; corner++) {
                assertEquals(PLANKS, get(column, (corner & 1) * 15, y, (corner >> 1) * 15), "corner " + corner + " at " + y);
            }
        }
    }

    /** A thick wall or cliff at the border, with lower ground in the chunk: its outside shows what it shows elsewhere, but no ore. */
    @Test
    void aCliffAtTheBorderStaysButItsOresDoNot() {
        int[][] column = column(3, STONE);
        box(column, 4, 8, 0, 15, 47, 15, AIR);
        box(column, 0, 8, 0, 3, 40, 15, PLANKS);
        box(column, 0, 41, 0, 3, 47, 15, AIR);
        set(column, 0, 20, 5, ORE);
        set(column, 1, 24, 5, ORE);
        hide(column);
        assertEquals(PLANKS, get(column, 0, 30, 8));
        assertEquals(PLANKS, get(column, 0, 20, 5));
        assertEquals(PLANKS, get(column, 1, 24, 5));
    }

    /** In any column: exactly the cells that no way through see-through blocks reaches, and that touch none it does, change. */
    @Test
    void nothingThatCanBeSeenChanges() {
        Random random = new Random(7);
        for (int round = 0; round < 20; round++) {
            int[][] column = column(2, STONE);
            double air = 0.1 + 0.05 * (round % 10);
            for (int[] section : column) {
                for (int i = 0; i < 4096; i++) {
                    section[i] = random.nextDouble() < air ? AIR + random.nextInt(3) : random.nextInt(10);
                }
            }
            int[][] before = {column[0].clone(), column[1].clone()};
            boolean[][][] seen = seen(before);
            boolean[][] hidden = hide(column);
            for (int x = 0; x < 16; x++) {
                for (int y = 0; y < 32; y++) {
                    for (int z = 0; z < 16; z++) {
                        boolean visible = seen[x][y][z] || besideSeen(seen, x, y, z) || y == 31 && get(before, x, y, z) < 10;
                        boolean replaced = hidden[y >> 4][x | z << 4 | (y & 15) << 8];
                        if (x > 0 && x < 15 && z > 0 && z < 15) {
                            assertEquals(!visible, replaced, x + " " + y + " " + z);
                        } else {
                            // At the side what could be seen from the next chunk may stay
                            assertTrue(!visible || !replaced, x + " " + y + " " + z);
                        }
                        if (!replaced) {
                            assertEquals(get(before, x, y, z), get(column, x, y, z));
                        } else {
                            assertTrue(get(column, x, y, z) < 10);
                        }
                    }
                }
            }
            int[][] again = {column[0].clone(), column[1].clone()};
            hide(again);
            assertArrayEquals(column, again);
        }
    }

    /** The see-through cells of a column of two sections with a way to its sides or its top, found by asking until nothing changes. */
    private static boolean[][][] seen(int[][] column) {
        boolean[][][] seen = new boolean[16][32][16];
        boolean changed = true;
        while (changed) {
            changed = false;
            for (int x = 0; x < 16; x++) {
                for (int y = 0; y < 32; y++) {
                    for (int z = 0; z < 16; z++) {
                        boolean edge = x == 0 || x == 15 || z == 0 || z == 15 || y == 31;
                        if (!seen[x][y][z] && get(column, x, y, z) >= 10 && (edge || besideSeen(seen, x, y, z))) {
                            seen[x][y][z] = true;
                            changed = true;
                        }
                    }
                }
            }
        }
        return seen;
    }

    private static boolean besideSeen(boolean[][][] seen, int x, int y, int z) {
        return x > 0 && seen[x - 1][y][z] || x < 15 && seen[x + 1][y][z] || y > 0 && seen[x][y - 1][z] || y < 31 && seen[x][y + 1][z]
                || z > 0 && seen[x][y][z - 1] || z < 15 && seen[x][y][z + 1];
    }
}
