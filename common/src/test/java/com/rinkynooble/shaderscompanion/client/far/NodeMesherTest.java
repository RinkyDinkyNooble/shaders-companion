package com.rinkynooble.shaderscompanion.client.far;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** The mesher's quads against the faces found voxel by voxel: every one drawn once, with the right block, biome and light, and no other. */
class NodeMesherTest {
    // States, with their classes
    private static final int STONE = 2;
    private static final int WATER = 3;
    private static final int KELP = 4;
    private static final int LEAVES = 5;
    private static final int GLASS = 6;
    private static final int DIRT = 7;
    private static final int GRASS_BLOCK = 8;
    private static final int GRASS = 9;
    private static final byte[] CLASSES = {VoxelClass.UNKNOWN, VoxelClass.AIR, VoxelClass.SOLID, VoxelClass.WATER | VoxelClass.TINTED | VoxelClass.TRANSLUCENT,
            VoxelClass.WATER | VoxelClass.TINTED | VoxelClass.TRANSLUCENT, VoxelClass.SHEER | VoxelClass.TINTED, VoxelClass.SHEER | VoxelClass.TRANSLUCENT, VoxelClass.SOLID,
            VoxelClass.SOLID | VoxelClass.TINTED, VoxelClass.AIR | VoxelClass.PLANT};
    private static final int N = Node.SIZE;

    /** A node and the 26 around it, as full arrays. */
    private static final class Place {
        final int level;
        final int nodeY;
        final int buildHeight;
        final boolean fill;
        /** By {@link MeshJob#around}. */
        final int[][] states = new int[27][Node.VOXELS];
        final byte[][] lights = new byte[27][Node.VOXELS];
        final short[] biomes = new short[Node.BIOME_CELLS];
        /** The dark air that counts as air, once asked for ({@link #opened}). */
        private boolean[] opened;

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

        /** Which of the nodes a voxel lies in, counted from the middle one's first voxel. */
        static int node(int x, int y, int z) {
            return MeshJob.around(x >> 5, y >> 5, z >> 5);
        }

        /** Sets the voxels of a box, in all the nodes it reaches into. */
        void box(int x0, int y0, int z0, int x1, int y1, int z1, int state, int light) {
            for (int y = y0; y <= y1; y++) {
                for (int z = z0; z <= z1; z++) {
                    for (int x = x0; x <= x1; x++) {
                        states[node(x, y, z)][Node.index(x & 31, y & 31, z & 31)] = state;
                        lights[node(x, y, z)][Node.index(x & 31, y & 31, z & 31)] = (byte) light;
                    }
                }
            }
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
            return fill && c == VoxelClass.AIR && light(x, y, z) < 16 ? VoxelClass.FILL : c;
        }

        /** A voxel's class as it is drawn: the dark air that is opened is air. */
        int drawn(int x, int y, int z) {
            return opened(x, y, z) ? VoxelClass.AIR : stored(x, y, z);
        }

        MeshJob job() {
            MeshJob job = new MeshJob(Node.key(level, 3, nodeY, -5), 1);
            job.state = states[MeshJob.SELF].clone();
            job.light = lights[MeshJob.SELF].clone();
            job.biome = biomes.clone();
            job.rules = new VoxelRules(CLASSES, CLASSES.length, fill, WATER, STONE);
            job.buildHeight = buildHeight;
            for (int i = 0; i < 27; i++) {
                job.neighbours[i] = i == MeshJob.SELF ? null : NodeOutline.of(job.rules, level, states[i], lights[i],
                        NodeSides.skyRow(level, nodeY + i / 9 - 1, buildHeight), null);
            }
            return job;
        }

        /** Where a voxel of the 27 nodes is in {@link #opened}. */
        private static int at(int x, int y, int z) {
            return x + N + 3 * N * (z + N + 3 * N * (y + N));
        }

        private static boolean within(int x, int y, int z) {
            return Math.min(x, Math.min(y, z)) >= -N && Math.max(x, Math.max(y, z)) < 2 * N;
        }

        /** Whether dark air counts as air: beside unknown or too bright air at a side, and 14 blocks on from there through dark air, in whatever node. */
        boolean opened(int x, int y, int z) {
            if (opened == null) {
                opened = new boolean[27 * Node.VOXELS];
                ArrayDeque<int[]> next = new ArrayDeque<>();
                for (int[] v = {-N, -N, -N}; fill && v[1] < 2 * N; v = v[0] + 1 < 2 * N ? new int[]{v[0] + 1, v[1], v[2]}
                        : v[2] + 1 < 2 * N ? new int[]{-N, v[1], v[2] + 1} : new int[]{-N, v[1] + 1, -N}) {
                    boolean broken = false;
                    for (int d = 2; d < 6 && stored(v[0], v[1], v[2]) == VoxelClass.FILL; d++) {
                        int nx = v[0] + NodeSides.STEP_X[d];
                        int nz = v[2] + NodeSides.STEP_Z[d];
                        int c = within(nx, v[1], nz) ? stored(nx, v[1], nz) : VoxelClass.FILL;
                        broken |= c == VoxelClass.UNKNOWN || c == VoxelClass.AIR && light(nx, v[1], nz) >> 4 >= (level == 0 ? 2 : 4 * level);
                    }
                    if (broken) {
                        opened[at(v[0], v[1], v[2])] = true;
                        next.add(new int[]{v[0], v[1], v[2], 1});
                    }
                }
                int reach = Math.max(1, (int) Math.ceil(14.0 / (1 << level)));
                while (!next.isEmpty()) {
                    int[] v = next.remove();
                    for (int d = 0; d < 6 && v[3] < reach; d++) {
                        int nx = v[0] + NodeSides.STEP_X[d];
                        int ny = v[1] + NodeSides.STEP_Y[d];
                        int nz = v[2] + NodeSides.STEP_Z[d];
                        if (within(nx, ny, nz) && !opened[at(nx, ny, nz)] && stored(nx, ny, nz) == VoxelClass.FILL) {
                            opened[at(nx, ny, nz)] = true;
                            next.add(new int[]{nx, ny, nz, v[3] + 1});
                        }
                    }
                }
            }
            return opened[at(x, y, z)];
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

    private static Map<Integer, Long> expected(Place p) {
        Map<Integer, Long> faces = new HashMap<>();
        for (int i = 0; i < Node.VOXELS; i++) {
            int x = i & 31;
            int z = i >> 5 & 31;
            int y = i >> 10;
            int self = p.drawn(x, y, z);
            for (int d = 0; d < 6; d++) {
                int nx = x + NodeSides.STEP_X[d];
                int ny = y + NodeSides.STEP_Y[d];
                int nz = z + NodeSides.STEP_Z[d];
                int front = p.drawn(nx, ny, nz);
                boolean drawn = switch (self) {
                    case VoxelClass.WATER -> front == VoxelClass.AIR;
                    case VoxelClass.SHEER -> front == VoxelClass.AIR || front == VoxelClass.WATER;
                    case VoxelClass.SOLID, VoxelClass.FILL -> front == VoxelClass.AIR || front == VoxelClass.WATER || front == VoxelClass.SHEER;
                    default -> false;
                };
                if (drawn) {
                    int state = self == VoxelClass.WATER ? WATER : self == VoxelClass.FILL ? STONE : p.state(x, y, z);
                    boolean tinted = (CLASSES[state] & VoxelClass.TINTED) != 0;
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
                assertEquals(d, NodeMesh.quadDirection(mesh.quads[q * 2]));
                cover(mesh, q, q - mesh.rangeStart[2 * d] >= mesh.rangeOpaque[2 * d], faces);
            }
        }
        return faces;
    }

    /** Adds the faces a quad covers, which none did before. */
    private static void cover(NodeMesh mesh, int q, boolean translucent, Map<Integer, Long> faces) {
        int w0 = mesh.quads[q * 2];
        int w1 = mesh.quads[q * 2 + 1];
        int d = NodeMesh.quadDirection(w0);
        int entry = mesh.palette[NodeMesh.quadPalette(w1)];
        assertEquals(translucent, (CLASSES[NodeMesh.paletteState(entry)] & VoxelClass.TRANSLUCENT) != 0, "opaque quads come first");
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

    private static NodeMesh mesh(MeshJob job) throws Exception {
        return new NodeMesher(new NodeOutlines(1 << 20), new ArrayDeque<>()).mesh(job);
    }

    private static Place random(Random random, int level, boolean fill, int buildHeight) {
        return random(random, level, fill, buildHeight, false);
    }

    /** Random boxes of every kind of block, with dark, dim and bright light, across all 27 nodes, in sunlit air or in dark rock. */
    private static Place random(Random random, int level, boolean fill, int buildHeight, boolean underground) {
        Place p = new Place(level, 1, buildHeight, fill);
        for (int node = 0; node < 27 && underground; node++) {
            Arrays.fill(p.states[node], STONE);
            Arrays.fill(p.lights[node], (byte) 0);
        }
        for (int node = 0; node < 27; node++) {
            for (int box = 0; box < 120; box++) {
                // Reaching over the node's sides, so corners and edges get their share
                int[] from = {random.nextInt(N + 10) - 10, random.nextInt(N + 10) - 10, random.nextInt(N + 10) - 10};
                int[] to = {from[0] + random.nextInt(14), from[1] + random.nextInt(14), from[2] + random.nextInt(14)};
                int id = random.nextInt(underground ? 2 : 4) == 0 ? StateIds.AIR : random.nextInt(CLASSES.length);
                boolean state = random.nextBoolean();
                byte light = (byte) (random.nextInt(3) == 0 || underground && random.nextInt(8) > 0 ? 0 : random.nextInt(256));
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
            Place p = random(random, level, fill, buildHeight, round % 4 == 0);
            Map<Integer, Long> expected = expected(p);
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
            Place p = random(random, round % 3, round % 2 == 1, Integer.MAX_VALUE);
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
        int self = p.drawn(own[0], own[1], own[2]);
        int front = p.drawn(other[0], other[1], other[2]);
        if (self < VoxelClass.WATER || VoxelClass.face(self, front) || self == VoxelClass.WATER && front != VoxelClass.WATER) {
            return -1;
        }
        int best = -1;
        for (int dv = -2; dv <= 2; dv++) {
            for (int du = -2; du <= 2; du++) {
                if (u + du >= 0 && u + du < N && v + dv >= 0 && v + dv < N) {
                    int[] near = at(d, u + du, v + dv, 1);
                    int c = p.drawn(near[0], near[1], near[2]);
                    if (c == VoxelClass.AIR || c == VoxelClass.WATER) {
                        best = Math.max(best, p.light(near[0], near[1], near[2]));
                    }
                }
            }
        }
        return best;
    }

    /** Whether opened dark air leads to lit air through opened voxels of its node: a bridge's underside, which is no cave. */
    private static boolean underDaylight(Place p, int x, int y, int z) {
        boolean[] seen = new boolean[Node.VOXELS];
        ArrayDeque<int[]> next = new ArrayDeque<>();
        next.add(new int[]{x, y, z});
        while (!next.isEmpty()) {
            int[] v = next.remove();
            for (int d = 0; d < 6; d++) {
                int nx = v[0] + NodeSides.STEP_X[d];
                int ny = v[1] + NodeSides.STEP_Y[d];
                int nz = v[2] + NodeSides.STEP_Z[d];
                if (p.stored(nx, ny, nz) == VoxelClass.AIR && p.light(nx, ny, nz) >= 16) {
                    return true;
                }
                if (Place.node(nx, ny, nz) == MeshJob.SELF && p.opened(nx, ny, nz) && !seen[Node.index(nx, ny, nz)]) {
                    seen[Node.index(nx, ny, nz)] = true;
                    next.add(new int[]{nx, ny, nz});
                }
            }
        }
        return false;
    }

    /** Around the chunk terrain's edge: the caves' walls, stone where they end at unknown terrain, and each side's ends for where the next node draws none. */
    @Test
    void cavesHaveWallsAndEnds() throws Exception {
        Random random = new Random(23);
        int walls = 0;
        int caps = 0;
        for (int round = 0; round < 12; round++) {
            Place p = random(random, round % 3, true, Integer.MAX_VALUE, true);
            MeshJob job = p.job();
            job.caves = true;
            NodeMesh mesh = mesh(job);
            assertEquals(expected(p), drawn(mesh), "round " + round);
            Map<Integer, Long> lining = new HashMap<>();
            List<Map<Integer, Long>> ends = new ArrayList<>();
            for (int d = 0; d < 6; d++) {
                ends.add(new HashMap<>());
            }
            for (int i = 0; i < Node.VOXELS; i++) {
                int x = i & 31;
                int z = i >> 5 & 31;
                int y = i >> 10;
                int self = p.drawn(x, y, z);
                for (int d = 0; d < 6; d++) {
                    int nx = x + NodeSides.STEP_X[d];
                    int ny = y + NodeSides.STEP_Y[d];
                    int nz = z + NodeSides.STEP_Z[d];
                    int front = p.drawn(nx, ny, nz);
                    boolean cave = self == VoxelClass.FILL || p.opened(x, y, z) && !underDaylight(p, x, y, z);
                    if (front == VoxelClass.FILL && self >= VoxelClass.WATER && self != VoxelClass.FILL) {
                        int state = self == VoxelClass.WATER ? WATER : p.state(x, y, z);
                        boolean tinted = (CLASSES[state] & VoxelClass.TINTED) != 0;
                        lining.put(face(x, y, z, d, false), shows(state, tinted ? p.biomes[Node.biomeIndex(x >> 2, y >> 2, z >> 2)] : 0, p.light(nx, ny, nz), false));
                        walls++;
                    } else if (front == VoxelClass.UNKNOWN && cave) {
                        lining.put(face(x, y, z, NodeSides.OPPOSITE[d], true), shows(STONE, 0, p.light(x, y, z), false));
                        caps++;
                    } else if (Place.node(nx, ny, nz) != MeshJob.SELF && self == VoxelClass.FILL && front >= VoxelClass.WATER) {
                        ends.get(d).put(face(x, y, z, NodeSides.OPPOSITE[d], true), shows(STONE, 0, p.light(x, y, z), false));
                    }
                }
            }
            Map<Integer, Long> faces = new HashMap<>();
            int q = mesh.caves[0];
            for (int k = 0; k < mesh.caves[1]; k++) {
                cover(mesh, q++, k >= mesh.caves[2], faces);
            }
            assertEquals(lining, faces, "round " + round);
            for (int d = 0; d < 6; d++) {
                faces.clear();
                for (int k = 0; k < mesh.caves[3 + d]; k++) {
                    cover(mesh, q++, false, faces);
                }
                assertEquals(ends.get(d), faces, "round " + round + ", side " + d);
            }
            assertEquals(mesh.quadCount, q);
        }
        assertTrue(walls > 10_000 && caps > 300, walls + " walls, " + caps + " ends at unknown terrain");
    }

    /** Dark air opens from node to node, around corners too: what opens it here lies in a node that only shares a corner with the one meshed. */
    @Test
    void darkAirOpensAcrossNodes() throws Exception {
        for (int level = 0; level < 4; level++) {
            Place p = new Place(level, 1, Integer.MAX_VALUE, true);
            p.box(-N, -N, -N, 2 * N - 1, 2 * N - 1, 2 * N - 1, DIRT, 0);
            // A tunnel from the middle node's lowest corner out to a spot of unlit terrain, one voxel wide
            p.box(0, 0, 0, 3, 0, 0, StateIds.AIR, 0);
            p.box(-1, 0, 0, -1, 0, 0, StateIds.AIR, 0);
            p.box(-1, 0, -1, -1, 0, -1, StateIds.AIR, 0);
            p.box(-1, -1, -1, -1, -1, -1, StateIds.AIR, 0);
            p.box(-2, -1, -1, -2, -1, -1, StateIds.UNKNOWN, 0);
            NodeMesh mesh = mesh(p.job());
            // The node's first voxel is the fourth from there: within sky light's reach up to level 2 (4 voxels), not at 3 (2)
            assertEquals(level < 3, p.opened(0, 0, 0));
            assertEquals(level < 3, mesh.opened);
            assertEquals(expected(p), drawn(mesh));
        }
    }

    /** A tower to the build height in a node that reaches past it has a top. */
    @Test
    void landAtTheBuildHeightHasATop() throws Exception {
        // Level 2, its second node up: blocks 128 to 256, the build height at 192 is voxel 16
        Place p = new Place(2, 1, 192, true);
        for (int node = 0; node < 27; node++) {
            for (int i = 0; i < Node.VOXELS; i++) {
                int y = i >> 10;
                p.states[node][i] = y >= 16 && node >= 9 ? StateIds.UNKNOWN : STONE;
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
            job.blob = blob(codec, p, MeshJob.SELF, job.key, p.biomes).blob();
            for (int i = 0; i < 27; i++) {
                if (i != MeshJob.SELF) {
                    job.neighbours[i] = blob(codec, p, i, Node.key(p.level, 3 + i % 3 - 1, 1 + i / 9 - 1, -5 + i / 3 % 3 - 1), new short[Node.BIOME_CELLS]);
                }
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
