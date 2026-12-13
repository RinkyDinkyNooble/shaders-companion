package com.rinkynooble.shaderscompanion.client.far;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** The mesher's quads against the faces found voxel by voxel: every one drawn once, with the right block, biome and light, and no other. */
class FarMesherTest {
    // States, with their classes
    private static final int STONE = 2;
    private static final int WATER = 3;
    private static final int KELP = 4;
    private static final int LEAVES = 5;
    private static final int GLASS = 6;
    private static final int DIRT = 7;
    private static final int GRASS_BLOCK = 8;
    private static final int GRASS = 9;
    private static final byte[] CLASSES = {FarMesher.UNKNOWN, FarMesher.AIR, FarMesher.SOLID, FarMesher.WATER | FarMesher.TINTED | FarMesher.TRANSLUCENT,
            FarMesher.WATER | FarMesher.TINTED | FarMesher.TRANSLUCENT, FarMesher.SHEER | FarMesher.TINTED, FarMesher.SHEER | FarMesher.TRANSLUCENT, FarMesher.SOLID,
            FarMesher.SOLID | FarMesher.TINTED, FarMesher.AIR | FarMesher.PLANT};
    private static final int N = Node.SIZE;

    /** A node and the six around it, as full arrays. */
    private static final class Place {
        final int level;
        final int nodeY;
        final int buildHeight;
        final boolean fill;
        final int[][] states = new int[7][Node.VOXELS];
        final byte[][] lights = new byte[7][Node.VOXELS];
        final short[] biomes = new short[Node.BIOME_CELLS];

        Place(int level, int nodeY, int buildHeight, boolean fill) {
            this.level = level;
            this.nodeY = nodeY;
            this.buildHeight = buildHeight;
            this.fill = fill;
            for (byte[] light : lights) {
                Arrays.fill(light, (byte) 0xF0);
            }
            for (int[] state : states) {
                Arrays.fill(state, StateIds.AIR);
            }
        }

        /** Which of the seven nodes a voxel up to one outside the middle one lies in: 6 the middle, else the side. */
        int node(int x, int y, int z) {
            return y < 0 ? 0 : y >= N ? 1 : z < 0 ? 2 : z >= N ? 3 : x < 0 ? 4 : x >= N ? 5 : 6;
        }

        /** Whether a voxel lies above the build height. */
        boolean above(int y) {
            return (long) (nodeY * N + y) << level >= buildHeight;
        }

        int state(int x, int y, int z) {
            int id = states[node(x, y, z)][Node.index(x & 31, y & 31, z & 31)];
            return id == StateIds.UNKNOWN && above(y) ? StateIds.AIR : id;
        }

        int light(int x, int y, int z) {
            int node = node(x, y, z);
            int i = Node.index(x & 31, y & 31, z & 31);
            return states[node][i] == StateIds.UNKNOWN && above(y) ? 0xF0 : lights[node][i] & 0xFF;
        }

        /** A voxel's class as the world is stored (dark air filled). */
        int stored(int x, int y, int z) {
            int c = CLASSES[state(x, y, z)] & 7;
            return fill && c == FarMesher.AIR && light(x, y, z) < 16 ? FarMesher.FILL : c;
        }

        MeshJob job() {
            MeshJob job = new MeshJob(Node.key(level, 3, nodeY, -5), 1);
            job.state = states[6].clone();
            job.light = lights[6].clone();
            job.biome = biomes.clone();
            job.classes = CLASSES;
            job.classCount = CLASSES.length;
            job.waterId = WATER;
            job.stoneId = STONE;
            job.fill = fill;
            job.buildHeight = buildHeight;
            for (int d = 0; d < 6; d++) {
                int y = nodeY + FarMesher.STEP_Y[d];
                job.neighbours[d] = FarMesher.layer(states[d], lights[d], FarMesher.OPPOSITE[d], FarMesher.skyRow(level, y, buildHeight), CLASSES, CLASSES.length, fill);
            }
            return job;
        }

        /** Dark air the mesher opens again: beside unknown or too bright air at a side, and 14 blocks on from there. */
        boolean[] opened() {
            int[] distance = new int[Node.VOXELS];
            if (!fill) {
                return new boolean[Node.VOXELS];
            }
            int reach = Math.max(1, (int) Math.ceil(14.0 / (1 << level)));
            for (int step = 1; step <= reach; step++) {
                for (int i = 0; i < Node.VOXELS; i++) {
                    int x = i & 31;
                    int z = i >> 5 & 31;
                    int y = i >> 10;
                    if (stored(x, y, z) != FarMesher.FILL || distance[i] != 0) {
                        continue;
                    }
                    for (int d = 0; d < 6 && distance[i] == 0; d++) {
                        int nx = x + FarMesher.STEP_X[d];
                        int ny = y + FarMesher.STEP_Y[d];
                        int nz = z + FarMesher.STEP_Z[d];
                        if (step == 1) {
                            int c = stored(nx, ny, nz);
                            if (d >= 2 && (c == FarMesher.UNKNOWN || c == FarMesher.AIR && light(nx, ny, nz) >> 4 >= 2 << level)) {
                                distance[i] = 1;
                            }
                        } else if (node(nx, ny, nz) == 6 && distance[Node.index(nx, ny, nz)] == step - 1) {
                            distance[i] = step;
                        }
                    }
                }
            }
            boolean[] out = new boolean[Node.VOXELS];
            for (int i = 0; i < out.length; i++) {
                out[i] = distance[i] > 0;
            }
            return out;
        }
    }

    /** A face's place: its voxel, its direction and whether it looks into the voxel. */
    private static int face(int x, int y, int z, int d, boolean inside) {
        return Node.index(x, y, z) | d << 15 | (inside ? 1 << 18 : 0);
    }

    /** What a face shows: state, biome, light of the voxel in front, and whether a plant stands on it. */
    private static long shows(int state, int biome, int light, boolean planted) {
        return state | (long) biome << 20 | (long) light << 32 | (planted ? 1L << 40 : 0);
    }

    private static Map<Integer, Long> expected(Place p, boolean[] opened) {
        Map<Integer, Long> faces = new HashMap<>();
        for (int i = 0; i < Node.VOXELS; i++) {
            int x = i & 31;
            int z = i >> 5 & 31;
            int y = i >> 10;
            int self = opened[i] ? FarMesher.AIR : p.stored(x, y, z);
            for (int d = 0; d < 6; d++) {
                int nx = x + FarMesher.STEP_X[d];
                int ny = y + FarMesher.STEP_Y[d];
                int nz = z + FarMesher.STEP_Z[d];
                boolean within = p.node(nx, ny, nz) == 6;
                int front = within && opened[Node.index(nx, ny, nz)] ? FarMesher.AIR : p.stored(nx, ny, nz);
                if (opened[i] && !within && front >= FarMesher.WATER) {
                    faces.put(face(x, y, z, FarMesher.OPPOSITE[d], true), shows(STONE, 0, p.light(x, y, z), false));
                    continue;
                }
                boolean drawn = switch (self) {
                    case FarMesher.WATER -> front == FarMesher.AIR;
                    case FarMesher.SHEER -> front == FarMesher.AIR || front == FarMesher.WATER;
                    case FarMesher.SOLID, FarMesher.FILL -> front == FarMesher.AIR || front == FarMesher.WATER || front == FarMesher.SHEER;
                    default -> false;
                };
                if (drawn) {
                    int state = self == FarMesher.WATER ? WATER : self == FarMesher.FILL ? STONE : p.state(x, y, z);
                    boolean tinted = (CLASSES[state] & FarMesher.TINTED) != 0;
                    faces.put(face(x, y, z, d, false), shows(state, tinted ? p.biomes[Node.biomeIndex(x >> 2, y >> 2, z >> 2)] : 0, p.light(nx, ny, nz),
                            d == 1 && p.level == 0 && p.state(nx, ny, nz) == GRASS));
                }
            }
        }
        return faces;
    }

    /** The faces the main ranges' quads cover, each once. */
    private static Map<Integer, Long> drawn(NodeMesh mesh) {
        Map<Integer, Long> faces = new HashMap<>();
        for (int d = 0; d < 6; d++) {
            for (int q = mesh.rangeStart[2 * d]; q < mesh.rangeStart[2 * d] + mesh.rangeCount[2 * d]; q++) {
                int w0 = mesh.quads[q * 2];
                int w1 = mesh.quads[q * 2 + 1];
                assertEquals(d, NodeMesh.quadDirection(w0));
                int entry = mesh.palette[NodeMesh.quadPalette(w1)];
                boolean translucent = (CLASSES[NodeMesh.paletteState(entry)] & FarMesher.TRANSLUCENT) != 0;
                assertEquals(q - mesh.rangeStart[2 * d] >= mesh.rangeOpaque[2 * d], translucent, "opaque quads come first");
                for (int v = 0; v < NodeMesh.quadHeight(w0); v++) {
                    for (int u = 0; u < NodeMesh.quadWidth(w0); u++) {
                        int x = NodeMesh.quadX(w0) + (d < 4 ? u : 0);
                        int y = NodeMesh.quadY(w0) + (d < 2 ? 0 : v);
                        int z = NodeMesh.quadZ(w0) + (d < 2 ? v : d < 4 ? 0 : u);
                        Long before = faces.put(face(x, y, z, d, (w0 & NodeMesh.INSIDE) != 0),
                                shows(NodeMesh.paletteState(entry), NodeMesh.paletteBiome(entry), NodeMesh.quadLight(w1), w1 < 0));
                        assertEquals(null, before, "drawn twice: " + x + " " + y + " " + z + " " + d);
                    }
                }
            }
        }
        return faces;
    }

    private static NodeMesh mesh(MeshJob job) throws Exception {
        return new FarMesher.Mesher(1 << 20, new ArrayDeque<>()).mesh(job);
    }

    /** Random boxes of every kind of block, with dark, dim and bright light, across all seven nodes. */
    private static Place random(Random random, int level, boolean fill, int buildHeight) {
        Place p = new Place(level, 1, buildHeight, fill);
        for (int node = 0; node < 7; node++) {
            for (int box = 0; box < 120; box++) {
                // Reaching over the node's sides, so corners and edges get their share
                int[] from = {random.nextInt(N + 10) - 10, random.nextInt(N + 10) - 10, random.nextInt(N + 10) - 10};
                int[] to = {from[0] + random.nextInt(14), from[1] + random.nextInt(14), from[2] + random.nextInt(14)};
                int id = random.nextInt(4) == 0 ? StateIds.AIR : random.nextInt(CLASSES.length);
                boolean state = random.nextBoolean();
                byte light = (byte) (random.nextInt(3) == 0 ? 0 : random.nextInt(256));
                for (int y = Math.max(from[1], 0); y <= Math.min(to[1], N - 1); y++) {
                    for (int z = Math.max(from[2], 0); z <= Math.min(to[2], N - 1); z++) {
                        for (int x = Math.max(from[0], 0); x <= Math.min(to[0], N - 1); x++) {
                            if (state) {
                                p.states[node][Node.index(x, y, z)] = id;
                            } else {
                                p.lights[node][Node.index(x, y, z)] = light;
                            }
                        }
                    }
                }
            }
        }
        for (int i = 0; i < p.biomes.length; i++) {
            p.biomes[i] = (short) random.nextInt(3);
        }
        return p;
    }

    @Test
    void everyVisibleFaceIsDrawnOnce() throws Exception {
        Random random = new Random(20);
        int faces = 0;
        for (int round = 0; round < 40; round++) {
            int level = round % 3;
            boolean fill = round % 2 == 0;
            // Now and then the build height runs through the node (its second one up, 32 voxels to 64)
            int buildHeight = round % 5 == 0 ? 32 + random.nextInt(33) << level : Integer.MAX_VALUE;
            Place p = random(random, level, fill, buildHeight);
            Map<Integer, Long> expected = expected(p, p.opened());
            Map<Integer, Long> drawn = drawn(mesh(p.job()));
            assertEquals(expected, drawn, "round " + round);
            faces += expected.size();
        }
        assertTrue(faces > 100_000, "worlds with something in them, not " + faces + " faces");
    }

    /** A seam face only where the neighbour hides it, near one of its open voxels, with the brightest light there. */
    @Test
    void seamFacesAreDrawnNearOpenVoxels() throws Exception {
        Random random = new Random(21);
        for (int round = 0; round < 10; round++) {
            Place p = random(random, round % 3, false, Integer.MAX_VALUE);
            NodeMesh mesh = mesh(p.job());
            for (int d = 0; d < 6; d++) {
                int[] light = new int[1024];
                Arrays.fill(light, -1);
                for (int q = mesh.rangeStart[2 * d + 1]; q < mesh.rangeStart[2 * d + 1] + mesh.rangeCount[2 * d + 1]; q++) {
                    int w0 = mesh.quads[q * 2];
                    int u0 = d < 4 ? NodeMesh.quadX(w0) : NodeMesh.quadZ(w0);
                    int v0 = d < 2 ? NodeMesh.quadZ(w0) : NodeMesh.quadY(w0);
                    for (int v = v0; v < v0 + NodeMesh.quadHeight(w0); v++) {
                        for (int u = u0; u < u0 + NodeMesh.quadWidth(w0); u++) {
                            assertEquals(-1, light[v * 32 + u]);
                            light[v * 32 + u] = NodeMesh.quadLight(mesh.quads[q * 2 + 1]);
                        }
                    }
                }
                for (int m = 0; m < 1024; m++) {
                    assertEquals(seam(p, d, m & 31, m >> 5), light[m], "round " + round + " side " + d + " at " + (m & 31) + " " + (m >> 5));
                }
            }
        }
    }

    private static int[] at(int d, int u, int v, int depth) {
        int across = (d & 1) == 1 ? N - 1 + depth : -depth;
        return d < 2 ? new int[]{u, across, v} : d < 4 ? new int[]{u, v, across} : new int[]{across, v, u};
    }

    private static int seam(Place p, int d, int u, int v) {
        int[] own = at(d, u, v, 0);
        int[] other = at(d, u, v, 1);
        int self = p.stored(own[0], own[1], own[2]);
        int front = p.stored(other[0], other[1], other[2]);
        if (self < FarMesher.WATER || FarMesher.face(self, front) || self == FarMesher.WATER && front != FarMesher.WATER) {
            return -1;
        }
        int best = -1;
        for (int dv = -2; dv <= 2; dv++) {
            for (int du = -2; du <= 2; du++) {
                if (u + du >= 0 && u + du < N && v + dv >= 0 && v + dv < N) {
                    int[] near = at(d, u + du, v + dv, 1);
                    int c = p.stored(near[0], near[1], near[2]);
                    if (c == FarMesher.AIR || c == FarMesher.WATER) {
                        best = Math.max(best, p.light(near[0], near[1], near[2]));
                    }
                }
            }
        }
        return best;
    }

    /** A deck over dark air, lit from one side only: the space under it opens, and ends in a wall at the next node, not in a hole. */
    @Test
    void openedDarkAirEndsInAWallAtTheBorder() throws Exception {
        Place p = new Place(0, 1, Integer.MAX_VALUE, true);
        for (int node = 2; node < 7; node++) {
            for (int z = 0; z < N; z++) {
                for (int x = 0; x < N; x++) {
                    for (int y = 0; y <= 20; y++) {
                        p.states[node][Node.index(x, y, z)] = y <= 4 || y == 20 ? DIRT : StateIds.AIR;
                        p.lights[node][Node.index(x, y, z)] = (byte) 0;
                    }
                }
            }
        }
        // Daylight beside the deck, which never came in under it: the node's last 10 columns towards the east
        for (int z = 0; z < N; z++) {
            for (int x = 0; x < 22; x++) {
                for (int y = 5; y <= 20; y++) {
                    p.states[6][Node.index(x, y, z)] = StateIds.AIR;
                    p.lights[6][Node.index(x, y, z)] = (byte) 0xF0;
                }
            }
        }
        NodeMesh mesh = mesh(p.job());
        Map<Integer, Long> drawn = drawn(mesh);
        for (int z = 0; z < N; z++) {
            for (int y = 5; y < 20; y++) {
                assertEquals(shows(STONE, 0, 0, false), drawn.get(face(31, y, z, 4, true)), "closed at " + y + " " + z);
                assertFalse(drawn.containsKey(face(22, y, z, 4, false)), "no wall under the deck's edge");
            }
        }
        assertEquals(expected(p, p.opened()), drawn);
    }

    /** A tower to the build height in a node that reaches past it has a top. */
    @Test
    void landAtTheBuildHeightHasATop() throws Exception {
        // Level 2, its second node up: blocks 128 to 256, the build height at 192 is voxel 16
        Place p = new Place(2, 1, 192, true);
        for (int node = 0; node < 7; node++) {
            for (int i = 0; i < Node.VOXELS; i++) {
                int y = i >> 10;
                p.states[node][i] = y >= 16 && node != 0 ? StateIds.UNKNOWN : STONE;
                p.lights[node][i] = 0;
            }
        }
        Map<Integer, Long> drawn = drawn(mesh(p.job()));
        assertEquals(N * N, drawn.size());
        for (int i = 0; i < N * N; i++) {
            assertEquals(shows(STONE, 0, 0xF0, false), drawn.get(face(i & 31, 15, i >> 5, 1, false)));
        }
    }

    /** A node decoded from its stored form, beside neighbours decoded from theirs, gives the mesh of its arrays. */
    @Test
    void storedNodesMeshAsThoseInMemory() throws Exception {
        Random random = new Random(22);
        NodeCodec codec = new NodeCodec(NodeCodec.DEFAULT_LEVEL);
        for (int round = 0; round < 4; round++) {
            Place p = random(random, round, true, 48 << round);
            NodeMesh inMemory = mesh(p.job());
            MeshJob job = p.job();
            job.state = null;
            job.light = null;
            job.biome = null;
            job.blob = blob(codec, p, 6, job.key, p.biomes);
            for (int d = 0; d < 6; d++) {
                long key = Node.key(p.level, 3 + FarMesher.STEP_X[d], 1 + FarMesher.STEP_Y[d], -5 + FarMesher.STEP_Z[d]);
                job.neighbours[d] = blob(codec, p, d, key, new short[Node.BIOME_CELLS]);
            }
            NodeMesh stored = mesh(job);
            assertArrayEquals(inMemory.quads, stored.quads);
            assertArrayEquals(inMemory.palette, stored.palette);
        }
    }

    private static MeshJob.Blob blob(NodeCodec codec, Place p, int which, long key, short[] biomes) {
        Node node = new Node(Node.keyLevel(key), Node.keyX(key), Node.keyY(key), Node.keyZ(key));
        node.state = p.states[which].clone();
        node.light = p.lights[which].clone();
        node.biome = biomes.clone();
        node.known = TestNodes.known(node);
        return new MeshJob.Blob(key, 1, codec.encode(node));
    }
}
