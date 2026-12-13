package com.rinkynooble.shaderscompanion.client.far;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.rinkynooble.shaderscompanion.far.CapturedSection;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A cache of a few nodes: every change leaves memory and comes back, with its parents, in any order. */
class SmallCacheTest {
    private static final Block[] BLOCKS = {Blocks.STONE, Blocks.DIRT, Blocks.GRANITE, Blocks.SAND, null};

    @TempDir
    Path folder;

    private final Random random = new Random(11);
    private final Map<Long, CapturedSection> last = new HashMap<>();

    private void change(TestStore store, int count) {
        for (int i = 0; i < count; i++) {
            int x = random.nextInt(12) - 6;
            int y = random.nextInt(8) - 2;
            int z = random.nextInt(12) - 6;
            CapturedSection section = TestStore.section(x, y, z, BLOCKS[random.nextInt(BLOCKS.length)], random.nextInt(4));
            last.put(Node.key(0, x, y, z), section);
            store.ingest(section);
            store.nodes.trim(store.now);
            // What the store asks to have copied again, since a voxel next to it opened
            Long again;
            while ((again = store.nodes.recaptures.poll()) != null) {
                store.ingest(last.get(Node.key(0, SectionPos.x(again), SectionPos.y(again), SectionPos.z(again))));
            }
        }
    }

    /** Where eight voxels are one, the voxel above them is too, whatever lies around: no change got lost on its way up. */
    private static void assertChangesArrived(TestStore store) {
        for (int level = 1; level < Node.LEVELS; level++) {
            int size = Node.SIZE << level;
            for (int x = Math.floorDiv(-96, size); x <= Math.floorDiv(95, size); x++) {
                for (int y = Math.floorDiv(-32, size); y <= Math.floorDiv(95, size); y++) {
                    for (int z = Math.floorDiv(-96, size); z <= Math.floorDiv(95, size); z++) {
                        for (int octant = 0; octant < 8; octant++) {
                            assertArrived(store, Node.key(level, x, y, z), octant);
                        }
                    }
                }
            }
        }
    }

    private static void assertArrived(TestStore store, long key, int octant) {
        long childKey = Node.childKey(key, octant);
        Node child = store.nodes.read(Node.keyLevel(childKey), Node.keyX(childKey), Node.keyY(childKey), Node.keyZ(childKey));
        if (child == null) {
            return;
        }
        Node node = store.nodes.read(Node.keyLevel(key), Node.keyX(key), Node.keyY(key), Node.keyZ(key));
        assertNotNull(node);
        for (int i = 0; i < 4096; i++) {
            int x = i & 15;
            int y = i >> 8;
            int z = i >> 4 & 15;
            int id = child.state(Node.index(2 * x, 2 * y, 2 * z));
            boolean one = id != StateIds.UNKNOWN;
            for (int c = 1; c < 8 && one; c++) {
                one = child.state(Node.index(2 * x + (c & 1), 2 * y + (c >> 1 & 1), 2 * z + (c >> 2))) == id;
            }
            if (one) {
                int at = Node.index((octant & 1) * 16 + x, (octant >> 1 & 1) * 16 + y, (octant >> 2) * 16 + z);
                if (node.state(at) != id) {
                    assertEquals(id, node.state(at), "level " + node.level + " node " + node.x + " " + node.y + " " + node.z + " voxel " + at);
                }
            }
        }
    }

    @Test
    void nothingIsLostBetweenMemoryAndDisk() {
        TestStore store = new TestStore(folder);
        for (int session = 0; session < 3; session++) {
            store.nodes.setCacheMb(1);
            for (int round = 0; round < 12; round++) {
                change(store, 60);
                store.pass(random.nextInt(8));
                assertTrue(store.nodes.cachedNodes() < 200, "nodes in memory " + store.nodes.cachedNodes());
            }
            store.reopen();
            store.assertStored(last.values().toArray(new CapturedSection[0]));
            assertEquals(last.size(), store.nodes.sectionsStored);
            assertChangesArrived(store);
        }
        assertTrue(store.chat.isEmpty());
    }
}
