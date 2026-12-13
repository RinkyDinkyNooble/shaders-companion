package com.rinkynooble.shaderscompanion.client.far;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import java.util.Queue;
import java.util.zip.DataFormatException;

/** The outlines of the nodes around a mesh job's: as the job has them, kept ({@link NodeOutlines}), or decoded here. One thread's. */
final class OutlineReader {
    /** Damaged neighbours the log names. */
    private static final int DAMAGED_LOGGED = 16;

    private final NodeCodec codec;
    private final NodeOutlines outlines;
    private final Queue<Long> damaged;
    private final int[] state = new int[Node.VOXELS];
    private final byte[] light = new byte[Node.VOXELS];
    private final short[] biome = new short[Node.BIOME_CELLS];
    private int damagedLogged;
    /** Blobs decoded, for the statistics. */
    long decodes;

    /** {@code damaged} takes the keys of nodes whose blobs don't decode. */
    OutlineReader(NodeCodec codec, NodeOutlines outlines, Queue<Long> damaged) {
        this.codec = codec;
        this.outlines = outlines;
        this.damaged = damaged;
    }

    /** Fills in the outlines of the nodes around a job's, by {@link MeshJob#around}. */
    void read(MeshJob job, NodeOutline[] around) {
        for (int i = 0; i < around.length; i++) {
            if (i != MeshJob.SELF) {
                around[i] = job.neighbours[i] instanceof MeshJob.Blob blob ? decode(blob, job) : (NodeOutline) job.neighbours[i];
            }
        }
    }

    /** A stored node's outline. One that doesn't decode (damaged on disk) counts as unknown terrain, so only its own node stays without a mesh. */
    private NodeOutline decode(MeshJob.Blob blob, MeshJob job) {
        // Another job may have brought the same blob
        NodeOutline kept = outlines.get(blob.key(), blob.stamp());
        if (kept != null) {
            return kept;
        }
        long key = blob.key();
        Node node = new Node(Node.keyLevel(key), Node.keyX(key), Node.keyY(key), Node.keyZ(key));
        try {
            codec.decodeInto(blob.blob(), node, state, light, biome);
        } catch (DataFormatException | RuntimeException e) {
            damaged.add(key);
            if (damagedLogged < DAMAGED_LOGGED) {
                damagedLogged++;
                ShadersCompanion.LOGGER.warn("Shaders Companion far mesher: node {} {} {} at level {} doesn't decode ({}); its neighbours take it as unknown{}",
                        node.x, node.y, node.z, node.level, e.toString(), damagedLogged == DAMAGED_LOGGED ? " (no more such lines)" : "");
            }
            return NodeOutline.UNKNOWN;
        }
        decodes++;
        NodeOutline outline = node.state == null ? NodeOutline.uniform(job.rules, node.level, node.uniformState, node.uniformLight)
                : NodeOutline.of(job.rules, node.level, node.state, node.light, NodeSides.skyRow(node.level, node.y, job.buildHeight), null);
        outlines.put(key, blob.stamp(), outline);
        return outline;
    }
}
