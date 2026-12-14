package com.rinkynooble.shaderscompanion.client.world;

import java.util.Arrays;
import java.util.Comparator;
import java.util.function.ToIntFunction;
import net.minecraft.core.SectionPos;

/**
 * A window of cells (sections, chunk columns, map tiles) around a middle that moves, for data that stays where it is: a
 * cell's slot is its position modulo the window's size, so when the middle moves only the cells that come in replace
 * others. A slot is shared by every cell a window apart, so the window also keeps which cell each slot holds; whoever
 * asks about a cell asks for it ({@link #find}), never for its slot alone.
 * <p>
 * The window around a middle cell goes from {@code middle - size / 2} to {@code size} cells further on each axis.
 */
public final class RingWindow {
    /** No cell: not the packed position of any. */
    private static final long NONE = Long.MIN_VALUE;

    private final int sizeX;
    private final int sizeY;
    private final int sizeZ;
    private final long[] held;
    /** Every cell of the window from its middle, x, y and z each, nearest first. */
    private final int[] offsets;

    public RingWindow(int sizeX, int sizeY, int sizeZ) {
        this.sizeX = sizeX;
        this.sizeY = sizeY;
        this.sizeZ = sizeZ;
        this.held = new long[sizeX * sizeY * sizeZ];
        this.offsets = nearestFirst(sizeX, sizeY, sizeZ);
        this.clear();
    }

    /** How many cells the window has, and slots. */
    public int cells() {
        return this.held.length;
    }

    /** The i-th nearest cell's offset from the middle, along x, y and z. */
    public int x(int i) {
        return this.offsets[i * 3];
    }

    public int y(int i) {
        return this.offsets[i * 3 + 1];
    }

    public int z(int i) {
        return this.offsets[i * 3 + 2];
    }

    /** The slot that holds this cell, or -1 when its slot holds another cell or none. */
    public int find(int x, int y, int z) {
        int slot = this.slot(x, y, z);
        return this.held[slot] == SectionPos.asLong(x, y, z) ? slot : -1;
    }

    /** As {@link #find} for the cells of a column whatever their height: the i-th of its {@code sizeY} slots, or -1. */
    public int findInColumn(int x, int i, int z) {
        int slot = this.slot(x, i, z);
        long cell = this.held[slot];
        return cell != NONE && SectionPos.x(cell) == x && SectionPos.z(cell) == z ? slot : -1;
    }

    /** Gives the cell its slot, taking it from the cell that had it, and returns the slot. */
    public int take(int x, int y, int z) {
        int slot = this.slot(x, y, z);
        this.held[slot] = SectionPos.asLong(x, y, z);
        return slot;
    }

    /** No slot holds a cell. */
    public void clear() {
        Arrays.fill(this.held, NONE);
    }

    /** Whether a cell this far from the middle is in the window. */
    public boolean reaches(int dx, int dy, int dz) {
        return within(dx, this.sizeX) && within(dy, this.sizeY) && within(dz, this.sizeZ);
    }

    /** Where a cell lies within the stored data along an axis of this size, in cells. */
    public static int place(int cell, int size) {
        return Math.floorMod(cell, size);
    }

    private static boolean within(int offset, int size) {
        return offset >= -(size / 2) && offset < size - size / 2;
    }

    private int slot(int x, int y, int z) {
        return (place(y, this.sizeY) * this.sizeZ + place(z, this.sizeZ)) * this.sizeX + place(x, this.sizeX);
    }

    /**
     * The offsets of a window's cells from its middle cell (x, y, z each), nearest to the window's centre first; cells at
     * the same distance keep the order of a loop over y, then z, then x.
     */
    static int[] nearestFirst(int sizeX, int sizeY, int sizeZ) {
        int[] all = new int[sizeX * sizeY * sizeZ * 3];
        Integer[] order = new Integer[all.length / 3];
        for (int i = 0; i < order.length; i++) {
            all[i * 3] = i % sizeX - sizeX / 2;
            all[i * 3 + 1] = i / (sizeX * sizeZ) - sizeY / 2;
            all[i * 3 + 2] = i / sizeX % sizeZ - sizeZ / 2;
            order[i] = i;
        }
        // Twice the distance from the window's centre, which lies on a cell's edge when the size is even
        ToIntFunction<Integer> distance = i -> {
            int x = all[i * 3] * 2 + 1 - (sizeX & 1);
            int y = all[i * 3 + 1] * 2 + 1 - (sizeY & 1);
            int z = all[i * 3 + 2] * 2 + 1 - (sizeZ & 1);
            return x * x + y * y + z * z;
        };
        Arrays.sort(order, Comparator.comparingInt(distance));
        int[] sorted = new int[all.length];
        for (int i = 0; i < order.length; i++) {
            System.arraycopy(all, order[i] * 3, sorted, i * 3, 3);
        }
        return sorted;
    }
}
