package com.rinkynooble.shaderscompanion.client.far;

import com.rinkynooble.shaderscompanion.client.game.ClientCalls;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.zip.DataFormatException;

/**
 * The mesh map, a check of the mesher without the GPU: one level's nodes over a square meshed on the worker
 * (the mesher's code, run inline), their up-facing quads of the main ranges rasterised top-down, one pixel per voxel
 * column, north up, coloured from the colour table ({@link StateColors}, the map colour while a state has none yet),
 * shaded by height against the pixel to the north (water by its depth), as {@link LodMap} does for the same square.
 * Each pixel is also checked against the store's voxels: the top voxel the mesher's rules draw an up face for (an
 * unknown voxel over a solid one hides it) must be the top quad's height and state; and against LodMap's own rule (the
 * top known voxel that isn't air or see-through by its map colour), whose expected differences are counted by cause.
 */
final class FarMeshMap {
    private static final int UNKNOWN_COLOUR = 0x3A3A3A;
    private static final int NONE = Integer.MIN_VALUE;
    private static final long OUTLINE_BYTES = 8L << 20;

    private final FarNodes store;
    private final int level;
    /** The square in voxels: its lowest corner and its size. */
    private final int x0;
    private final int z0;
    private final int width;
    private final int height;

    private final VoxelRules rules;
    private final NodeOutlines outlines = new NodeOutlines(OUTLINE_BYTES);
    private final NodeMesher mesher = new NodeMesher(outlines, new ArrayDeque<>());
    private final FarMesher.Pool pool = new FarMesher.Pool();
    private final RoofedSpace roofs;
    /** Map colours by state id ({@link LodMap#colour}). */
    private final int[] mapColours;

    // By pixel, x + width * z. The mesh: the top up face's height in voxels and its palette entry, and the highest up face that isn't water
    private final int[] meshTop;
    private final int[] meshEntry;
    private final int[] meshFloor;
    // The store by the mesher's rules: the top drawn voxel's height and id, the class of the voxel last looked at, whether one was hidden by an unknown one over it
    private final int[] expectTop;
    private final int[] expectId;
    private final int[] lastClass;
    private final boolean[] underUnknown;
    // LodMap's rule: the top known voxel that isn't air or see-through, its id (-1: none) and class
    private final int[] lodId;
    private final int[] lodClass;

    private int meshed;
    private int empty;
    private int absent;
    private long quads;
    private long upQuads;
    private long meshNanos;

    private FarMeshMap(FarNodes store, int level, int minX, int minZ, int widthX, int widthZ) {
        this.store = store;
        roofs = new RoofedSpace(store);
        this.level = level;
        int voxel = 1 << level;
        x0 = Math.floorDiv(minX, voxel);
        z0 = Math.floorDiv(minZ, voxel);
        width = Math.max(1, Math.floorDiv(minX + widthX - 1, voxel) - x0 + 1);
        height = Math.max(1, Math.floorDiv(minZ + widthZ - 1, voxel) - z0 + 1);
        // Water's and stone's ids first: they may be new, and the classes must cover them (as MeshJob.make)
        int water = store.waterId();
        int stone = store.stoneId();
        rules = new VoxelRules(store.meshClasses(), store.states.size(), store.caveFill, water, stone);
        mapColours = filled(rules.count(), -1);
        int pixels = width * height;
        meshTop = filled(pixels, NONE);
        meshEntry = new int[pixels];
        meshFloor = filled(pixels, NONE);
        expectTop = filled(pixels, NONE);
        expectId = new int[pixels];
        lastClass = filled(pixels, VoxelClass.AIR);
        underUnknown = new boolean[pixels];
        lodId = filled(pixels, -1);
        lodClass = new int[pixels];
    }

    private static int[] filled(int length, int value) {
        int[] out = new int[length];
        Arrays.fill(out, value);
        return out;
    }

    /** Writes the map of a level over the blocks from (minX, minZ), widthX by widthZ (whole voxels), to a PNG; returns a line for the chat. */
    static String write(FarNodes store, int level, int minX, int minZ, int widthX, int widthZ, Path file) throws IOException {
        long start = System.nanoTime();
        FarMeshMap map = new FarMeshMap(store, level, minX, minZ, widthX, widthZ);
        map.readNodes();
        String compared = map.compare();
        int[] pixels = new int[map.meshTop.length];
        int fromTable = map.paint(pixels);
        Files.createDirectories(file.getParent());
        ClientCalls.savePicture(pixels, map.width, file.toFile());
        return String.format("mesh map level %d: %d x %d voxels of %d blocks from %d, %d: %d nodes meshed (%d empty or uniform, %d not stored), %d quads (%d up), "
                        + "%.0f us a node; %s; %d%% coloured from the colour table; %.0f ms", level, map.width, map.height, 1 << level, minX, minZ, map.meshed, map.empty,
                map.absent, map.quads, map.upQuads, map.meshed == 0 ? 0.0 : map.meshNanos / 1.0e3 / map.meshed, compared,
                Math.round(100.0 * fromTable / pixels.length), (System.nanoTime() - start) / 1.0e6);
    }

    /** Every node of the square, each column from the top down: its mesh, then its voxels. */
    private void readNodes() throws IOException {
        int nodeBlocks = Node.SIZE << level;
        for (int nz = z0 >> 5; nz <= z0 + height - 1 >> 5; nz++) {
            for (int nx = x0 >> 5; nx <= x0 + width - 1 >> 5; nx++) {
                for (int ny = Math.floorDiv(store.maxY - 1, nodeBlocks); ny >= Math.floorDiv(store.minY, nodeBlocks); ny--) {
                    NodeMesh mesh = mesh(Node.key(level, nx, ny, nz));
                    if (mesh != null) {
                        takeUpFaces(mesh);
                    }
                    takeVoxels(store.read(level, nx, ny, nz), nx, ny, nz);
                }
            }
        }
    }

    private NodeMesh mesh(long key) throws IOException {
        MeshJob job = MeshJob.make(store, key, 0, other -> 0, outlines, roofs, pool);
        if (job == MeshJob.ABSENT || job == MeshJob.EMPTY) {
            absent += job == MeshJob.ABSENT ? 1 : 0;
            empty += job == MeshJob.EMPTY ? 1 : 0;
            return null;
        }
        long start = System.nanoTime();
        NodeMesh mesh;
        try {
            mesh = mesher.mesh(job);
        } catch (DataFormatException e) {
            throw new IOException(e);
        }
        meshNanos += System.nanoTime() - start;
        pool.give(job);
        meshed++;
        quads += mesh.quadCount;
        return mesh;
    }

    /** The pixel of a voxel column, or -1 outside the square. */
    private int pixel(int x, int z) {
        int px = x - x0;
        int pz = z - z0;
        return px < 0 || px >= width || pz < 0 || pz >= height ? -1 : px + width * pz;
    }

    /** Rasterises the up faces of a mesh's main range. */
    private void takeUpFaces(NodeMesh mesh) {
        int from = mesh.rangeStart[2];
        int to = from + mesh.rangeCount[2];
        upQuads += to - from;
        for (int q = from; q < to; q++) {
            int word = mesh.quads[q * 2];
            int entry = mesh.palette[NodeMesh.quadPalette(mesh.quads[q * 2 + 1])];
            boolean water = NodeMesh.paletteState(entry) == rules.water();
            int y = mesh.y * Node.SIZE + NodeMesh.quadY(word);
            for (int dz = 0; dz < NodeMesh.quadHeight(word); dz++) {
                for (int dx = 0; dx < NodeMesh.quadWidth(word); dx++) {
                    int p = pixel(mesh.x * Node.SIZE + NodeMesh.quadX(word) + dx, mesh.z * Node.SIZE + NodeMesh.quadZ(word) + dz);
                    if (p < 0) {
                        continue;
                    }
                    if (y > meshTop[p]) {
                        meshTop[p] = y;
                        meshEntry[p] = entry;
                    }
                    if (!water && y > meshFloor[p]) {
                        meshFloor[p] = y;
                    }
                }
            }
        }
    }

    /** Looks for the top voxels of the columns that have none yet in a node (null: not stored). */
    private void takeVoxels(Node node, int nx, int ny, int nz) {
        for (int column = 0; column < Node.SIZE * Node.SIZE; column++) {
            int lx = column & 31;
            int lz = column >> 5;
            int p = pixel(nx * Node.SIZE + lx, nz * Node.SIZE + lz);
            for (int ly = Node.SIZE - 1; p >= 0 && ly >= 0 && (expectTop[p] == NONE || lodId[p] < 0); ly--) {
                int y = ny * Node.SIZE + ly;
                int i = Node.index(lx, ly, lz);
                int id = node == null ? StateIds.UNKNOWN : node.state(i);
                int light = node == null ? 0 : node.light(i);
                if (id == StateIds.UNKNOWN && y << level >= store.maxY) {
                    // Above the build height: open sky, as the mesher takes it
                    id = StateIds.AIR;
                    light = 0xF0;
                }
                takeVoxel(p, y, id, rules.classOf(id, light));
            }
        }
    }

    /** The next voxel of a column, from the top. */
    private void takeVoxel(int p, int y, int id, int voxelClass) {
        if (expectTop[p] == NONE) {
            if (VoxelClass.face(voxelClass, lastClass[p])) {
                // The first whose up face is drawn
                expectTop[p] = y;
                expectId[p] = drawnAs(id, voxelClass);
            } else if (VoxelClass.draws(voxelClass) && lastClass[p] == VoxelClass.UNKNOWN) {
                underUnknown[p] = true;
            }
            lastClass[p] = voxelClass;
        }
        if (lodId[p] < 0 && id != StateIds.UNKNOWN && id != StateIds.AIR && LodMap.colour(store, id, mapColours) != LodMap.SEE_THROUGH) {
            lodId[p] = id;
            lodClass[p] = voxelClass;
        }
    }

    /** The state a voxel is drawn as. */
    private int drawnAs(int id, int voxelClass) {
        return voxelClass == VoxelClass.WATER ? rules.water() : voxelClass == VoxelClass.FILL ? rules.stone() : id;
    }

    /** Counts where the mesh agrees with the store's voxels and with LodMap's rule, and says it. */
    private String compare() {
        int match = 0;
        int missing = 0;
        int extra = 0;
        int otherHeight = 0;
        int otherState = 0;
        int unknownOver = 0;
        int lodSame = 0;
        int lodDecoration = 0;
        int lodSeeThrough = 0;
        int lodOther = 0;
        for (int p = 0; p < meshTop.length; p++) {
            unknownOver += underUnknown[p] ? 1 : 0;
            boolean drawn = meshTop[p] != NONE;
            int state = NodeMesh.paletteState(meshEntry[p]);
            if (!drawn && expectTop[p] != NONE) {
                missing++;
            } else if (drawn && expectTop[p] == NONE) {
                extra++;
            } else if (meshTop[p] != expectTop[p]) {
                otherHeight++;
            } else if (drawn && state != expectId[p]) {
                otherState++;
            } else {
                match++;
            }
            if (!drawn || lodId[p] < 0) {
                continue;
            }
            if (state == (lodClass[p] == VoxelClass.WATER ? rules.water() : lodId[p])) {
                lodSame++;
            } else if (lodClass[p] == VoxelClass.AIR) {
                lodDecoration++;
            } else if (LodMap.colour(store, state, mapColours) == LodMap.SEE_THROUGH) {
                lodSeeThrough++;
            } else {
                lodOther++;
            }
        }
        return String.format("against the store's voxels: %d of %d pixels agree, %d missing, %d extra, %d at another height, %d another state (%d under unknown); "
                        + "against LodMap's top: %d the same, %d decorations the mesh leaves out, %d see-through blocks LodMap looks through, %d other", match, meshTop.length,
                missing, extra, otherHeight, otherState, unknownOver, lodSame, lodDecoration, lodSeeThrough, lodOther);
    }

    /** Paints the mesh's top; returns how many pixels have their colour from the colour table. */
    private int paint(int[] pixels) {
        int fromTable = 0;
        for (int p = 0; p < pixels.length; p++) {
            int rgb;
            if (meshTop[p] == NONE) {
                rgb = expectTop[p] == NONE && lodId[p] < 0 ? UNKNOWN_COLOUR : 0;
            } else {
                int state = NodeMesh.paletteState(meshEntry[p]);
                int colour = StateColors.upColour(state, NodeMesh.paletteBiome(meshEntry[p]));
                if (colour >= 0) {
                    fromTable++;
                } else {
                    colour = LodMap.colour(store, state, mapColours);
                    colour = colour == LodMap.SEE_THROUGH ? LodMap.UNKNOWN_BLOCK_COLOUR : colour;
                }
                rgb = state == rules.water() ? LodMap.shadeWater(colour, meshFloor[p] == NONE ? 64 : meshTop[p] - meshFloor[p] << level)
                        : LodMap.shadeGround(colour, meshTop[p], p >= width ? meshTop[p - width] : NONE);
            }
            pixels[p] = LodMap.pixel(rgb);
        }
        return fromTable;
    }
}
