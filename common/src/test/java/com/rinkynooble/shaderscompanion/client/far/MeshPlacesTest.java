package com.rinkynooble.shaderscompanion.client.far;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import java.util.Arrays;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** Which record and which part of the geometry buffer each mesh gets, against buffers that are only arrays. */
class MeshPlacesTest {
    /** The GPU's side: what lies in each unit of the geometry buffer and in each record. */
    static final class Memory implements MeshPlaces.Gpu {
        /** Per unit the version of the mesh that was written there last, which no two meshes share. */
        long[] geometry;
        /** The geometry buffer can grow up to here. */
        final int mostUnits;
        MeshPlaces.Place[] records;
        final int mostRecords;
        /** The GPU is behind: nothing can be written. */
        boolean behind;
        /** Records and meshes reserved and not written yet. */
        private int reservedRecords;
        private NodeMesh reservedMesh;

        Memory(int units, int mostUnits, int records, int mostRecords) {
            geometry = new long[units];
            this.mostUnits = mostUnits;
            this.records = new MeshPlaces.Place[records];
            this.mostRecords = mostRecords;
        }

        @Override
        public boolean reserve(int records, NodeMesh mesh) {
            reservedRecords = behind ? 0 : records;
            reservedMesh = behind ? null : mesh;
            return !behind;
        }

        private void writeRecord(int record, MeshPlaces.Place place) {
            assertTrue(reservedRecords-- > 0, "more records than were reserved");
            records[record] = place;
        }

        @Override
        public int growGeometry() {
            if (geometry.length == mostUnits) {
                return 0;
            }
            geometry = Arrays.copyOf(geometry, Math.min(mostUnits, geometry.length * 2));
            return geometry.length;
        }

        @Override
        public boolean growRecords(int capacity) {
            if (capacity > mostRecords) {
                return false;
            }
            records = Arrays.copyOf(records, capacity);
            return true;
        }

        @Override
        public void upload(MeshPlaces.Place place, NodeMesh mesh) {
            assertEquals(reservedMesh, mesh);
            reservedMesh = null;
            assertTrue(place.mesh().stubbed());
            Arrays.fill(geometry, place.unit(), place.unit() + place.units(), mesh.version);
            writeRecord(place.record(), place);
        }

        @Override
        public void move(MeshPlaces.Place from, MeshPlaces.Place to) {
            assertTrue(from.unit() + from.units() <= to.unit() || to.unit() + to.units() <= from.unit(), "a copy onto itself");
            System.arraycopy(geometry, from.unit(), geometry, to.unit(), from.units());
            assertEquals(from.record(), to.record());
            writeRecord(to.record(), to);
        }

        @Override
        public void clear(int record) {
            assertNotNull(records[record]);
            writeRecord(record, null);
        }

        /** What is drawn is what the meshes are: each record's run holds its mesh. Returns how many there are. */
        int assertWhole(int recordHigh) {
            int meshes = 0;
            for (int record = 0; record < records.length; record++) {
                MeshPlaces.Place place = records[record];
                if (place == null) {
                    continue;
                }
                assertTrue(record < recordHigh);
                assertEquals(record, place.record());
                for (int unit = place.unit(); unit < place.unit() + place.units(); unit++) {
                    assertEquals(place.mesh().version, geometry[unit], "unit " + unit + " of " + place);
                }
                meshes++;
            }
            return meshes;
        }
    }

    private static long versions;

    /** A mesh that takes this many units. */
    static NodeMesh mesh(long key, int units) {
        return new NodeMesh(key, ++versions, new int[0], units * 32, new int[NodeMesh.RANGES], new int[NodeMesh.RANGES], new int[NodeMesh.RANGES],
                new int[NodeMesh.CAVES], new int[0], new int[6], false, 0, 0);
    }

    private static int size(Random random) {
        return 1 + random.nextInt(random.nextInt(12) == 0 ? 800 : 40);
    }

    /** Thousands of meshes that come, change and go: none is overwritten, and as long as enough units are free every one has its place. */
    @Test
    void everyMeshIsWhole() {
        Random random = new Random(40);
        Memory memory = new Memory(1000, 16_000, 64, 4096);
        MeshPlaces places = new MeshPlaces(1000, 64);
        Long2ObjectLinkedOpenHashMap<NodeMesh> meshes = new Long2ObjectLinkedOpenHashMap<>();
        int units = 0;
        for (int step = 0; step < 30_000; step++) {
            NodeMesh mesh = mesh(random.nextInt(4000), size(random));
            NodeMesh old = meshes.get(mesh.key);
            units += mesh.units() - (old == null ? 0 : old.units());
            // Seven eighths of it are used at most, as MeshRoom sees to
            while (units > 14_000 || !meshes.isEmpty() && random.nextInt(4) == 0) {
                NodeMesh gone = meshes.removeFirst();
                assertEquals(MeshPlaces.Result.DONE, places.remove(gone.key, memory));
                units -= gone.key == mesh.key ? 0 : gone.units();
            }
            assertEquals(MeshPlaces.Result.DONE, places.put(mesh, memory), "step " + step + ": " + units + " units with its " + mesh.units());
            meshes.putAndMoveToLast(mesh.key, mesh);
            assertEquals(units, places.unitsUsed());
            if (step % 50 == 0) {
                assertEquals(meshes.size(), memory.assertWhole(places.recordHigh()));
                assertEquals(meshes.size(), places.size());
                for (NodeMesh held : meshes.values()) {
                    assertEquals(held.version, places.of(held.key).mesh().version);
                }
            }
        }
        assertEquals(16_000, memory.geometry.length);
        assertTrue(places.moves() > 100, "some had to give way, not " + places.moves());
    }

    @Test
    void aMeshWithoutRoomWaitsAndComesBackTheNearestFirst() {
        Memory memory = new Memory(100, 100, 64, 64);
        MeshPlaces places = new MeshPlaces(100, 64);
        assertEquals(MeshPlaces.Result.DONE, places.put(mesh(1, 90), memory));
        assertEquals(MeshPlaces.Result.WAITS, places.put(mesh(2, 20), memory));
        assertEquals(MeshPlaces.Result.WAITS, places.put(mesh(3, 20), memory));
        // Its new mesh is too large even in place of its old one, which goes
        assertEquals(MeshPlaces.Result.DONE, places.put(mesh(4, 10), memory));
        assertEquals(MeshPlaces.Result.WAITS, places.put(mesh(4, 11), memory));
        assertNull(places.of(4));
        assertEquals(1, memory.assertWhole(places.recordHigh()));
        assertEquals(3, places.waiting());
        assertArrayEquals(new long[]{4, 3, 2}, places.retry(key -> 10 - key));
        assertEquals(0, places.waiting());
        assertEquals(MeshPlaces.Result.WAITS, places.put(mesh(3, 20), memory));
        assertEquals(0, places.retry(key -> key).length, "no more room than before");
        assertEquals(MeshPlaces.Result.DONE, places.remove(1, memory));
        assertArrayEquals(new long[]{3}, places.retry(key -> key));
        assertEquals(MeshPlaces.Result.DONE, places.put(mesh(3, 20), memory));
        assertEquals(0, places.waiting());
    }

    /** With the GPU behind nothing changes, whatever the mesh would have taken. */
    @Test
    void whileTheGpuIsBehindNothingChanges() {
        Memory memory = new Memory(100, 100, 2, 2);
        MeshPlaces places = new MeshPlaces(100, 2);
        places.put(mesh(1, 40), memory);
        places.put(mesh(2, 40), memory);
        memory.behind = true;
        assertEquals(MeshPlaces.Result.LATER, places.put(mesh(1, 10), memory));
        assertEquals(MeshPlaces.Result.LATER, places.put(mesh(1, 50), memory));
        assertEquals(MeshPlaces.Result.LATER, places.remove(2, memory));
        assertEquals(MeshPlaces.Result.DONE, places.remove(7, memory), "nothing to do for one that has no mesh");
        assertEquals(80, places.unitsUsed());
        assertEquals(2, memory.assertWhole(places.recordHigh()));
        memory.behind = false;
        // No third record: the graphics card has no memory for more
        assertEquals(MeshPlaces.Result.WAITS, places.put(mesh(3, 10), memory));
        assertEquals(80, places.unitsUsed());
        assertEquals(MeshPlaces.Result.DONE, places.remove(2, memory));
        assertEquals(MeshPlaces.Result.DONE, places.put(mesh(3, 10), memory));
        assertFalse(places.recordHigh() > 2);
        places.clear();
        assertEquals(0, places.unitsUsed() + places.size() + places.recordHigh());
        assertEquals(MeshPlaces.Result.DONE, places.put(mesh(5, 100), memory));
    }
}
