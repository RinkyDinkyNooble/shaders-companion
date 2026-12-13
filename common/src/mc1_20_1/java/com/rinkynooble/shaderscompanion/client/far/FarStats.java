package com.rinkynooble.shaderscompanion.client.far;

import java.util.ArrayList;
import java.util.List;

/** The {@code /shaderscompanion lod stats} lines, worked out on the worker from its store. */
final class FarStats {
    private FarStats() {
    }

    static String[] lines(FarNodes store, long sectionsCaptured, double mainMicrosPerSection) {
        List<String> lines = new ArrayList<>();
        long explored = Math.max(1, store.explored.size());
        StoredNodes stored = store.stored;
        FarDisk disk = stored.disk;
        lines.add(String.format("Far store %s %s: %d sections stored in %d chunk columns (this session %d new, %d changed, %d unchanged, %d of them by the stored hash "
                        + "alone; %d copied), %d block states, %d biomes", store.world, store.dimension, store.sectionsStored, store.explored.size(), store.sessionNew,
                store.sessionChanged, store.sessionUnchanged, store.unchangedOnDisk, sectionsCaptured, store.states.size() - 2, store.biomes.size() - 1));
        lines.add(String.format("Changed sections: %d with other block states, %d only the light, %d only the biomes; %d voxels left out (farHiddenBlocks); %d broken sections left out", store.changedStates,
                store.changedLightOnly, store.changedBiomesOnly, store.section.hiddenByConfig, store.sectionsBroken));
        lines.add(String.format("Hidden voxels: %d sections looked at, %d voxels replaced (%.0f a section), %d more in the faces of sections next to new ones, "
                        + "%.1f us a section; %d sections marked stale (a voxel next to them opened), %d of them stored again; node borders: %d face masks read "
                        + "from disk, %d kept as nodes left memory, %d reused", store.hiddenSections, store.hiddenReplaced, store.hiddenSections == 0 ? 0.0 : (double) store.hiddenReplaced / store.hiddenSections,
                store.hiddenLate, store.hiddenSections == 0 ? 0.0 : store.hiddenNanos / 1.0e3 / store.hiddenSections, store.staleMarked, store.staleRestored,
                store.faceMasks.reads, store.faceMasks.kept, store.faceMasks.hits));
        lines.add(String.format("Sky light repair: %d voxels raised in sections as stored, %d in stored sections next to them, %.1f us a section stored", store.skyRaised,
                store.skyRaisedNext, store.sectionsIngested == 0 ? 0.0 : store.skyNanos / 1.0e3 / store.sectionsIngested));
        lines.add(String.format("Time: main thread %.1f us a section copied; worker %.1f us a section stored, %.0f us a coarser node rebuilt (%.0f us an octant), %d rebuilds",
                mainMicrosPerSection, store.sectionsIngested == 0 ? 0.0 : store.ingestNanos / 1.0e3 / store.sectionsIngested,
                store.rebuilds == 0 ? 0.0 : store.rebuildNanos / 1.0e3 / store.rebuilds, store.folds == 0 ? 0.0 : store.foldNanos / 1.0e3 / store.folds, store.rebuilds));
        lines.add(String.format("Disk time: %.0f us a node encoded (%d), %.0f us decoded (%d), %.0f us read; %d batches written, %.0f nodes and %.1f ms each (at most %.1f ms)",
                stored.encodes == 0 ? 0.0 : stored.encodeNanos / 1.0e3 / stored.encodes, stored.encodes,
                stored.decodes == 0 ? 0.0 : stored.decodeNanos / 1.0e3 / stored.decodes, stored.decodes, stored.decodes == 0 ? 0.0 : stored.readNanos / 1.0e3 / stored.decodes,
                stored.batches, stored.batches == 0 ? 0.0 : (double) stored.batchNodes / stored.batches,
                stored.batches == 0 ? 0.0 : stored.writeNanos / 1.0e6 / stored.batches, stored.batchMaxNanos / 1.0e6));
        int[] inMemory = new int[Node.LEVELS];
        int[] full = new int[Node.LEVELS];
        int[] compactWithBiomes = new int[Node.LEVELS];
        int[] notStored = new int[Node.LEVELS];
        long[] knownVoxels = new long[Node.LEVELS];
        store.forEachNode(node -> {
            inMemory[node.level]++;
            knownVoxels[node.level] += node.known;
            if (!node.compact()) {
                full[node.level]++;
            } else if (node.biome != null) {
                compactWithBiomes[node.level]++;
            }
            if (!node.stored && node.known > 0) {
                notStored[node.level]++;
            }
        });
        long totalDisk = 0;
        for (int level = 0; level < Node.LEVELS; level++) {
            long blobs = disk == null ? 0 : disk.blobs[level];
            long uniform = disk == null ? 0 : disk.uniform[level];
            long blobBytes = disk == null ? 0 : disk.blobBytes[level];
            long fileBytes = disk == null ? 0 : disk.levelFileBytes[level];
            totalDisk += fileBytes;
            lines.add(String.format("Level %d (%d blocks a voxel): %d nodes stored (%d blobs averaging %.0f bytes, %d uniform), %.1f MB on disk in %d files "
                            + "(blobs %.1f MB; in 4 KiB sectors they would take %.1f MB), %.0f bytes on disk per explored chunk column; %d nodes in memory "
                            + "(%d full, %d compact, %d of them with biome arrays; %.0f%% of their voxels known)",
                    level, 1 << level, blobs + uniform + notStored[level], blobs, blobs == 0 ? 0.0 : (double) blobBytes / blobs, uniform, fileBytes / 1048576.0,
                    disk == null ? 0 : disk.levelFiles[level], blobBytes / 1048576.0, disk == null ? 0.0 : disk.sectorsLarge[level] * 4096 / 1048576.0,
                    (double) fileBytes / explored, inMemory[level], full[level], inMemory[level] - full[level], compactWithBiomes[level],
                    inMemory[level] == 0 ? 0.0 : 100.0 * knownVoxels[level] / ((double) inMemory[level] * Node.VOXELS)));
        }
        long lookups = store.hits + store.misses;
        lines.add(String.format("Memory: %d nodes, %.1f MB of %d MB (a full node %.0f KB, a compact one %d bytes, %d with a biome array); cache hit rate %.1f%% "
                        + "(%d lookups, %d read from disk, %d made new); %d nodes written; %d coarser nodes waiting to rebuild",
                store.cachedNodes(), store.bytesInMemory() / 1048576.0, store.cacheMb(), Node.FULL_BYTES / 1000.0, Node.COMPACT_BYTES,
                Node.COMPACT_BYTES + Node.BIOME_BYTES, lookups == 0 ? 0.0 : 100.0 * store.hits / lookups, lookups, store.loads, store.creates, store.written,
                store.rebuildsWaiting()));
        if (disk != null) {
            lines.add(String.format("Disk: %.1f MB in %d region files (%.0f bytes per explored chunk column, all levels), "
                            + "%d damaged slots dropped", totalDisk / 1048576.0, disk.regionFiles, (double) totalDisk / explored, disk.damaged));
        }
        lines.add(String.format("Waiting to be written%s: %d nodes, %.1f MB%s", disk == null ? " (there is no disk: kept in memory)" : "", stored.waitingNodes(),
                stored.waitingBytes() / 1048576.0, store.diskTrouble() == null ? "" : "; " + store.diskTrouble()));
        return lines.toArray(new String[0]);
    }
}
