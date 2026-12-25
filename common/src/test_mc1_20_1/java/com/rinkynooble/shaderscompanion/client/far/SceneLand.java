package com.rinkynooble.shaderscompanion.client.far;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * {@link FarScene}'s land: hills, a sea, trees and glass towers; a highway along the end of the generated land, with the
 * last columns under it unlit; a tunnel without daylight, with lamps. Its nodes are meshed at every level as a store's are.
 */
final class SceneLand {
    static final int SEA = 62;
    private static final int DECK_X = 296;
    private static final int DECK_Y = 100;
    /** Nothing is generated from here on. */
    private static final int END_X = DECK_X + 24;

    static final int STONE = 2;
    static final int WATER = 3;
    static final int DIRT = 4;
    static final int GRASS_BLOCK = 5;
    static final int LEAVES = 6;
    static final int GLASS = 7;
    static final int GRASS = 8;
    static final int BRICKS = 9;
    /** By state id, with the classes below. */
    private static final BlockState[] BLOCKS = {null, Blocks.AIR.defaultBlockState(), Blocks.STONE.defaultBlockState(), Blocks.WATER.defaultBlockState(),
            Blocks.DIRT.defaultBlockState(), Blocks.GRASS_BLOCK.defaultBlockState(), Blocks.OAK_LEAVES.defaultBlockState(), Blocks.GLASS.defaultBlockState(),
            Blocks.GRASS.defaultBlockState(), Blocks.BRICKS.defaultBlockState()};
    private static final byte[] CLASSES = {VoxelClass.UNKNOWN, VoxelClass.AIR, VoxelClass.SOLID, VoxelClass.WATER | VoxelClass.TINTED | VoxelClass.TRANSLUCENT,
            VoxelClass.SOLID, VoxelClass.SOLID | VoxelClass.TINTED, VoxelClass.SHEER | VoxelClass.TINTED, VoxelClass.SHEER | VoxelClass.TRANSLUCENT,
            VoxelClass.AIR | VoxelClass.PLANT, VoxelClass.SOLID};
    private static final VoxelRules RULES = new VoxelRules(CLASSES, CLASSES.length, true, WATER, STONE);

    private final double phase;
    private final Map<Long, NodeOutline> outlines = new HashMap<>();
    private final NodeMesher mesher = new NodeMesher(new NodeOutlines(1 << 20), new ArrayDeque<>());

    /** @param phase tells one land from another */
    SceneLand(double phase) {
        this.phase = phase;
    }

    static int id(BlockState state) {
        return Arrays.asList(BLOCKS).indexOf(state);
    }

    static StateIds states() {
        StateIds states = new StateIds();
        for (int id = 2; id < BLOCKS.length; id++) {
            if (states.id(BLOCKS[id]) != id) {
                throw new IllegalStateException("state " + id);
            }
        }
        return states;
    }

    /** The highest block of the land there. */
    int height(int x, int z) {
        return (int) Math.floor(70 + 22 * Math.sin(x / 71.0 + phase) * Math.cos(z / 93.0) + 9 * Math.sin((x + z) / 23.0));
    }

    /** Whether no tree or glass is over the land there, nor within a few blocks. */
    boolean open(int x, int z) {
        for (int dx = -4; dx <= 4; dx += 2) {
            for (int dz = -4; dz <= 4; dz += 2) {
                int height = height(x + dx, z + dz);
                for (int y = height + 2; y < height + 14; y++) {
                    if (state(x + dx, y, z + dz, height) != StateIds.AIR) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    private static boolean tunnel(int x, int y, int z) {
        return x >= 60 && x < 260 && z >= -232 && z < -224 && y >= 48 && y < 56;
    }

    private static int state(int x, int y, int z, int height) {
        if (x >= END_X) {
            return StateIds.UNKNOWN;
        }
        if (x >= DECK_X && y >= DECK_Y && y < DECK_Y + 8) {
            return BRICKS;
        }
        if (tunnel(x, y, z)) {
            return StateIds.AIR;
        }
        if (y <= height) {
            return y < height - 3 ? STONE : y < height || height <= SEA ? DIRT : GRASS_BLOCK;
        }
        if (y <= SEA) {
            return WATER;
        }
        if (x >= DECK_X || height <= SEA + 1) {
            return StateIds.AIR;
        }
        int tx = Math.floorMod(x, 24) - 12;
        int tz = Math.floorMod(z, 24) - 12;
        long cell = Math.floorDiv(x, 24) * 7349L + Math.floorDiv(z, 24) * 9151L;
        if ((cell & 3) == 0 && y > height + 2 && y < height + 9 && tx * tx + tz * tz < 20) {
            return LEAVES;
        }
        if ((cell & 15) == 5 && y < height + 14 && Math.abs(tx) < 5 && Math.abs(tz) < 5) {
            return GLASS;
        }
        return y == height + 1 && (x * 31 + z * 17 & 7) == 0 ? GRASS : StateIds.AIR;
    }

    /** Sky light in the high nibble, the lamps' in the low one. */
    private static int light(int x, int y, int z, int height) {
        if (tunnel(x, y, z)) {
            return Math.max(0, 14 - Math.abs(Math.floorMod(x, 40) - 20));
        }
        int sky = y <= height ? 0 : y <= SEA ? Math.max(0, 15 - (SEA - y)) : x >= DECK_X && y < DECK_Y ? Math.max(0, 14 - (x - DECK_X)) : 15;
        return sky << 4;
    }

    /** A node's voxels, each what lies in its middle. */
    private void fill(long key, int[] states, byte[] lights) {
        int level = Node.keyLevel(key);
        int middle = (1 << level) / 2;
        for (int column = 0; column < 1024; column++) {
            int x = (Node.keyX(key) * 32 + (column & 31) << level) + middle;
            int z = (Node.keyZ(key) * 32 + (column >> 5) << level) + middle;
            int height = height(x, z);
            for (int ly = 0; ly < 32; ly++) {
                int y = (Node.keyY(key) * 32 + ly << level) + middle;
                states[ly << 10 | column] = state(x, y, z, height);
                lights[ly << 10 | column] = (byte) light(x, y, z, height);
            }
        }
    }

    private NodeOutline outline(long key) {
        return outlines.computeIfAbsent(key, k -> {
            int[] states = new int[Node.VOXELS];
            byte[] lights = new byte[Node.VOXELS];
            fill(key, states, lights);
            return NodeOutline.of(RULES, Node.keyLevel(key), states, lights, Node.SIZE, null);
        });
    }

    private NodeMesh mesh(long key, boolean caves) throws Exception {
        MeshJob job = new MeshJob(key, 1);
        job.state = new int[Node.VOXELS];
        job.light = new byte[Node.VOXELS];
        fill(key, job.state, job.light);
        job.uniformBiome = (short) (1 + (Node.keyX(key) & 1));
        job.rules = RULES;
        job.caves = caves;
        for (int i = 0; i < job.neighbours.length; i++) {
            if (i != MeshJob.SELF) {
                job.neighbours[i] = outline(Node.key(job.level, Node.keyX(key) + i % 3 - 1, Node.keyY(key) + i / 9 - 1, Node.keyZ(key) + i / 3 % 3 - 1));
            }
        }
        return mesher.mesh(job);
    }

    /** The meshes the residency would hold for these cameras. */
    Long2ObjectOpenHashMap<NodeMesh> meshes(FarCamera... cameras) throws Exception {
        Map<Long, Boolean> wanted = new LinkedHashMap<>();
        for (FarCamera camera : cameras) {
            FarRings.visit(camera, -64, 320, (key, level, distance, enters, caves) -> {
                if (enters) {
                    wanted.merge(key, caves, Boolean::logicalOr);
                }
            });
        }
        Long2ObjectOpenHashMap<NodeMesh> out = new Long2ObjectOpenHashMap<>();
        for (Map.Entry<Long, Boolean> node : wanted.entrySet()) {
            NodeMesh mesh = mesh(node.getKey(), node.getValue());
            if (!mesh.empty()) {
                out.put(mesh.key, mesh);
            }
        }
        return out;
    }
}
