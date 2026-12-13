package com.rinkynooble.shaderscompanion.client.far;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/**
 * Keeps a second game off a far store that is open: two games that both number new block states and look for free
 * sectors in the same files mix up each other's terrain. The system's lock on {@code store.lock} in the store's folder,
 * which ends with the game, however that ends.
 */
final class StoreLock implements AutoCloseable {
    static final String FILE = "store.lock";
    private final FileChannel channel;

    private StoreLock(FileChannel channel) {
        this.channel = channel;
    }

    /** Takes the lock of a dimension's store; throws when another game has it. */
    static StoreLock take(Path folder) throws IOException {
        FileChannel channel = FileChannel.open(folder.resolve(FILE), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        boolean taken;
        try {
            taken = channel.tryLock() != null;
        } catch (OverlappingFileLockException e) {
            // Held by this very game
            taken = false;
        } catch (IOException e) {
            // A file system without locks: the store goes without
            taken = true;
        }
        if (!taken) {
            channel.close();
            throw new IOException("another game has them open");
        }
        return new StoreLock(channel);
    }

    /** Whether a game has a store open in this folder: a dimension's, or any dimension of a world's. */
    static boolean inUse(Path folder) {
        if (held(folder)) {
            return true;
        }
        try (DirectoryStream<Path> dimensions = Files.newDirectoryStream(folder, path -> Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS))) {
            for (Path dimension : dimensions) {
                if (held(dimension)) {
                    return true;
                }
            }
        } catch (IOException e) {
            // Nothing more can be told: whoever moves the folder finds out
        }
        return false;
    }

    private static boolean held(Path dimension) {
        if (!Files.isRegularFile(dimension.resolve(FILE), LinkOption.NOFOLLOW_LINKS)) {
            return false;
        }
        try (StoreLock lock = take(dimension)) {
            return false;
        } catch (IOException e) {
            return true;
        }
    }

    @Override
    public void close() throws IOException {
        channel.close();
    }
}
