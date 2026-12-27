package com.rinkynooble.shaderscompanion.client.far;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.rinkynooble.shaderscompanion.far.CapturedSection;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.DataLayer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Highways and bridges beside land that was never lit or generated, as a world with cities has them, and halls whose roof
 * is so wide that daylight doesn't reach their middle: stored as the game saves them, folded into the coarser levels and
 * meshed at each. The air under such a deck or roof is dark in the world's data, and must be drawn as air, not as a block
 * of stone, without holes where one node or level meets the next. A cave's is stone.
 */
class DecksTest {
    /** The land is this many blocks either way from the middle. */
    private static final int HALF = 96;
    private static final int GROUND = 64;
    /** The lowest of the deck's two layers of blocks. */
    private static final int DECK = 79;

    @TempDir
    Path folder;
    private TestStore store;
    private Land built;

    @BeforeEach
    void leaveBrokenLight() {
        // As if each section had been stored while those beside it weren't in memory
        SkyRepair.off = true;
    }

    @AfterEach
    void repairLight() {
        SkyRepair.off = false;
    }

    /** What lies in each column of blocks, by x + 2 HALF z from the land's lowest corner. */
    private static class Land {
        static final int SIZE = 2 * HALF;
        final boolean[] missing = new boolean[SIZE * SIZE];
        final boolean[] deck = new boolean[SIZE * SIZE];
        final boolean[] pillar = new boolean[SIZE * SIZE];
        /** The sky light under the deck. */
        final int[] light = new int[SIZE * SIZE];

        /** The palette's block at a place: 0 air, 1 dirt, 2 bricks. */
        int block(int x, int y, int z) {
            int column = at(x, z);
            return y < GROUND ? 1 : deck[column] && (y == DECK || y == DECK + 1 || y < DECK && pillar[column]) ? 2 : 0;
        }

        int light(int x, int y, int z) {
            return deck[at(x, z)] && y < DECK ? light[at(x, z)] : 15;
        }

        /** The heights between which there is dark air. */
        int lowest() {
            return GROUND;
        }

        int highest() {
            return DECK;
        }

        static int at(int x, int z) {
            return x + HALF + SIZE * (z + HALF);
        }

        /** A deck along x over a row of chunks, unlit under it but for what comes in from its near side, if anything does; the land ends behind it or goes on. */
        static Land highway(int z0, boolean landEnds, boolean litFromTheNearSide) {
            Land land = new Land();
            for (int z = -HALF; z < HALF; z++) {
                for (int x = -HALF; x < HALF; x++) {
                    land.missing[at(x, z)] = landEnds && z >= z0 + 16;
                    land.deck[at(x, z)] = z >= z0 && z < z0 + 16;
                    land.light[at(x, z)] = litFromTheNearSide ? Math.max(0, 14 - (z - z0)) : 0;
                }
            }
            return land;
        }

        /** Decks at random, ending anywhere, some on pillars; chunks missing here and there, and light that stops at the sides of some. */
        static Land town(Random random) {
            Land land = new Land();
            boolean[] chunks = new boolean[SIZE / 16 * SIZE / 16];
            boolean[] stops = new boolean[2 * chunks.length];
            for (int i = 0; i < chunks.length; i++) {
                chunks[i] = random.nextInt(6) > 0;
                stops[2 * i] = random.nextInt(3) == 0;
                stops[2 * i + 1] = random.nextInt(3) == 0;
            }
            for (int strip = 0; strip < 5; strip++) {
                boolean alongX = random.nextBoolean();
                int from = random.nextInt(SIZE / 8 - 1) * 8;
                int width = 8 + random.nextInt(3) * 8;
                int start = random.nextInt(SIZE / 2);
                int end = Math.min(SIZE, start + random.nextInt(SIZE));
                for (int along = start; along < end; along++) {
                    for (int across = from; across < Math.min(from + width, SIZE); across++) {
                        int i = alongX ? along + SIZE * across : across + SIZE * along;
                        land.deck[i] = true;
                        land.pillar[i] |= along % 24 < 2 && (across - from) % 8 < 2;
                    }
                }
            }
            ArrayDeque<Integer> next = new ArrayDeque<>();
            for (int i = 0; i < land.light.length; i++) {
                land.missing[i] = !chunks[chunk(i)];
                land.light[i] = land.deck[i] ? 0 : 15;
                if (!land.deck[i]) {
                    next.add(i);
                }
            }
            while (!next.isEmpty()) {
                int i = next.remove();
                for (int d = 2; d < 6; d++) {
                    int x = i % SIZE + NodeSides.STEP_X[d];
                    int z = i / SIZE + NodeSides.STEP_Z[d];
                    int to = x + SIZE * z;
                    if (x < 0 || z < 0 || x >= SIZE || z >= SIZE || land.pillar[to] || land.light[to] >= land.light[i] - 1) {
                        continue;
                    }
                    // The side between two chunks belongs to the one further on
                    if (chunk(i) != chunk(to) && (stops[2 * Math.max(chunk(i), chunk(to)) + (d < 4 ? 0 : 1)] || land.missing[i] || land.missing[to])) {
                        continue;
                    }
                    land.light[to] = land.light[i] - 1;
                    next.add(to);
                }
            }
            return land;
        }

        private static int chunk(int i) {
            return i % SIZE / 16 + SIZE / 16 * (i / SIZE / 16);
        }
    }

    /** A land lit as the game lights it: daylight straight down, and from there a level less with every block. */
    private abstract static class Lit extends Land {
        private static final int LOWEST = 32;
        private static final int HIGHEST = 160;
        private byte[] lit;

        private static int index(int x, int y, int z) {
            return at(x, z) + SIZE * SIZE * (y - LOWEST);
        }

        Lit shine() {
            lit = new byte[SIZE * SIZE * (HIGHEST - LOWEST)];
            ArrayDeque<int[]> next = new ArrayDeque<>();
            for (int z = -HALF; z < HALF; z++) {
                for (int x = -HALF; x < HALF; x++) {
                    for (int y = HIGHEST - 1; y >= LOWEST && block(x, y, z) == 0; y--) {
                        lit[index(x, y, z)] = 15;
                        next.add(new int[]{x, y, z});
                    }
                }
            }
            while (!next.isEmpty()) {
                int[] v = next.remove();
                int light = lit[index(v[0], v[1], v[2])] - 1;
                for (int d = 0; d < 6; d++) {
                    int x = v[0] + NodeSides.STEP_X[d];
                    int y = v[1] + NodeSides.STEP_Y[d];
                    int z = v[2] + NodeSides.STEP_Z[d];
                    if (x >= -HALF && x < HALF && z >= -HALF && z < HALF && y >= LOWEST && y < HIGHEST && lit[index(x, y, z)] < light && block(x, y, z) == 0) {
                        lit[index(x, y, z)] = (byte) light;
                        next.add(new int[]{x, y, z});
                    }
                }
            }
            return this;
        }

        @Override
        int light(int x, int y, int z) {
            return y >= HIGHEST ? 15 : y < LOWEST ? 0 : lit[index(x, y, z)];
        }

        @Override
        int lowest() {
            return LOWEST;
        }

        @Override
        int highest() {
            return HIGHEST - 1;
        }
    }

    /** A round roof on a ring of pillars, open on all sides. */
    private static Land hall(int radius, int height) {
        return new Lit() {
            @Override
            int block(int x, int y, int z) {
                double out = Math.hypot(x + 0.5, z + 0.5);
                double turn = Math.toDegrees(Math.atan2(x + 0.5, z + 0.5)) + 360;
                boolean pillar = Math.abs(out - radius * 0.8) < 3 && turn % 45 < 5;
                int roof = GROUND + height;
                return y < GROUND ? 1 : out < radius && (y == roof || y == roof + 1 || y < roof && pillar) ? 2 : 0;
            }
        }.shine();
    }

    /** A mountain with a cavern in it, larger than most halls: a tunnel leads there from the mountain's foot, and a shaft from its top. */
    private static Land mountain() {
        return new Lit() {
            @Override
            int block(int x, int y, int z) {
                boolean cavern = Math.abs(x) < 60 && z > -10 && z < 70 && y > 65 && y < 98;
                boolean tunnel = x > 20 && x < 24 && z <= -10 && y >= GROUND && y < GROUND + 3;
                boolean shaft = x > -58 && x < -48 && z > 20 && z < 30 && y >= 98;
                return y < GROUND || z > -30 && y < 130 && !cavern && !tunnel && !shaft ? 1 : 0;
            }
        }.shine();
    }

    /** Stores a land, and lets the coarser levels follow. */
    private void build(Land land, String name) {
        store(land, name);
        store.pass(60);
    }

    private void store(Land land, String name) {
        store = new TestStore(folder.resolve(name));
        BlockState[] palette = {Blocks.AIR.defaultBlockState(), Blocks.DIRT.defaultBlockState(), Blocks.BRICKS.defaultBlockState()};
        Object[] biomes = TestStore.section(0, 0, 0, null, 0).biomes;
        for (int cz = -HALF >> 4; cz < HALF >> 4; cz++) {
            for (int cx = -HALF >> 4; cx < HALF >> 4; cx++) {
                for (int cy = TestStore.MIN_Y >> 4; cy < TestStore.MAX_Y >> 4 && !land.missing[Land.at(cx * 16, cz * 16)]; cy++) {
                    short[] indices = new short[4096];
                    DataLayer sky = new DataLayer();
                    for (int i = 0; i < 4096; i++) {
                        int x = cx * 16 + (i & 15);
                        int y = cy * 16 + (i >> 8);
                        int z = cz * 16 + (i >> 4 & 15);
                        indices[i] = (short) land.block(x, y, z);
                        sky.set(i & 15, i >> 8, i >> 4 & 15, indices[i] != 0 ? 0 : land.light(x, y, z));
                    }
                    store.ingest(new CapturedSection(1, cx, cy, cz, null, palette, indices, biomes, null, sky, null, 0, false));
                }
            }
        }
        built = land;
    }

    /** One level of the stored land: its voxels, what of its dark air counts as air, and its nodes' meshes. */
    private final class Level {
        final int level;
        /** The levels looked at before: the coarser ones. */
        private final Level[] levels;
        private final VoxelRules rules;
        private final NodeMesher mesher;
        private final NodeOutlines outlines = new NodeOutlines(1 << 24);
        private final RoofedSpace roofs = new RoofedSpace(store.nodes);
        private final Map<Long, Node> nodes = new HashMap<>();
        private final Map<Long, NodeMesh> meshes = new HashMap<>();
        /** By node, the faces its mesh has: by direction, then those only drawn beside another level. */
        private final Map<Long, BitSet[]> faces = new HashMap<>();
        private final Set<Long> opened = new HashSet<>();
        /** The space under wide roofs, in voxels of {@link RoofedSpace#LEVEL} or, if coarser, of this level. */
        private Set<Long> roofed;

        Level(int level, Level[] levels) {
            this.level = level;
            this.levels = levels;
            mesher = new NodeMesher(outlines, new ArrayDeque<>());
            int water = store.nodes.waterId();
            int stone = store.nodes.stoneId();
            rules = new VoxelRules(store.nodes.meshClasses(), store.nodes.states.size(), true, water, stone);
            findOpened();
        }

        /** The space under wide roofs, found voxel by voxel: air one gets to from broad daylight going sideways and up. */
        private Set<Long> underRoofs() {
            int low = -HALF >> level;
            int size = (HALF - 1 >> level) - low + 1;
            int bottom = TestStore.MIN_Y >> level;
            int broad = RoofedSpace.broad(level);
            int height = (TestStore.MAX_Y >> level) + broad - bottom;
            boolean[][][] air = new boolean[height][size][size];
            boolean[][][] lit = new boolean[height][size][size];
            boolean[][][] sunlit = new boolean[height][size][size];
            int[][][] steps = new int[height][size][size];
            ArrayDeque<int[]> next = new ArrayDeque<>();
            for (int y = 0; y < height; y++) {
                for (int z = 0; z < size; z++) {
                    for (int x = 0; x < size; x++) {
                        int c = stored(low + x, bottom + y, low + z);
                        air[y][z][x] = c == VoxelClass.AIR || c == VoxelClass.FILL;
                        lit[y][z][x] = c == VoxelClass.AIR;
                        sunlit[y][z][x] = lit[y][z][x] && (bottom + y << level >= TestStore.MAX_Y || light(low + x, bottom + y, low + z) >> 4 == 15);
                    }
                }
            }
            for (int y = 0; y < height; y++) {
                for (int z = 0; z + broad <= size; z++) {
                    for (int x = 0; x + broad <= size; x++) {
                        boolean all = true;
                        for (int i = 0; i < broad * broad && all; i++) {
                            all = sunlit[y][z + i / broad][x + i % broad];
                        }
                        for (int i = 0; i < broad * broad && all; i++) {
                            int[] v = {x + i % broad, y, z + i / broad};
                            if (steps[v[1]][v[2]][v[0]] == 0) {
                                steps[v[1]][v[2]][v[0]] = 1;
                                next.add(v);
                            }
                        }
                    }
                }
            }
            Set<Long> out = new HashSet<>();
            while (!next.isEmpty()) {
                int[] v = next.remove();
                int step = steps[v[1]][v[2]][v[0]];
                if (!lit[v[1]][v[2]][v[0]]) {
                    out.add(at(low + v[0], bottom + v[1], low + v[2]));
                }
                for (int d = 1; d < 6 && step <= Math.max(1, RoofedSpace.REACH >> level); d++) {
                    int x = v[0] + NodeSides.STEP_X[d];
                    int y = v[1] + NodeSides.STEP_Y[d];
                    int z = v[2] + NodeSides.STEP_Z[d];
                    if (x >= 0 && z >= 0 && x < size && z < size && y < height && air[y][z][x] && steps[y][z][x] == 0) {
                        steps[y][z][x] = step + 1;
                        next.add(new int[]{x, y, z});
                    }
                }
            }
            return out;
        }

        private Node node(int x, int y, int z) {
            return nodes.computeIfAbsent(Node.key(level, x >> 5, y >> 5, z >> 5), key -> {
                Node node = store.nodes.read(level, x >> 5, y >> 5, z >> 5);
                return node != null ? node : new Node(level, x >> 5, y >> 5, z >> 5);
            });
        }

        private int light(int x, int y, int z) {
            return node(x, y, z).light(Node.index(x & 31, y & 31, z & 31));
        }

        private int stored(int x, int y, int z) {
            return y << level >= TestStore.MAX_Y ? VoxelClass.AIR : rules.classOf(node(x, y, z).state(Node.index(x & 31, y & 31, z & 31)), light(x, y, z));
        }

        private static long at(int x, int y, int z) {
            return (x & 0x1FFFFFL) << 42 | (y & 0x1FFFFFL) << 21 | z & 0x1FFFFFL;
        }

        /** Dark air under wide roofs and beside what opens it, and 14 blocks on from there through dark air. */
        private void findOpened() {
            int coarser = Math.max(0, RoofedSpace.LEVEL - level);
            roofed = level == RoofedSpace.LEVEL || coarser == 0 ? underRoofs() : levels[RoofedSpace.LEVEL].roofed;
            ArrayDeque<int[]> next = new ArrayDeque<>();
            for (int y = built.lowest() >> level; y <= built.highest() >> level; y++) {
                for (int z = -HALF >> level; z <= HALF - 1 >> level; z++) {
                    for (int x = -HALF >> level; x <= HALF - 1 >> level; x++) {
                        if (roofed.contains(at(x >> coarser, y >> coarser, z >> coarser)) && stored(x, y, z) == VoxelClass.FILL && opened.add(at(x, y, z))) {
                            next.add(new int[]{x, y, z, 1});
                        }
                        for (int d = 2; d < 6 && stored(x, y, z) == VoxelClass.FILL; d++) {
                            int nx = x + NodeSides.STEP_X[d];
                            int nz = z + NodeSides.STEP_Z[d];
                            if (DarkAir.opens(stored(nx, y, nz), light(nx, y, nz), level) && opened.add(at(x, y, z))) {
                                next.add(new int[]{x, y, z, 1});
                            }
                        }
                    }
                }
            }
            while (!next.isEmpty()) {
                int[] v = next.remove();
                for (int d = 0; d < 6 && v[3] << level < DarkAir.REACH; d++) {
                    int x = v[0] + NodeSides.STEP_X[d];
                    int y = v[1] + NodeSides.STEP_Y[d];
                    int z = v[2] + NodeSides.STEP_Z[d];
                    if (stored(x, y, z) == VoxelClass.FILL && opened.add(at(x, y, z))) {
                        next.add(new int[]{x, y, z, v[3] + 1});
                    }
                }
            }
        }

        /** A voxel's class as it is to be drawn. */
        int drawn(int x, int y, int z) {
            return opened.contains(at(x, y, z)) ? VoxelClass.AIR : stored(x, y, z);
        }

        private NodeMesh mesh(long key) {
            return meshes.computeIfAbsent(key, k -> {
                MeshJob job = MeshJob.make(store.nodes, key, 1, other -> 0, outlines, roofs, new FarMesher.Pool());
                try {
                    if (job == MeshJob.ABSENT || job == MeshJob.EMPTY) {
                        return NodeMesh.empty(key, 1);
                    }
                    job.caves = true;
                    return mesher.mesh(job);
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
            });
        }

        /** Whether a voxel's face in a direction is in its node's mesh; {@code seams}: those only drawn beside another level too. */
        boolean face(int x, int y, int z, int d, boolean seams) {
            BitSet[] found = faces.computeIfAbsent(Node.key(level, x >> 5, y >> 5, z >> 5), key -> facesOf(mesh(key)));
            int i = Node.index(x & 31, y & 31, z & 31);
            return found[2 * d].get(i) || seams && found[2 * d + 1].get(i);
        }

        private static BitSet[] facesOf(NodeMesh mesh) {
            BitSet[] out = new BitSet[NodeMesh.RANGES];
            for (int range = 0; range < out.length; range++) {
                out[range] = new BitSet();
                int d = range >> 1;
                for (int q = mesh.rangeStart[range]; q < mesh.rangeStart[range] + mesh.rangeCount[range]; q++) {
                    int w0 = mesh.quads[q * 2];
                    int first = Node.index(NodeMesh.quadX(w0), NodeMesh.quadY(w0), NodeMesh.quadZ(w0));
                    for (int v = 0; v < NodeMesh.quadHeight(w0); v++) {
                        for (int u = 0; u < NodeMesh.quadWidth(w0); u++) {
                            out[range].set(first + u * NodeSides.alongU(d) + v * NodeSides.alongV(d));
                        }
                    }
                }
            }
            return out;
        }

        /** Quads of stone, which there is none of in the land: they close dark air. Those of the nodes' caves too, which are drawn near the chunk terrain. */
        int stone() {
            int quads = 0;
            int size = Node.SIZE << level;
            for (int z = Math.floorDiv(-HALF, size); z <= Math.floorDiv(HALF - 1, size); z++) {
                for (int x = Math.floorDiv(-HALF, size); x <= Math.floorDiv(HALF - 1, size); x++) {
                    for (int y = Math.floorDiv(TestStore.MIN_Y, size); y <= Math.floorDiv(TestStore.MAX_Y - 1, size); y++) {
                        quads += DecksTest.this.stone(mesh(Node.key(level, x, y, z)));
                    }
                }
            }
            return quads;
        }

        /** Every side of a node is drawn as the voxels on both sides of it say, from both nodes. */
        void assertNodesAgree(String where) {
            int wrong = 0;
            for (int side = -(HALF >> level + 5) << 5; side < HALF >> level; side += Node.SIZE) {
                for (int y = 0; y < 128 >> level; y++) {
                    for (int across = -HALF >> level; across < HALF >> level; across++) {
                        int west = drawn(side - 1, y, across);
                        int east = drawn(side, y, across);
                        int north = drawn(across, y, side - 1);
                        int south = drawn(across, y, side);
                        wrong += face(side - 1, y, across, 5, false) != VoxelClass.face(west, east) ? 1 : 0;
                        wrong += face(side, y, across, 4, false) != VoxelClass.face(east, west) ? 1 : 0;
                        wrong += face(across, y, side - 1, 3, false) != VoxelClass.face(north, south) ? 1 : 0;
                        wrong += face(across, y, side, 2, false) != VoxelClass.face(south, north) ? 1 : 0;
                    }
                }
            }
            assertEquals(0, wrong, where + ", level " + level + ": faces at the nodes' sides");
        }

        /** Where this level ends at the middle of the land and the next one begins, or the other way round, nothing is left open. */
        void assertMeets(Level coarse, boolean coarseInTheEast, String where) {
            int holes = 0;
            int x = coarseInTheEast ? -1 : 0;
            int towards = coarseInTheEast ? 5 : 4;
            for (int y = 0; y < 128 >> level; y++) {
                for (int z = -HALF >> level; z < HALF >> level; z++) {
                    int c = coarse.drawn(-1 - x, y >> 1, z >> 1);
                    int f = drawn(x, y, z);
                    holes += VoxelClass.face(f, c) && !face(x, y, z, towards, true) ? 1 : 0;
                    holes += VoxelClass.face(c, f) && !coarse.face(-1 - x, y >> 1, z >> 1, NodeSides.OPPOSITE[towards], true) ? 1 : 0;
                }
            }
            assertEquals(0, holes, where + ", level " + level + " beside " + coarse.level + ": holes");
        }
    }

    /** A mesh's quads of stone. */
    private int stone(NodeMesh mesh) {
        int quads = 0;
        for (int q = 0; q < mesh.quadCount; q++) {
            quads += NodeMesh.paletteState(mesh.palette[NodeMesh.quadPalette(mesh.quads[q * 2 + 1])]) == store.nodes.stoneId() ? 1 : 0;
        }
        return quads;
    }

    private Level[] levels(String where) {
        Level[] levels = new Level[Node.LEVELS];
        for (int level = levels.length - 1; level >= 0; level--) {
            levels[level] = new Level(level, levels);
            if (level < 5) {
                // Further up the land is smaller than a node
                levels[level].assertNodesAgree(where);
            }
            if (level < levels.length - 1) {
                levels[level].assertMeets(levels[level + 1], true, where);
                levels[level].assertMeets(levels[level + 1], false, where);
            }
        }
        return levels;
    }

    @Test
    void thereIsNoStoneUnderAHighway() {
        // The chunks under it end inside a node, and at a node's side
        for (int z : new int[]{0, 16}) {
            for (int kind = 0; kind < 4; kind++) {
                boolean landEnds = (kind & 1) == 0;
                boolean litFromTheNearSide = (kind & 2) == 0;
                String where = "highway at " + z + (landEnds ? " where the land ends" : " beside lit land") + (litFromTheNearSide ? ", lit from the near side" : "");
                build(Land.highway(z, landEnds, litFromTheNearSide), "highway" + z + kind);
                for (Level level : levels(where)) {
                    assertEquals(0, level.stone(), where + ", level " + level.level + ": quads of stone");
                }
                store.nodes.close();
            }
        }
    }

    /** Daylight comes 14 blocks in from the sides of a hall, and its middle is dark: one looks through it all the same. */
    @Test
    void thereIsNoStoneInAHall() {
        for (int height : new int[]{14, 40}) {
            build(hall(70, height), "hall" + height);
            Level[] levels = levels("hall " + height + " high");
            // Further up the land beside it is too narrow
            for (Level level : Arrays.copyOf(levels, 5)) {
                assertEquals(0, level.stone(), "hall " + height + " high, level " + level.level + ": quads of stone");
            }
            store.nodes.close();
        }
    }

    /** A hall is meshed before the coarser level is there that says it is one: its nodes are meshed again then. */
    @Test
    void aHallOpensOnceItsCoarserLevelIsBuilt() throws Exception {
        store(hall(70, 40), "late");
        FarResidency residency = new FarResidency(store.nodes, new FarMesher(), () -> {
        });
        residency.camera(new FarCamera(0, 80, 0, 1000, 256, 1, false, 0, 1 << 24));
        Map<Long, NodeMesh> held = new HashMap<>();
        settle(residency, held);
        assertTrue(held.values().stream().mapToInt(DecksTest.this::stone).sum() > 0, "quads of stone while only level 0 is there");
        store.pass(60);
        settle(residency, held);
        assertEquals(0, held.values().stream().mapToInt(DecksTest.this::stone).sum(), "quads of stone");
        residency.close();
        store.nodes.close();
    }

    /** Lets the worker and the mesher finish, and takes what they sent. */
    private static void settle(FarResidency residency, Map<Long, NodeMesh> held) throws InterruptedException {
        for (int i = 0; i < 60_000 && !(residency.nanosUntilWork() == Long.MAX_VALUE && residency.status().contains("(0 waiting for a mesh, 0 at the mesher)")); i++) {
            residency.pump(System.nanoTime());
            Thread.sleep(1);
        }
        assertEquals(Long.MAX_VALUE, residency.nanosUntilWork(), residency.status());
        Object item;
        while ((item = residency.outbox.poll()) != null) {
            if (item instanceof NodeMesh mesh) {
                held.put(mesh.key, mesh);
            } else {
                held.remove(((FarResidency.Drop) item).key());
            }
        }
    }

    /** A cavern stays closed, although daylight falls into it. */
    @Test
    void aCavernStaysClosed() {
        build(mountain(), "mountain");
        for (Level level : levels("mountain")) {
            assertEquals(Set.of(), level.opened, "level " + level.level + ": opened voxels");
            if (level.level < 3) {
                assertTrue(level.stone() > 0, "level " + level.level + ": quads of stone");
            }
        }
        store.nodes.close();
    }

    @Test
    void decksOfATownMeetTheirNeighbours() {
        for (int seed = 0; seed < 5; seed++) {
            build(Land.town(new Random(seed)), "town" + seed);
            levels("town " + seed);
            store.nodes.close();
        }
    }
}
