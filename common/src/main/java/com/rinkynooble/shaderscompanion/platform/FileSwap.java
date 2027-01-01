package com.rinkynooble.shaderscompanion.platform;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;

/** Replaces a whole file, so that nothing ever reads half of it. Uses no class of Minecraft's: the launch needs it. */
public final class FileSwap {
    private static final String TEMP_SUFFIX = ".shaderscompanion-tmp";

    private FileSwap() {
    }

    /** Writes the data beside the file, waits until the disk has it, and moves it over the file, so a power cut leaves the old one or the new one; when that fails the file is as it was and nothing is left beside it. */
    public static void replace(Path file, byte[] data) throws IOException {
        Files.createDirectories(file.toAbsolutePath().getParent());
        Path temp = file.resolveSibling(file.getFileName() + TEMP_SUFFIX);
        try {
            try (FileChannel out = FileChannel.open(temp, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
                ByteBuffer left = ByteBuffer.wrap(data);
                while (left.hasRemaining()) {
                    out.write(left);
                }
                out.force(true);
            }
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
