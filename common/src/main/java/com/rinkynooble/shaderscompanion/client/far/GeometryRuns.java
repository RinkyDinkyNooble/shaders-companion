package com.rinkynooble.shaderscompanion.client.far;

import java.util.Map;
import java.util.TreeMap;

/**
 * Who has which part of a buffer: runs of {@link #UNIT_BYTES}, handed out first fit. Freed runs join their neighbours.
 * Keeps only numbers; the buffer is the caller's.
 */
final class GeometryRuns {
    /** A run is made of units of 64 uints, 256 bytes (32 quads). */
    static final int UNIT_UINTS = 64;
    static final long UNIT_BYTES = UNIT_UINTS * 4L;

    /** Free runs, start to length. */
    private final TreeMap<Integer, Integer> free = new TreeMap<>();
    private int size;
    private int used;

    /** The units this many uints take. */
    static int units(int uints) {
        return (uints + UNIT_UINTS - 1) / UNIT_UINTS;
    }

    /** The start of a run of this many units, now taken, or -1 when none is free. */
    int take(int units) {
        for (Map.Entry<Integer, Integer> run : free.entrySet()) {
            if (run.getValue() >= units) {
                int start = run.getKey();
                int length = run.getValue();
                free.remove(start);
                if (length > units) {
                    free.put(start + units, length - units);
                }
                used += units;
                return start;
            }
        }
        return -1;
    }

    /** Takes units that are free, at this place. */
    void takeAt(int start, int units) {
        Map.Entry<Integer, Integer> run = free.floorEntry(start);
        int before = start - run.getKey();
        int after = run.getValue() - before - units;
        if (after < 0) {
            throw new IllegalArgumentException(units + " units at " + start + " aren't all free");
        }
        free.remove(run.getKey());
        if (before > 0) {
            free.put(run.getKey(), before);
        }
        if (after > 0) {
            free.put(start + units, after);
        }
        used += units;
    }

    void giveBack(int start, int units) {
        used -= units;
        join(start, units);
    }

    private void join(int start, int units) {
        int end = start + units;
        Map.Entry<Integer, Integer> before = free.floorEntry(start);
        if (before != null && before.getKey() + before.getValue() == start) {
            start = before.getKey();
            units += before.getValue();
            free.remove(start);
        }
        Integer after = free.remove(end);
        if (after != null) {
            units += after;
        }
        free.put(start, units);
    }

    /** The buffer has this many units now: more than before. */
    void grow(int units) {
        int before = size;
        size = units;
        join(before, units - before);
    }

    /** Everything is free again. */
    void clear() {
        free.clear();
        used = 0;
        if (size > 0) {
            free.put(0, size);
        }
    }

    int used() {
        return used;
    }

    int size() {
        return size;
    }

    /** How many free runs there are (the tests: freed neighbours have joined). */
    int freeRuns() {
        return free.size();
    }
}
