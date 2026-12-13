package com.rinkynooble.shaderscompanion.far;

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import java.util.function.IntPredicate;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The server's anti-x-ray step for shared far terrain ({@code hideEnclosed}): what can't be seen from outside a column
 * about to be sent is replaced by its section's most common enclosed block (stone, deepslate) without light. That is
 * <ul>
 * <li>every opaque full block whose six neighbours are opaque full blocks: ores in the rock;</li>
 * <li>every closed room: cells no way through anything but opaque full blocks connects to the column's sides or the air
 * above it, with what stands in them, and then the walls around them by the first rule.</li>
 * </ul>
 * Only the column itself is at hand. A room that touches its side may go on in the next chunk and have its way out there,
 * so it is sent as it is; so is every room with a door, a window or any other block that isn't a full one in its wall.
 * A block at the column's side has its neighbour across it counted as opaque: a wrong "open" would give away a block at
 * every chunk border. A wrong "opaque" hides a cave's wall there, which far terrain fills in any case, but also the
 * outside of a cliff or a building that ends at the border; so such a block stays what it is where that gives nothing
 * away ({@link #staysAtTheSide}). Above the column is open air, below it solid. Opacity is {@code isSolidRender} without a world, worked out once per block state. Common
 * code; thread-safe (the opacity table is only ever completed).
 */
final class EnclosedBlocks {
    private static final byte UNKNOWN = 0;
    private static final byte OPEN = 1;
    private static final byte OPAQUE = 2;
    private static volatile byte[] opacity = new byte[0];

    private EnclosedBlocks() {
    }

    /**
     * Replaces what is hidden in a column's sections (global block state ids, index x + 16 z + 256 y; a null section is
     * all air) in place; returns per section the voxels replaced (null where none were).
     */
    static boolean[][] hide(int[][] sections) {
        return hide(sections, EnclosedBlocks::opaque);
    }

    static boolean[][] hide(int[][] sections, IntPredicate opaque) {
        // Cells of the whole column: the section's number, then the index in it, so y + 1 is 256 on across sections too
        boolean[] solid = new boolean[sections.length << 12];
        for (int s = 0; s < sections.length; s++) {
            for (int i = 0; sections[s] != null && i < 4096; i++) {
                solid[s << 12 | i] = opaque.test(sections[s][i]);
            }
        }
        boolean[] reached = reachable(sections, solid);
        int ground = lowestSurface(solid);
        boolean[][] replaced = new boolean[sections.length][];
        for (int s = 0; s < sections.length; s++) {
            if (sections[s] == null) {
                continue;
            }
            boolean[] hidden = new boolean[4096];
            boolean[] rock = new boolean[4096];
            boolean any = false;
            boolean anyRock = false;
            IntOpenHashSet inView = new IntOpenHashSet();
            for (int i = 0; i < 4096; i++) {
                int cell = s << 12 | i;
                rock[i] = solid[cell] && enclosed(reached, cell);
                anyRock |= rock[i];
                if (solid[cell] && !rock[i]) {
                    inView.add(sections[s][i]);
                }
            }
            for (int i = 0; i < 4096; i++) {
                int cell = s << 12 | i;
                hidden[i] = rock[i] ? !staysAtTheSide(sections, solid, reached, cell, ground, inView) : !solid[cell] && !reached[cell];
                any |= hidden[i];
            }
            if (!any) {
                continue;
            }
            // A room always has a wall in its own section: the cells between it and the column's side
            int fill = mostCommon(sections[s], anyRock ? rock : java.util.Arrays.copyOfRange(solid, s << 12, s + 1 << 12));
            for (int i = 0; i < 4096; i++) {
                if (hidden[i]) {
                    sections[s][i] = fill;
                }
            }
            replaced[s] = hidden;
        }
        return replaced;
    }

    /**
     * Whether an enclosed block at the column's side, which may be in plain view from the next chunk, stays: a visible
     * block beside it is the same (the corner of a wall), or it stands higher than the column's lowest ground and its
     * section shows the same block elsewhere (a cliff). Any other, an ore above all, isn't given away.
     */
    private static boolean staysAtTheSide(int[][] sections, boolean[] solid, boolean[] reached, int cell, int ground, IntOpenHashSet inView) {
        int x = cell & 15;
        int z = cell >> 4 & 15;
        if (x > 0 && x < 15 && z > 0 && z < 15) {
            return false;
        }
        int id = sections[cell >> 12][cell & 4095];
        if (cell >> 8 > ground && inView.contains(id)) {
            return true;
        }
        for (int side = 0; side < 6; side++) {
            int other = neighbour(cell, side, solid.length);
            if (other >= 0 && solid[other] && sections[other >> 12][other & 4095] == id && !enclosed(reached, other)) {
                return true;
            }
        }
        return false;
    }

    /** The lowest of the heights at which the column's 256 stacks of blocks have their top opaque one (-1: one has none). */
    private static int lowestSurface(boolean[] solid) {
        int lowest = Integer.MAX_VALUE;
        for (int stack = 0; stack < 256; stack++) {
            int cell = solid.length - 256 + stack;
            while (cell >= 0 && !solid[cell]) {
                cell -= 256;
            }
            lowest = Math.min(lowest, cell >> 8);
        }
        return lowest;
    }

    /** The cells a way through blocks that aren't opaque connects to the column's sides or the air above it. */
    private static boolean[] reachable(int[][] sections, boolean[] solid) {
        boolean[] reached = new boolean[solid.length];
        IntArrayList next = new IntArrayList();
        for (int cell = 0; cell < solid.length; cell++) {
            if (sections[cell >> 12] == null) {
                // All air, so connected to the sides: only what lies over and under it has to be walked
                reached[cell] = true;
                continue;
            }
            int x = cell & 15;
            int z = cell >> 4 & 15;
            int y = cell >> 8 & 15;
            boolean outside = x == 0 || x == 15 || z == 0 || z == 15 || y == 15 && (cell + 256 >= solid.length || sections[(cell >> 12) + 1] == null)
                    || y == 0 && cell >= 4096 && sections[(cell >> 12) - 1] == null;
            if (outside && !solid[cell]) {
                reached[cell] = true;
                next.push(cell);
            }
        }
        while (!next.isEmpty()) {
            int cell = next.popInt();
            for (int side = 0; side < 6; side++) {
                int other = neighbour(cell, side, solid.length);
                if (other >= 0 && !solid[other] && !reached[other]) {
                    reached[other] = true;
                    next.push(other);
                }
            }
        }
        return reached;
    }

    /** Whether none of a cell's six neighbours can be reached (the open air above the column can). */
    private static boolean enclosed(boolean[] reached, int cell) {
        for (int side = 0; side < 6; side++) {
            int other = neighbour(cell, side, reached.length);
            if (other >= 0 && reached[other]) {
                return false;
            }
        }
        return cell + 256 < reached.length;
    }

    /** The cell beside another (0 to 3 across the sides, 4 below, 5 above), or -1 outside the column. */
    private static int neighbour(int cell, int side, int cells) {
        return switch (side) {
            case 0 -> (cell & 15) > 0 ? cell - 1 : -1;
            case 1 -> (cell & 15) < 15 ? cell + 1 : -1;
            case 2 -> (cell >> 4 & 15) > 0 ? cell - 16 : -1;
            case 3 -> (cell >> 4 & 15) < 15 ? cell + 16 : -1;
            case 4 -> cell >= 256 ? cell - 256 : -1;
            default -> cell + 256 < cells ? cell + 256 : -1;
        };
    }

    /** The most common of a section's ids among the cells chosen. */
    private static int mostCommon(int[] ids, boolean[] chosen) {
        Int2IntOpenHashMap counts = new Int2IntOpenHashMap();
        int best = 0;
        int most = 0;
        for (int i = 0; i < 4096; i++) {
            if (chosen[i] && counts.addTo(ids[i], 1) + 1 > most) {
                most = counts.get(ids[i]);
                best = ids[i];
            }
        }
        return best;
    }

    /** Whether a block state id is an opaque full block (worked out once per id). */
    private static boolean opaque(int id) {
        byte[] table = opacity;
        if (id >= 0 && id < table.length && table[id] != UNKNOWN) {
            return table[id] == OPAQUE;
        }
        BlockState state = Block.BLOCK_STATE_REGISTRY.byId(id);
        boolean solid;
        try {
            solid = state != null && state.isSolidRender(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
        } catch (RuntimeException e) {
            // A modded block that wants a real world: never counted as hiding anything
            solid = false;
        }
        if (id >= 0) {
            synchronized (EnclosedBlocks.class) {
                byte[] t = opacity;
                if (id >= t.length) {
                    t = java.util.Arrays.copyOf(t, Math.max(id + 1, Math.max(1024, Block.BLOCK_STATE_REGISTRY.size())));
                }
                t[id] = solid ? OPAQUE : OPEN;
                opacity = t;
            }
        }
        return solid;
    }
}
