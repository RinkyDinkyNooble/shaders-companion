package com.rinkynooble.shaderscompanion.client.far;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Random;

/** Nodes made from random numbers, and the comparison of two nodes voxel by voxel. */
final class TestNodes {
    /** How a node's light varies: one value, only the sky light, or sky and block light. */
    enum Light {
        UNIFORM,
        SKY,
        BOTH
    }

    private TestNodes() {
    }

    /** A node of {@code states} different state ids and {@code biomes} biome ids (each at least once); one of either leaves its array out. */
    static Node random(Random random, int level, int x, int y, int z, int states, int biomes, Light light) {
        Node node = new Node(level, x, y, z);
        int firstState = random.nextInt(100);
        if (states == 1 && light == Light.UNIFORM) {
            node.uniformState = firstState;
            node.uniformLight = (byte) random.nextInt(256);
        } else {
            node.state = new int[Node.VOXELS];
            node.light = new byte[Node.VOXELS];
            int sky = random.nextInt(16);
            int block = random.nextInt(16);
            for (int i = 0; i < Node.VOXELS; i++) {
                // Ids spaced apart, so an index taken for an id shows
                node.state[i] = firstState + 3 * (i < states ? i : random.nextInt(states));
                int s = light == Light.UNIFORM ? sky : random.nextInt(16);
                int b = light == Light.BOTH ? random.nextInt(16) : block;
                node.light[i] = (byte) (s << 4 | b);
            }
        }
        int firstBiome = random.nextInt(50);
        if (biomes == 1) {
            node.uniformBiome = (short) firstBiome;
        } else {
            node.biome = new short[Node.BIOME_CELLS];
            for (int i = 0; i < Node.BIOME_CELLS; i++) {
                node.biome[i] = (short) (firstBiome + 2 * (i < biomes ? i : random.nextInt(biomes)));
            }
        }
        node.known = known(node);
        if (level == 0) {
            for (int i = 0; i < 8; i++) {
                node.sectionHash[i] = random.nextLong();
            }
        }
        return node;
    }

    static int known(Node node) {
        int known = 0;
        for (int i = 0; i < Node.VOXELS; i++) {
            known += node.state(i) != StateIds.UNKNOWN ? 1 : 0;
        }
        return known;
    }

    /** Both nodes hold the same voxels, light, biomes and count of known voxels (whichever of them is compact). */
    static void assertSame(Node expected, Node actual) {
        for (int i = 0; i < Node.VOXELS; i++) {
            if (expected.state(i) != actual.state(i) || expected.light(i) != actual.light(i)) {
                assertEquals(expected.state(i) + " lit " + expected.light(i), actual.state(i) + " lit " + actual.light(i), "voxel " + i);
            }
        }
        for (int i = 0; i < Node.BIOME_CELLS; i++) {
            if (expected.biome(i) != actual.biome(i)) {
                assertEquals(expected.biome(i), actual.biome(i), "biome cell " + i);
            }
        }
        assertEquals(expected.known, actual.known, "known voxels");
    }
}
