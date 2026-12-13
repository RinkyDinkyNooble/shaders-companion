package com.rinkynooble.shaderscompanion.client.far;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** The geometry buffer's room at the cap: it goes to the nearest nodes, and building beside the camera never costs one its place. */
class MeshRoomTest {
    private static final class Node extends MeshRoom.Claim {
        final double place;
        final int size;
        final long key;

        Node(double place, int size, long key) {
            this.place = place;
            this.size = size;
            this.key = key;
        }
    }

    /** The residency, its room and the buffer: what is meshed, nearest first, and what the buffer then holds. */
    private static final class World {
        final List<Node> nodes = new ArrayList<>();
        final MeshRoom<Node> room = new MeshRoom<>();
        final MeshPlaces places;
        final MeshPlacesTest.Memory memory;
        final Deque<Node> queue = new ArrayDeque<>();
        final int limit;
        int refused;

        World(Random random, int count, double tooMuch) {
            long total = 0;
            for (int i = 0; i < count; i++) {
                // Most nodes hold some hills, a few a whole town
                int size = random.nextInt(20) == 0 ? 200 + random.nextInt(800) : 4 + random.nextInt(80);
                nodes.add(new Node(random.nextDouble() * 4000, size, i));
                total += size;
            }
            int units = (int) (total / tooMuch);
            memory = new MeshPlacesTest.Memory(units, units, 8192, 8192);
            places = new MeshPlaces(units, 8192);
            limit = units / 8 * 7;
        }

        void cameraAt(double place) {
            for (Node node : nodes) {
                node.distance = Math.abs(node.place - place);
            }
            room.moved(nodes, limit, 32, this::letGo, queue::add);
            List<Node> order = new ArrayList<>(queue);
            order.sort(Comparator.comparingDouble(node -> node.distance));
            queue.clear();
            queue.addAll(order);
        }

        void meshAll() {
            while (!queue.isEmpty()) {
                meshed(queue.poll(), 0);
            }
        }

        /** A node's mesh is ready, of its size and a bit more or less. */
        void meshed(Node node, int change) {
            int units = Math.max(1, node.size + change);
            if (!room.take(node, units, this::letGo)) {
                letGo(node);
                return;
            }
            refused += places.put(MeshPlacesTest.mesh(node.key, units), memory) == MeshPlaces.Result.DONE ? 0 : 1;
        }

        void letGo(Node node) {
            places.remove(node.key, memory);
        }

        boolean drawn(Node node) {
            return places.of(node.key) != null;
        }

        /** No node without its mesh is nearer than one with it, but for those that wouldn't fit even without all farther ones. */
        void assertNearestHaveRoom(double margin) {
            List<Node> order = new ArrayList<>(nodes);
            order.sort(Comparator.comparingDouble(node -> node.distance));
            double farthest = order.stream().filter(n -> n.held).mapToDouble(n -> n.distance).max().orElse(0);
            long nearer = 0;
            for (Node node : order) {
                assertEquals(node.held, drawn(node));
                if (node.held) {
                    nearer += node.units;
                } else if (nearer + node.units <= limit) {
                    assertTrue(node.distance > farthest - margin, "left out at " + node.distance + ", others reach to " + farthest);
                }
            }
            assertTrue(room.used() <= limit);
        }
    }

    @Test
    void theNearestNodesKeepTheirPlaceWhileTheyAreBuiltOn() {
        Random random = new Random(31);
        World world = new World(random, 6000, 1.2);
        world.queue.addAll(world.nodes);
        world.cameraAt(2000);
        world.meshAll();
        world.assertNearestHaveRoom(0);
        assertTrue(world.room.leftOut() > 300, "it doesn't all fit");
        List<Node> nearest = new ArrayList<>(world.nodes);
        nearest.sort(Comparator.comparingDouble(node -> node.distance));
        for (int i = 0; i < 5000; i++) {
            world.meshed(nearest.get(random.nextInt(200)), random.nextInt(9) - 4);
            for (Node node : nearest.subList(0, 200)) {
                assertTrue(world.drawn(node), "a hole beside the camera after " + i + " changes");
            }
        }
        assertEquals(0, world.refused);
    }

    /** A flight back and forth: what was left out comes back when it is near again, and the buffer always has the run. */
    @Test
    void theRoomFollowsTheCamera() {
        Random random = new Random(32);
        World world = new World(random, 5000, 1.5);
        world.queue.addAll(world.nodes);
        for (int step = 0; step < 160; step++) {
            world.cameraAt(2000 + 1500 * Math.sin(step / 25.0));
            world.meshAll();
            world.assertNearestHaveRoom(32 + 1);
        }
        assertEquals(0, world.refused);
    }

    /** The least farGpuMb, 32 MB, with more land than fits and towns that take a hundredth of it each: no mesh finds the buffer in pieces. */
    @Test
    void aSmallBufferHasNoHolesNearTheCamera() {
        for (int seed = 0; seed < 4; seed++) {
            Random random = new Random(seed);
            World world = new World(random, (int) (1.5 * (32 << 20) / GeometryRuns.UNIT_BYTES / 60), 1.5);
            world.queue.addAll(world.nodes);
            for (int step = 0; step < 400; step++) {
                double camera = 2000 + 1500 * Math.sin(step / 40.0);
                world.cameraAt(camera);
                world.meshAll();
                List<Node> near = world.nodes.stream().filter(node -> node.distance < 100).toList();
                for (int built = 0; built < 5; built++) {
                    world.meshed(near.get(random.nextInt(near.size())), random.nextInt(60) - 30);
                }
                assertTrue(near.stream().allMatch(world::drawn), "holes at step " + step);
            }
            assertEquals(0, world.refused);
            world.memory.assertWhole(world.places.recordHigh());
        }
    }

    /** Where all fits, all have their room, and less room lets the farthest go at once. */
    @Test
    void aSmallerLimitLetsTheFarthestGo() {
        Random random = new Random(33);
        World world = new World(random, 1000, 0.5);
        world.queue.addAll(world.nodes);
        world.cameraAt(0);
        world.meshAll();
        assertEquals(0, world.room.leftOut());
        long half = world.room.used() / 2;
        world.room.moved(world.nodes, half, 32, world::letGo, world.queue::add);
        assertTrue(world.room.used() <= half && world.room.used() > half - 1000);
        double farthest = world.nodes.stream().filter(node -> node.held).mapToDouble(node -> node.distance).max().orElseThrow();
        assertFalse(world.nodes.stream().anyMatch(node -> !node.held && node.distance < farthest));
    }
}
