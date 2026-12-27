package com.rinkynooble.shaderscompanion.client.far;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayDeque;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The mesher's jobs as the store gives them: the same mesh from a node in memory and from its stored form. */
class MeshJobTest {
    @TempDir
    Path folder;

    private static MeshJob job(TestStore store, int x, int y, int z) {
        return MeshJob.make(store.nodes, Node.key(0, x, y, z), 1, key -> 0, new NodeOutlines(1 << 20), new RoofedSpace(store.nodes), new FarMesher.Pool());
    }

    private static NodeMesh mesh(MeshJob job) throws Exception {
        return new NodeMesher(new NodeOutlines(1 << 20), new ArrayDeque<>()).mesh(job);
    }

    @Test
    void aStoredNodeMeshesAsItDidInMemory() throws Exception {
        TestStore store = new TestStore(folder);
        // The node 0 2 0 (blocks 64 to 96), its neighbour to the east, and open air over half of it
        store.ingest(TestStore.section(0, 4, 0, Blocks.STONE, 1), TestStore.section(1, 4, 0, Blocks.DIRT, 2), TestStore.section(0, 5, 0, null, 0),
                TestStore.section(2, 4, 0, Blocks.STONE, 3), TestStore.section(2, 5, 0, null, 0));
        MeshJob inMemory = job(store, 0, 2, 0);
        assertNotNull(inMemory.state);
        NodeMesh before = mesh(inMemory);
        assertTrue(before.quadCount > 10);
        store.reopen();
        MeshJob stored = job(store, 0, 2, 0);
        assertNull(stored.state);
        assertNotNull(stored.blob);
        NodeMesh after = mesh(stored);
        assertArrayEquals(before.quads, after.quads);
        assertArrayEquals(before.palette, after.palette);
        store.nodes.close();
    }

    @Test
    void theWorldsTopIsSkyItsBottomAndWhatIsNotStoredUnknown() {
        TestStore store = new TestStore(folder);
        store.ingest(TestStore.section(0, 18, 0, Blocks.STONE, 1), TestStore.section(0, -4, 0, Blocks.STONE, 2));
        assertSame(NodeOutline.SKY, job(store, 0, 9, 0).neighbours[MeshJob.beside(1)]);
        MeshJob bottom = job(store, 0, -2, 0);
        assertSame(NodeOutline.UNKNOWN, bottom.neighbours[MeshJob.beside(0)]);
        assertSame(NodeOutline.UNKNOWN, bottom.neighbours[MeshJob.beside(5)]);
        assertSame(MeshJob.ABSENT, job(store, 7, 2, 7));
        store.nodes.close();
    }
}
