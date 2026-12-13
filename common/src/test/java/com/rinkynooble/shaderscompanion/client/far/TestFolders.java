package com.rinkynooble.shaderscompanion.client.far;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.stream.Stream;

/** Store folders with something in them, for the tests of what names, moves and deletes them. */
final class TestFolders {
    private TestFolders() {
    }

    /** {@code root/world/dimension} with one region file of this size; returns the dimension's folder. */
    static Path store(Path root, String world, String dimension, int bytes) throws IOException {
        Path folder = root.resolve(world).resolve(dimension);
        Files.createDirectories(folder.resolve("L0"));
        Files.write(folder.resolve("L0").resolve("r.0.0.scf"), new byte[bytes]);
        return folder;
    }

    /** Sets every file's and folder's time under a folder. */
    static void used(Path folder, long daysAgo) throws IOException {
        FileTime time = FileTime.fromMillis(System.currentTimeMillis() - daysAgo * 86_400_000L);
        try (Stream<Path> walk = Files.walk(folder)) {
            for (Path path : walk.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.setLastModifiedTime(path, time);
            }
        }
    }

    static long bytes(Path folder) throws IOException {
        long bytes = 0;
        try (Stream<Path> walk = Files.walk(folder)) {
            for (Path path : walk.filter(Files::isRegularFile).toList()) {
                bytes += Files.size(path);
            }
        }
        return bytes;
    }
}
