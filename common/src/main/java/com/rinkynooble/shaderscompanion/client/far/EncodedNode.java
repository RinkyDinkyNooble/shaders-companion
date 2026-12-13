package com.rinkynooble.shaderscompanion.client.far;

/**
 * A node as it is stored: its blob ({@link NodeCodec}), or for a node of one state, light and biome those three values
 * ({@link #blob} null), and at level 0 the hashes of its eight sections. For those waiting to be written: {@link
 * #octants}, the ones that changed since it was last written ({@link StoreJournal}), and {@link #partial}, made while
 * the copy stored before couldn't be read, so that what it doesn't know is filled from that copy ({@link StoredNodes}).
 */
record EncodedNode(byte[] blob, int uniformState, byte uniformLight, short uniformBiome, long[] hashes, int octants, boolean partial) {
    /** Memory it takes while it waits to be written. */
    long bytes() {
        return 96 + (blob != null ? blob.length : 0);
    }
}
