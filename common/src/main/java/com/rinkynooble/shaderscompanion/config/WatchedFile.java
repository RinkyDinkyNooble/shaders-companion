package com.rinkynooble.shaderscompanion.config;

import com.rinkynooble.shaderscompanion.platform.FileSwap;
import java.io.IOException;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;

/**
 * A settings file on the disk, and when it is to be read again: when it changed since it was last read or written here,
 * or when the disk couldn't give it (a backup or a virus scanner had it open, say).
 */
final class WatchedFile {
    /** The time of a file that isn't there, and of one nothing is known about. */
    private static final long NONE = Long.MIN_VALUE;
    private static final long UNKNOWN = NONE + 1;
    /** It is looked at this often, in milliseconds. */
    private static final long LOOK_MILLIS = 1000L;
    /** A changed file is read once it is this old, in milliseconds: an editor may still be writing it. */
    private static final long SETTLED_MILLIS = 500L;

    final Path path;
    /** The file's time when it was last read or written. */
    private long seen = UNKNOWN;
    private long lastLook;
    private boolean missing;

    WatchedFile(Path path) {
        this.path = path;
    }

    String name() {
        return this.path.getFileName().toString();
    }

    private long time() {
        try {
            return Files.getLastModifiedTime(this.path).toMillis();
        } catch (NoSuchFileException e) {
            return NONE;
        } catch (IOException e) {
            return UNKNOWN;
        }
    }

    boolean exists() {
        return this.time() != NONE;
    }

    /** The file's text, or null when there is no file. Once the disk has given it, whatever is in it, it isn't read again before it changes. */
    String read() throws IOException {
        this.seen = this.time();
        if (this.seen == NONE) {
            return null;
        }
        try {
            return Files.readString(this.path, StandardCharsets.UTF_8);
        } catch (CharacterCodingException e) {
            throw e;
        } catch (IOException e) {
            this.seen = UNKNOWN;
            throw e;
        }
    }

    /** Whether the disk didn't give it the last time, so it is tried again although nobody changed it. */
    boolean triedAgain() {
        return this.seen == UNKNOWN;
    }

    void write(String text) throws IOException {
        FileSwap.replace(this.path, text.getBytes(StandardCharsets.UTF_8));
        this.seen = this.time();
    }

    /** Whether it is to be read again; looks once a second at most. */
    boolean changed() {
        long now = System.currentTimeMillis();
        if (now - this.lastLook < LOOK_MILLIS) {
            return false;
        }
        this.lastLook = now;
        return this.changed(now);
    }

    /** As {@link #changed()}, looking at once. */
    boolean changed(long now) {
        long time = this.time();
        // Some editors replace a file by deleting it first: only one gone for two looks is gone
        boolean gone = time == NONE;
        boolean settled = gone ? this.missing : time != UNKNOWN && (now < time || now - time >= SETTLED_MILLIS);
        this.missing = gone;
        return settled && time != this.seen;
    }

    /** Why it couldn't be read, in words for the player. */
    static String reason(Exception e) {
        return e instanceof CharacterCodingException ? "it isn't saved as UTF-8 text" : e instanceof IllegalArgumentException ? e.getMessage() : e.toString();
    }
}
