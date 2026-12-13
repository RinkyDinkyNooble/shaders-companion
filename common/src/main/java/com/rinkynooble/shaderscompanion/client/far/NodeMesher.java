package com.rinkynooble.shaderscompanion.client.far;

import java.util.Arrays;
import java.util.Queue;
import java.util.zip.DataFormatException;

/**
 * Turns a {@link MeshJob} into a {@link NodeMesh}: finds the faces between the node's voxels and towards its neighbours'
 * face layers by their classes ({@link VoxelClass}), slice by slice, and merges them ({@link QuadBuilder}). One per
 * thread (the mesher thread, and the worker for the mesh map), with its scratch arrays and the neighbours' layers it
 * has decoded.
 * <p>
 * A face on the node's side whose neighbour voxel (same level) hides it is a seam face ({@link NodeMesh}, "Border
 * ranges"), kept only where that neighbour voxel is within {@link #SEAM_REACH} voxels of an open one (air or water) in
 * the neighbour's face layer, so a solid underground border has no seam faces at all.
 */
final class NodeMesher {
    /** Seam faces only where the neighbour's voxel is this close (in its face layer) to an open one. */
    static final int SEAM_REACH = 2;
    /** How far into dark air, in blocks, the light of unknown terrain beside it might have reached (sky light's 14). */
    private static final int UNKNOWN_REACH = 14;

    private final NodeCodec codec = new NodeCodec(NodeCodec.DEFAULT_LEVEL);
    private final NeighbourLayers neighbours;
    private final QuadBuilder quads = new QuadBuilder();
    private final int[] ownState = new int[Node.VOXELS];
    private final byte[] ownLight = new byte[Node.VOXELS];
    private final short[] ownBiome = new short[Node.BIOME_CELLS];
    /** The voxels' classes. */
    private final byte[] cls = new byte[Node.VOXELS];
    /** Per voxel its palette index + 1 (0: none yet). */
    private final int[] paletteOf = new int[Node.VOXELS];
    /** Voxels per slice that are drawn, and that hide every face in front of them, by axis (y, z, x) * 32 + slice. */
    private final int[] drawn = new int[96];
    private final int[] hiding = new int[96];
    private final short[][] layers = new short[6][];
    private final int[] faces = new int[1024];
    private final int[] seams = new int[1024];
    private final int[] exposed = new int[1024];
    private final int[] exposedTmp = new int[1024];
    /** {@link #openBrokenDark}: the voxels reached, and each one's distance in voxels from where it starts. */
    private final int[] queue = new int[Node.VOXELS];
    private final byte[] depth = new byte[Node.VOXELS];
    // The job at hand
    private VoxelRules rules;
    private int level;
    private int[] state;
    private byte[] light;
    private short[] biome;
    private short uniformBiome;
    /** {@link #openBrokenDark} opened dark air. */
    private boolean opened;
    /** It met dark air beside air lit more than the world's light allows. */
    private boolean brokenLight;
    /** The node's own blobs decoded (the neighbours' are {@link NeighbourLayers}'). */
    private long decodes;
    /** Dark air voxels left open. */
    private long openedVoxels;

    /** {@code damaged} takes the keys of neighbours whose blobs don't decode. */
    NodeMesher(long maxCacheBytes, Queue<Long> damaged) {
        neighbours = new NeighbourLayers(codec, maxCacheBytes, damaged);
    }

    /** Blobs decoded, neighbours' layers found in the cache and not, dark air voxels left open. */
    long[] statistics() {
        return new long[]{decodes + neighbours.decodes, neighbours.hits, neighbours.misses, openedVoxels};
    }

    NodeMesh mesh(MeshJob job) throws DataFormatException {
        long start = System.nanoTime();
        rules = job.rules;
        level = job.level;
        boolean uniform = !load(job);
        if (uniform) {
            int c = rules.classOf(state[0], light[0]);
            Arrays.fill(cls, (byte) c);
            Arrays.fill(drawn, VoxelClass.draws(c) ? 1024 : 0);
            Arrays.fill(hiding, VoxelClass.hides(c) ? 1024 : 0);
        } else {
            classify();
        }
        for (int d = 0; d < 6; d++) {
            layers[d] = job.neighbours[d] instanceof MeshJob.Blob blob ? neighbours.of(blob, NodeSides.OPPOSITE[d], rules, job.buildHeight) : (short[]) job.neighbours[d];
        }
        brokenLight = false;
        opened = false;
        if (rules.fill() && !uniform) {
            openBrokenDark();
        }
        Arrays.fill(paletteOf, 0);
        quads.clear();
        int[] rangeStart = new int[NodeMesh.RANGES];
        int[] rangeCount = new int[NodeMesh.RANGES];
        int[] rangeOpaque = new int[NodeMesh.RANGES];
        for (int d = 0; d < 6; d++) {
            rangeStart[2 * d] = quads.count();
            boolean seam = faces(d, uniform);
            if (opened) {
                closeOpened(NodeSides.OPPOSITE[d]);
            }
            endRange(2 * d, rangeStart, rangeCount, rangeOpaque);
            rangeStart[2 * d + 1] = quads.count();
            if (seam) {
                quads.merge(seams, d, NodeSides.border(d), false);
            }
            endRange(2 * d + 1, rangeStart, rangeCount, rangeOpaque);
        }
        int[] caves = new int[NodeMesh.CAVES];
        if (rules.fill() && job.caves) {
            caves(caves);
        }
        NodeMesh mesh = new NodeMesh(job.key, job.version, quads.quads(), quads.count(), rangeStart, rangeCount, rangeOpaque, caves, quads.palette(), quads.box(),
                System.nanoTime() - start, quads.dark());
        state = null;
        light = null;
        biome = null;
        return mesh;
    }

    private void endRange(int range, int[] start, int[] count, int[] opaque) {
        count[range] = quads.count() - start[range];
        opaque[range] = quads.opaqueFirst(start[range], rules);
    }

    /** Sets the job's voxels, light and biomes, decoded if need be; false when they are one state and light throughout. */
    private boolean load(MeshJob job) throws DataFormatException {
        Node node = new Node(job.level, Node.keyX(job.key), Node.keyY(job.key), Node.keyZ(job.key));
        if (job.blob != null) {
            codec.decodeInto(job.blob.blob(), node, ownState, ownLight, ownBiome);
            decodes++;
        } else {
            node.state = job.state;
            node.light = job.light;
            node.biome = job.biome;
            node.uniformState = job.uniformState;
            node.uniformLight = job.uniformLight;
            node.uniformBiome = job.uniformBiome;
        }
        if (job.blob != null) {
            // Its faces for the neighbours meshed after it
            neighbours.keep(node, job.blob.stamp(), rules, job.buildHeight);
        }
        biome = node.biome;
        uniformBiome = node.uniformBiome;
        if (node.state == null) {
            Arrays.fill(ownState, node.uniformState);
            Arrays.fill(ownLight, node.uniformLight);
            state = ownState;
            light = ownLight;
            return false;
        }
        state = node.state;
        light = node.light;
        for (int i = NodeSides.skyRow(level, node.y, job.buildHeight) << 10; i < Node.VOXELS; i++) {
            if (state[i] == StateIds.UNKNOWN) {
                state[i] = StateIds.AIR;
                light[i] = (byte) 0xF0;
            }
        }
        return true;
    }

    /** The voxels' classes, and how many of each slice are drawn and hide. */
    private void classify() {
        Arrays.fill(drawn, 0);
        Arrays.fill(hiding, 0);
        for (int i = 0; i < Node.VOXELS; i++) {
            int c = rules.classOf(state[i], light[i]);
            cls[i] = (byte) c;
            count(i, c, 1);
        }
    }

    private void count(int i, int c, int change) {
        if (VoxelClass.draws(c)) {
            drawn[i >> 10] += change;
            drawn[32 + (i >> 5 & 31)] += change;
            drawn[64 + (i & 31)] += change;
        }
        if (VoxelClass.hides(c)) {
            hiding[i >> 10] += change;
            hiding[32 + (i >> 5 & 31)] += change;
            hiding[64 + (i & 31)] += change;
        }
    }

    // Dark air whose light is broken

    /**
     * Filled dark air whose light the world left broken goes back to air, within sky light's reach of where it is
     * broken: at the edge of generated land the game keeps a chunk complete beside one it hasn't lit yet, and that
     * chunk's light from that side never came in (a highway's deck along such a chunk row is dark under its open side,
     * and would be closed with a stone wall). The store repairs that light only from a neighbour section in memory at
     * the time ({@link SkyRepair}), so it can be left broken beside a neighbour that is stored, and it can't be repaired
     * from one that isn't. It starts at filled voxels with, beside them horizontally, an unknown voxel (unknown below is
     * the world's bottom, not unlit terrain; once the neighbour is stored, this node is meshed again with it) or air lit
     * more than the dark voxel could sit beside ({@link #brokenBeside}), and reaches as far as sky light does
     * ({@link #UNKNOWN_REACH} blocks, in this level's voxels, at least one) through filled voxels of this node; the
     * neighbours know nothing of it ({@link #closeOpened}).
     */
    private void openBrokenDark() {
        int reach = Math.max(1, (UNKNOWN_REACH + (1 << level) - 1) >> level);
        // Sky light drops by at most 1 a block through air: dark air can't sit beside air lit 2 or more at level 0;
        // a coarser voxel holds the brightest of its children, up to its size further on (none from level 3)
        int lit = 2 << level;
        int tail = 0;
        for (int i = 0; i < Node.VOXELS; i++) {
            if (cls[i] != VoxelClass.FILL) {
                continue;
            }
            boolean broken = false;
            for (int d = 2; d < 6; d++) {
                // Every side looked at, for brokenLight
                broken |= brokenBeside(i, d, lit);
            }
            if (broken) {
                // Opened once all are found, so none counts as open beside another
                depth[i] = 1;
                queue[tail++] = i;
            }
        }
        for (int k = 0; k < tail; k++) {
            open(queue[k]);
        }
        for (int head = 0; head < tail; head++) {
            int i = queue[head];
            int next = depth[i] + 1;
            if (next > reach) {
                continue;
            }
            for (int d = 0; d < 6; d++) {
                int beside = beside(i, d);
                if (beside >= 0 && cls[beside] == VoxelClass.FILL) {
                    open(beside);
                    depth[beside] = (byte) next;
                    queue[tail++] = beside;
                }
            }
        }
        openedVoxels += tail;
        opened = tail > 0;
    }

    /** The voxel beside one in a direction, or -1 outside the node. */
    private static int beside(int i, int d) {
        int along = NodeSides.along(d);
        int at = i / along & 31;
        return (d & 1) == 1 ? at < 31 ? i + along : -1 : at > 0 ? i - along : -1;
    }

    /**
     * Whether a filled voxel's horizontal neighbour is unknown, or air with sky light {@code lit} or more, which dark air
     * can't sit beside where the world's light is right ({@link #brokenLight} then).
     */
    private boolean brokenBeside(int i, int d, int lit) {
        int beside = beside(i, d);
        int c;
        int l;
        if (beside >= 0) {
            c = cls[beside];
            l = light[beside];
        } else {
            // Side layers: u is x (z sides) or z (x sides), v is y
            int value = layerAt(d, (i >> 10) * 32 + (d < 4 ? i & 31 : i >> 5 & 31));
            c = VoxelRules.layerClass(value);
            l = VoxelRules.layerLight(value);
        }
        if (c == VoxelClass.AIR && (l & 0xF0) >> 4 >= lit) {
            brokenLight = true;
            return true;
        }
        return c == VoxelClass.UNKNOWN;
    }

    private int layerAt(int d, int m) {
        short[] layer = layers[d];
        return layer.length == 1 ? layer[0] : layer[m];
    }

    /** A filled voxel back to air: no longer drawn, no longer hiding the faces behind it. */
    private void open(int i) {
        cls[i] = VoxelClass.AIR;
        count(i, VoxelClass.FILL, -1);
    }

    /** Whether a voxel is dark air that was opened (dark air is filled otherwise, wherever anything is). */
    private boolean opened(int i) {
        return cls[i] == VoxelClass.AIR && (light[i] & 0xF0) == 0;
    }

    /**
     * The opened air's end on one side of the node: the neighbour takes it as filled and draws no face towards it, so
     * the inside of the opened voxels does, in stone, unless the neighbour's voxel is open too (or unknown: no walls
     * into the void).
     */
    private void closeOpened(int side) {
        closeSide(side, true);
    }

    /** Adds the inside faces of the opened or the filled voxels on a side of the node that have a drawn voxel beyond. */
    private void closeSide(int side, boolean ofOpened) {
        int start = NodeSides.border(side) * NodeSides.along(side);
        boolean any = false;
        for (int m = 0; m < 1024; m++) {
            int i = start + (m & 31) * NodeSides.alongU(side) + (m >> 5) * NodeSides.alongV(side);
            faces[m] = QuadBuilder.NO_FACE;
            if ((ofOpened ? opened(i) : cls[i] == VoxelClass.FILL) && VoxelClass.draws(VoxelRules.layerClass(layerAt(side, m)))) {
                faces[m] = key(i, VoxelClass.FILL, light[i] & 0xFF);
                any = true;
            }
        }
        if (any) {
            quads.merge(faces, NodeSides.OPPOSITE[side], NodeSides.border(side), true);
        }
    }

    // Faces

    /** The faces of one direction, added as quads, and the border slice's seam faces into {@link #seams}: whether there are any. */
    private boolean faces(int d, boolean uniform) {
        int along = NodeSides.along(d);
        int alongU = NodeSides.alongU(d);
        int alongV = NodeSides.alongV(d);
        int sign = (d & 1) == 1 ? 1 : -1;
        int slices = (d >> 1) * 32;
        short[] layer = layers[d];
        // Level 0's up faces: whether a plant stands on the face (the voxel in front)
        boolean plants = d == 1 && level == 0;
        boolean anySeam = false;
        for (int slice = 0; slice < 32; slice++) {
            if (drawn[slices + slice] == 0) {
                continue;
            }
            boolean atBorder = slice == NodeSides.border(d);
            if (atBorder) {
                if (layer.length == 1 && VoxelClass.hides(VoxelRules.layerClass(layer[0]))) {
                    // A neighbour face that hides everything, and no open voxel in it for seam faces
                    continue;
                }
                Arrays.fill(seams, QuadBuilder.NO_FACE);
            } else if (uniform || hiding[slices + slice + sign] == 1024) {
                // One class throughout: no faces inside; or the slice in front hides every face (solid rock, filled caves)
                continue;
            }
            boolean exposedReady = false;
            boolean any = false;
            for (int v = 0; v < 32; v++) {
                int row = slice * along + v * alongV;
                for (int u = 0; u < 32; u++) {
                    int i = row + u * alongU;
                    int m = v * 32 + u;
                    faces[m] = QuadBuilder.NO_FACE;
                    int self = cls[i];
                    if (!VoxelClass.draws(self)) {
                        continue;
                    }
                    int front;
                    int frontLight;
                    boolean planted;
                    if (atBorder) {
                        int value = layer.length == 1 ? layer[0] : layer[m];
                        front = VoxelRules.layerClass(value);
                        frontLight = VoxelRules.layerLight(value);
                        planted = plants && VoxelRules.layerPlant(value);
                    } else {
                        int j = i + sign * along;
                        front = cls[j];
                        frontLight = light[j] & 0xFF;
                        planted = plants && rules.has(state[j], VoxelClass.PLANT);
                    }
                    if (VoxelClass.face(self, front)) {
                        faces[m] = key(i, self, frontLight) | (planted ? NodeMesh.PLANTED : 0);
                        any = true;
                    } else if (atBorder && VoxelClass.seam(self, front)) {
                        if (!exposedReady) {
                            exposure(layer);
                            exposedReady = true;
                        }
                        if (exposed[m] >= 0) {
                            seams[m] = key(i, self, exposed[m]);
                            anySeam = true;
                        }
                    }
                }
            }
            if (any) {
                quads.merge(faces, d, slice, false);
            }
        }
        return anySeam;
    }

    /**
     * Per voxel of a neighbour's face layer: the brightest light of an open voxel (air or water) within
     * {@link #SEAM_REACH} of it, or -1 when there is none (no seam face there).
     */
    private void exposure(short[] layer) {
        for (int m = 0; m < 1024; m++) {
            int value = layer.length == 1 ? layer[0] : layer[m];
            int c = VoxelRules.layerClass(value);
            exposedTmp[m] = c == VoxelClass.AIR || c == VoxelClass.WATER ? VoxelRules.layerLight(value) : -1;
        }
        // A max filter along u, then along v
        spread(exposedTmp, exposed, 1);
        System.arraycopy(exposed, 0, exposedTmp, 0, 1024);
        spread(exposedTmp, exposed, 32);
    }

    private static void spread(int[] from, int[] to, int step) {
        for (int m = 0; m < 1024; m++) {
            int at = m / step & 31;
            int best = -1;
            for (int q = Math.max(-at, -SEAM_REACH); q <= Math.min(31 - at, SEAM_REACH); q++) {
                best = Math.max(best, from[m + q * step]);
            }
            to[m] = best;
        }
    }

    /** A face's merge key, its second quad word: the voxel's palette index and the light in front. */
    private int key(int i, int self, int faceLight) {
        if (paletteOf[i] == 0) {
            int s = self == VoxelClass.WATER ? rules.water() : self == VoxelClass.FILL ? rules.stone() : state[i];
            int b = 0;
            if (rules.has(s, VoxelClass.TINTED)) {
                b = biome != null ? biome[Node.biomeIndex((i & 31) >> 2, i >> 12, (i >> 5 & 31) >> 2)] : uniformBiome;
            }
            paletteOf[i] = quads.paletteIndex(s, b) + 1;
        }
        return NodeMesh.word1(paletteOf[i] - 1, faceLight);
    }

    // Caves

    /**
     * The node's caves ({@link NodeMesh#caves}, whose numbers go into out): the walls of all directions, the opaque ones
     * first, then each side's ends.
     */
    private void caves(int[] out) {
        out[0] = quads.count();
        if (!anyDark()) {
            return;
        }
        for (int d = 0; d < 6; d++) {
            caveWalls(d);
        }
        out[1] = quads.count() - out[0];
        out[2] = quads.opaqueFirst(out[0], rules);
        for (int d = 0; d < 6; d++) {
            int from = quads.count();
            // The inside of the filled voxels there, but for those with lit air beyond (a cave mouth: the view goes out
            // through it) or unknown terrain (closed with the walls); opened ones are closed already
            closeSide(d, false);
            out[3 + d] = quads.count() - from;
        }
    }

    private boolean anyDark() {
        for (int i = 0; i < Node.VOXELS; i++) {
            if (dark(i)) {
                return true;
            }
        }
        for (short[] layer : layers) {
            for (short value : layer) {
                if (VoxelRules.layerClass(value) == VoxelClass.FILL) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Whether a voxel is dark air a cave's view passes through: filled, or left open beside unknown terrain
     * ({@link #openBrokenDark}), but not where the light is broken (a bridge's dark underside, not a cave).
     */
    private boolean dark(int i) {
        return cls[i] == VoxelClass.FILL || opened(i) && !brokenLight;
    }

    /**
     * The caves' walls of one direction: the faces towards filled air that the voxels would show towards open air, and
     * the inside of dark voxels that have unknown terrain on this side (looking the other way).
     */
    private void caveWalls(int d) {
        int along = NodeSides.along(d);
        int sign = (d & 1) == 1 ? 1 : -1;
        for (int slice = 0; slice < 32; slice++) {
            boolean atBorder = slice == NodeSides.border(d);
            boolean walls = false;
            boolean ends = false;
            for (int m = 0; m < 1024; m++) {
                int i = slice * along + (m & 31) * NodeSides.alongU(d) + (m >> 5) * NodeSides.alongV(d);
                faces[m] = QuadBuilder.NO_FACE;
                seams[m] = QuadBuilder.NO_FACE;
                int front;
                int frontLight;
                if (atBorder) {
                    int value = layerAt(d, m);
                    front = VoxelRules.layerClass(value);
                    frontLight = VoxelRules.layerLight(value);
                } else {
                    front = cls[i + sign * along];
                    frontLight = light[i + sign * along] & 0xFF;
                }
                int self = cls[i];
                if (front == VoxelClass.FILL && self != VoxelClass.FILL && VoxelClass.face(self, VoxelClass.AIR)) {
                    faces[m] = key(i, self, frontLight);
                    walls = true;
                } else if (front == VoxelClass.UNKNOWN && dark(i)) {
                    seams[m] = key(i, VoxelClass.FILL, light[i] & 0xFF);
                    ends = true;
                }
            }
            if (walls) {
                quads.merge(faces, d, slice, false);
            }
            if (ends) {
                quads.merge(seams, NodeSides.OPPOSITE[d], slice, true);
            }
        }
    }
}
