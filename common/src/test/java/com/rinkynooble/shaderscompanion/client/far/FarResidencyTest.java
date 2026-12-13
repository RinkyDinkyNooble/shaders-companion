package com.rinkynooble.shaderscompanion.client.far;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.world.level.block.Blocks;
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
}
