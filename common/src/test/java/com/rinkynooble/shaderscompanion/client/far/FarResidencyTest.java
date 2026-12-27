package com.rinkynooble.shaderscompanion.client.far;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.rinkynooble.shaderscompanion.far.CapturedSection;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.DataLayer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The meshes the render thread is sent for a small stored land, with room for all of them and for half. */
class FarResidencyTest {
    /** The land is 8 x 8 nodes around the origin, all drawn at level 0. */
    private static final int HALF = 4;

    @TempDir
    Path folder;
    /** What the render thread holds. */
    private final Map<Long, NodeMesh> held = new HashMap<>();

    private static FarCamera camera(double x, long room) {
        return new FarCamera(x, 80, 0, 1000, 256, 1, false, 0, room);
    }

    private static long key(int x, int z) {
        return Node.key(0, x, 2, z);
    }

    /** Lets the worker and the mesher finish, and takes what they sent. */
    private void settle(FarResidency residency) throws InterruptedException {
        for (int i = 0; i < 10_000; i++) {
            residency.pump(System.nanoTime());
            if (residency.status().contains("(0 waiting for a mesh, 0 at the mesher)")) {
                break;
            }
            Thread.sleep(1);
        }
        assertTrue(residency.status().contains("(0 waiting for a mesh, 0 at the mesher)"), residency.status());
        Object item;
        while ((item = residency.outbox.poll()) != null) {
            if (item instanceof NodeMesh mesh) {
                held.put(mesh.key, mesh);
            } else {
                held.remove(((FarResidency.Drop) item).key());
            }
        }
    }

    private long units() {
        return held.values().stream().mapToLong(NodeMesh::units).sum();
    }

    @Test
    void withTooLittleRoomTheNearestNodesAreKept() throws Exception {
        TestStore store = new TestStore(folder);
        for (int x = -2 * HALF; x < 2 * HALF; x++) {
            for (int z = -2 * HALF; z < 2 * HALF; z++) {
                store.ingest(TestStore.section(x, 4, z, Blocks.STONE, x * 31L + z), TestStore.section(x, 5, z, null, 0));
            }
        }
        FarResidency residency = new FarResidency(store.nodes, new FarMesher(), () -> {
        });
        residency.camera(camera(0, 1 << 20));
        settle(residency);
        assertEquals(4 * HALF * HALF, held.size());

        long room = units() / 2;
        residency.camera(camera(0, room));
        settle(residency);
        // As many as fit in the seven eighths that are used, but for less than one more mesh. (How many that are says little:
        // the nodes around the chunk terrain's edge hold their caves too, and are several times as large as the others)
        long largest = held.values().stream().mapToLong(NodeMesh::units).max().orElse(0);
        assertTrue(units() <= room && units() + largest > room * 7 / 8, held.size() + " nodes, " + units() + " of " + room + " units");
        assertTrue(held.containsKey(key(0, 0)) && held.containsKey(key(-1, -1)) && held.containsKey(key(1, 0)));
        assertFalse(held.containsKey(key(-HALF, -HALF)));

        // Building beside the camera doesn't cost the node its place
        for (int change = 0; change < 5; change++) {
            store.ingest(TestStore.section(0, 4, 0, Blocks.STONE, 1000 + change));
            settle(residency);
            assertTrue(held.containsKey(key(0, 0)) && units() <= room);
        }

        // And the room goes where the camera goes
        residency.camera(camera(120, room));
        settle(residency);
        assertTrue(held.containsKey(key(3, 0)) && held.containsKey(key(3, -1)) && units() <= room);
        assertFalse(held.containsKey(key(-HALF, 0)));
        residency.close();
        store.nodes.close();
    }

    /** Rock with tunnels and halls, some of them lit: dark air that opens, or stops doing so, where its neighbours change. */
    private static CapturedSection caves(int x, int y, int z, Random random) {
        BlockState[] palette = {Blocks.STONE.defaultBlockState(), Blocks.AIR.defaultBlockState()};
        short[] indices = new short[4096];
        DataLayer sky = new DataLayer();
        for (int hall = 0; hall < 5; hall++) {
            int[] from = {random.nextInt(16), random.nextInt(16), random.nextInt(16)};
            int[] size = {1 + random.nextInt(4), 1 + random.nextInt(4), 1 + random.nextInt(4)};
            size[random.nextInt(3)] = 16;
            int light = hall == 0 && random.nextInt(4) == 0 ? 15 : 0;
            for (int i = 0; i < 4096; i++) {
                int[] at = {i & 15, i >> 8, i >> 4 & 15};
                if (at[0] >= from[0] && at[0] < from[0] + size[0] && at[1] >= from[1] && at[1] < from[1] + size[1] && at[2] >= from[2] && at[2] < from[2] + size[2]) {
                    indices[i] = 1;
                    sky.set(at[0], at[1], at[2], light);
                }
            }
        }
        return new CapturedSection(1, x, y, z, null, palette, indices, TestStore.section(0, 0, 0, null, 0).biomes, null, sky, null, 0, false);
    }

    private static NodeMesh anew(TestStore store, long key) throws Exception {
        MeshJob job = MeshJob.make(store.nodes, key, 1, other -> 0, new NodeOutlines(1 << 20), new RoofedSpace(store.nodes), new FarMesher.Pool());
        return job == MeshJob.ABSENT || job == MeshJob.EMPTY ? NodeMesh.empty(key, 1) : new NodeMesher(new NodeOutlines(1 << 20), new ArrayDeque<>()).mesh(job);
    }

    /** The mesh held of a node is the one that would be made of it now (but for its caves). */
    private void assertCurrent(TestStore store, long key, String what) throws Exception {
        NodeMesh anew = anew(store, key);
        NodeMesh mesh = held.getOrDefault(key, NodeMesh.empty(key, 1));
        assertArrayEquals(anew.rangeCount, mesh.rangeCount, what);
        int ints = 2 * Arrays.stream(anew.rangeCount).sum();
        assertArrayEquals(Arrays.copyOf(anew.quads, ints), Arrays.copyOf(mesh.quads, ints), what);
    }

    /** After every change, the meshes held are those that would be made anew: a node whose opened dark air leads to the change was meshed again, however far round a corner. */
    @Test
    void everyMeshFollowsWhatItDependsOn() throws Exception {
        TestStore store = new TestStore(folder);
        FarResidency residency = new FarResidency(store.nodes, new FarMesher(), () -> {
        });
        residency.camera(camera(0, 1 << 20));
        Random random = new Random(7);
        int opened = 0;
        for (int change = 0; change < 60; change++) {
            store.ingest(caves(random.nextInt(6) - 3, 4 + random.nextInt(4), random.nextInt(6) - 3, random));
            settle(residency);
            for (int node = 0; node < 4 * 2 * 4; node++) {
                long key = Node.key(0, node % 4 - 2, 2 + node / 16, node / 4 % 4 - 2);
                assertCurrent(store, key, "change " + change + ", node " + node);
                opened += held.containsKey(key) && held.get(key).opened ? 1 : 0;
            }
        }
        assertTrue(opened > 100, opened + " times opened dark air");
        residency.close();
        store.nodes.close();
    }

    /** A section of rock, on its way a dark tunnel along z at its highest x, or a spot of daylight at its lowest. */
    private static CapturedSection rock(int x, int z, int tunnelFrom, int tunnelTo, boolean daylight) {
        BlockState[] palette = {Blocks.STONE.defaultBlockState(), Blocks.AIR.defaultBlockState()};
        short[] indices = new short[4096];
        DataLayer sky = new DataLayer();
        for (int along = tunnelFrom; along < tunnelTo; along++) {
            indices[15 + 16 * along + 256 * 6] = 1;
        }
        if (daylight) {
            indices[16 * 3 + 256 * 6] = 1;
            sky.set(0, 6, 3, 15);
        }
        return new CapturedSection(1, x, 4, z, null, palette, indices, TestStore.section(0, 0, 0, null, 0).biomes, null, sky, null, 0, false);
    }

    /** Rock with a dark tunnel from z -6 to 5 along the side of the nodes to the east, seen from afar, so that no node has its caves. */
    private FarResidency tunnel(TestStore store, FarCamera camera) throws InterruptedException {
        for (int x = -2; x < 2; x++) {
            for (int z = -2; z < 2; z++) {
                store.ingest(rock(x, z, x == -1 && z == -1 ? 10 : 0, x == -1 ? z == 0 ? 6 : z == -1 ? 16 : 0 : 0, false));
            }
        }
        FarResidency residency = new FarResidency(store.nodes, new FarMesher(), () -> {
        });
        residency.camera(camera);
        settle(residency);
        return residency;
    }

    /** Daylight falls into a tunnel out of one node: the node the tunnel leads to, which only shares an edge with that one, is drawn open too. */
    @Test
    void whatAChangeOpensReachesTheNodesBehind() throws Exception {
        SkyRepair.off = true;
        try {
            TestStore store = new TestStore(folder);
            FarResidency residency = tunnel(store, camera(200, 1 << 20));
            long behind = key(-1, -1);
            int before = held.containsKey(behind) ? held.get(behind).quadCount : 0;
            store.ingest(rock(0, 0, 0, 0, true));
            settle(residency);
            assertTrue(held.containsKey(behind) && held.get(behind).quadCount > before, "the tunnel's walls behind the corner");
            assertCurrent(store, behind, "behind the corner");
            residency.close();
            store.nodes.close();
        } finally {
            SkyRepair.off = false;
        }
    }

    /** The same while only the node behind is in sight, and the others come into it later. */
    @Test
    void whatAChangeOpenedOutOfSightIsSeenLater() throws Exception {
        SkyRepair.off = true;
        try {
            TestStore store = new TestStore(folder);
            // Far enough to the north that the nodes south of z 0 are out of range, for entering and for staying
            FarCamera north = new FarCamera(-16, 80, -300, 1000, 256, 1, false, 0, 1 << 20);
            FarResidency residency = tunnel(store, north);
            assertFalse(held.containsKey(key(0, 0)) || held.containsKey(key(-1, 0)));
            long behind = key(-1, -1);
            store.ingest(rock(0, 0, 0, 0, true));
            settle(residency);
            residency.camera(new FarCamera(-16, 80, -200, 1000, 256, 1, false, 0, 1 << 20));
            settle(residency);
            assertCurrent(store, behind, "behind the corner");
            assertTrue(held.get(behind).opened);
            residency.close();
            store.nodes.close();
        } finally {
            SkyRepair.off = false;
        }
    }
}
