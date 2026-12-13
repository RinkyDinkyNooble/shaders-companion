package com.rinkynooble.shaderscompanion.client.far;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrays;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import java.util.function.LongToDoubleFunction;

/**
 * Where each uploaded mesh lies in the {@link FarGpuBuffers}: its record and its run of the geometry buffer
 * ({@link GeometryRuns}). Keeps only numbers and says what has to be done on the {@link Gpu}.
 * <p>
 * A mesh's new copy goes beside the old one. When no run is long enough the buffer grows; when it can't, the old copy
 * gives its place, and if that isn't enough either, the few meshes that take least of some stretch of the buffer move
 * elsewhere. The residency sends no more than fits ({@link MeshRoom}), so a mesh waits only until nodes that are going
 * have gone.
 */
final class MeshPlaces {
    /** An uploaded mesh: its record, its run's first unit, and the mesh without its quads. */
    record Place(int record, int unit, NodeMesh mesh) {
        int units() {
            return mesh.units();
        }
    }

    /** The buffers. */
    interface Gpu {
        /** Whether this many records and a mesh (or null) can be uploaded now; false while the GPU is behind. */
        boolean reserve(int records, NodeMesh mesh);

        /** Makes the geometry buffer longer; returns its units then, 0 when it can't be. */
        int growGeometry();

        /** Makes room for this many records; false when the graphics card has none. */
        boolean growRecords(int capacity);

        /** A mesh goes into its run, and its record is written. */
        void upload(Place place, NodeMesh mesh);

        /** A mesh that is there moves to another run. */
        void move(Place from, Place to);

        /** A record isn't in use any more. */
        void clear(int record);
    }

    enum Result {
        DONE,
        /** There is no room for the mesh; it is tried again once others have gone ({@link #retry}). */
        WAITS,
        /** The GPU is behind: the same again next frame. */
        LATER
    }

    /** Meshes that give way to another at once, at most. */
    static final int MOST_MOVES = 64;

    private final GeometryRuns runs = new GeometryRuns();
    private final Long2ObjectOpenHashMap<Place> places = new Long2ObjectOpenHashMap<>();
    /** The same by their first unit. */
    private final TreeMap<Integer, Place> byUnit = new TreeMap<>();
    private final IntArrayList freeRecords = new IntArrayList();
    private int recordCapacity;
    private int recordHigh;
    private final LongOpenHashSet waiting = new LongOpenHashSet();
    /** Runs were given back since the waiting ones were last tried. */
    private boolean roomFreed;
    private long moves;

    /** Nothing uploaded, in buffers of this size. */
    MeshPlaces(int units, int records) {
        runs.grow(units);
        recordCapacity = records;
    }

    Place of(long key) {
        return places.get(key);
    }

    int size() {
        return places.size();
    }

    /** Records below this may be in use. */
    int recordHigh() {
        return recordHigh;
    }

    /** Units of the geometry buffer in use. */
    int unitsUsed() {
        return runs.used();
    }

    /** Meshes that wait for room. */
    int waiting() {
        return waiting.size();
    }

    /** Meshes that had to give way to others so far. */
    long moves() {
        return moves;
    }

    /** Uploads a node's mesh, in place of its old one. */
    Result put(NodeMesh mesh, Gpu gpu) {
        if (!gpu.reserve(1, mesh)) {
            return Result.LATER;
        }
        int units = mesh.units();
        int unit = runs.take(units);
        if (unit < 0) {
            int size = gpu.growGeometry();
            if (size > 0) {
                runs.grow(size);
                roomFreed = true;
                unit = runs.take(units);
            }
        }
        if (unit < 0 && !gpu.reserve(1 + MOST_MOVES, mesh)) {
            return Result.LATER;
        }
        Place old = places.get(mesh.key);
        if (old != null) {
            takeAway(old);
        }
        if (unit < 0) {
            unit = runs.take(units);
            unit = unit < 0 ? makeRoom(units, gpu) : unit;
        }
        int record = unit < 0 ? -1 : old != null ? old.record : newRecord(gpu);
        if (record < 0) {
            if (unit >= 0) {
                runs.giveBack(unit, units);
            }
            if (old != null) {
                // Nothing stale stays on screen
                free(old.record, gpu);
            }
            waiting.add(mesh.key);
            return Result.WAITS;
        }
        Place place = new Place(record, unit, mesh.stub());
        gpu.upload(place, mesh);
        add(place);
        waiting.remove(mesh.key);
        return Result.DONE;
    }

    /** A node has no mesh any more. */
    Result remove(long key, Gpu gpu) {
        Place place = places.get(key);
        if (place != null) {
            if (!gpu.reserve(1, null)) {
                return Result.LATER;
            }
            takeAway(place);
            free(place.record, gpu);
        }
        waiting.remove(key);
        return Result.DONE;
    }

    private void add(Place place) {
        places.put(place.mesh.key, place);
        byUnit.put(place.unit, place);
    }

    private void takeAway(Place place) {
        places.remove(place.mesh.key);
        byUnit.remove(place.unit);
        runs.giveBack(place.unit, place.units());
        roomFreed = true;
    }

    private void free(int record, Gpu gpu) {
        gpu.clear(record);
        freeRecords.add(record);
    }

    private int newRecord(Gpu gpu) {
        if (!freeRecords.isEmpty()) {
            return freeRecords.removeInt(freeRecords.size() - 1);
        }
        if (recordHigh >= recordCapacity) {
            if (!gpu.growRecords(recordCapacity * 2)) {
                return -1;
            }
            recordCapacity *= 2;
        }
        return recordHigh++;
    }

    /**
     * Clears a stretch of the buffer, the one whose meshes are smallest together, by moving them elsewhere; returns its
     * start, now taken, or -1 when they don't fit elsewhere.
     */
    private int makeRoom(int units, Gpu gpu) {
        Place[] all = byUnit.values().toArray(new Place[0]);
        int first = -1;
        int last = 0;
        int least = Integer.MAX_VALUE;
        // Every stretch that begins where a mesh ends, with the meshes from "from" up to "to" in it
        int inside = 0;
        for (int from = 0, to = 0; from <= all.length; from++) {
            int start = endOf(all, from - 1);
            if (start + units > runs.size()) {
                break;
            }
            while (to < all.length && all[to].unit < start + units) {
                inside += all[to++].units();
            }
            if (inside < least && to - from <= MOST_MOVES) {
                least = inside;
                first = from;
                last = to;
            }
            if (to == from) {
                to++;
            } else {
                inside -= all[from].units();
            }
        }
        if (first < 0) {
            return -1;
        }
        int start = endOf(all, first - 1);
        // What is free in the stretch is taken first, so that nothing moves there
        List<int[]> gaps = new ArrayList<>();
        for (int i = first; i <= last; i++) {
            int from = Math.max(start, endOf(all, i - 1));
            int to = i < last ? all[i].unit : start + units;
            if (to > from) {
                runs.takeAt(from, to - from);
                gaps.add(new int[]{from, to - from});
            }
        }
        List<Place> moved = new ArrayList<>();
        for (int i = first; i < last; i++) {
            int unit = runs.take(all[i].units());
            if (unit < 0) {
                break;
            }
            moved.add(new Place(all[i].record, unit, all[i].mesh));
        }
        boolean fits = moved.size() == last - first;
        for (int i = 0; i < moved.size(); i++) {
            if (fits) {
                gpu.move(all[first + i], moved.get(i));
                takeAway(all[first + i]);
                add(moved.get(i));
                moves++;
            } else {
                runs.giveBack(moved.get(i).unit, moved.get(i).units());
            }
        }
        for (int[] gap : gaps) {
            runs.giveBack(gap[0], gap[1]);
        }
        if (!fits) {
            return -1;
        }
        runs.takeAt(start, units);
        return start;
    }

    private static int endOf(Place[] all, int i) {
        return i < 0 ? 0 : all[i].unit + all[i].units();
    }

    /** The meshes to try again now that there is room, the nearest first; none when there is no more than before. */
    long[] retry(LongToDoubleFunction distance) {
        if (!roomFreed || waiting.isEmpty()) {
            roomFreed = false;
            return LongArrays.EMPTY_ARRAY;
        }
        roomFreed = false;
        long[] keys = waiting.toLongArray();
        LongArrays.quickSort(keys, (a, b) -> Double.compare(distance.applyAsDouble(a), distance.applyAsDouble(b)));
        waiting.clear();
        return keys;
    }

    /** No node has a mesh any more; the buffers keep their size. */
    void clear() {
        places.clear();
        byUnit.clear();
        runs.clear();
        freeRecords.clear();
        waiting.clear();
        recordHigh = 0;
        roomFreed = false;
    }
}
