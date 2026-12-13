package com.rinkynooble.shaderscompanion.platform;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** Replaces a whole file, so that nothing ever reads half of it. Uses no class of Minecraft's: the launch needs it. */
public final class FileSwap {
    private static final String TEMP_SUFFIX = ".shaderscompanion-tmp";

    private FileSwap() {
    }

    /** Writes the data beside the file and moves it over the file; when that fails the file is as it was and nothing is left beside it. */
    public static void replace(Path file, byte[] data) throws IOException {
        Files.createDirectories(file.toAbsolutePath().getParent());
        Path temp = file.resolveSibling(file.getFileName() + TEMP_SUFFIX);
        try {
            Files.write(temp, data);
            try {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
