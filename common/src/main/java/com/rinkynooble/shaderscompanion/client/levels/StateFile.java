package com.rinkynooble.shaderscompanion.client.levels;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** Reads and writes {@code state.json}. */
final class StateFile {
    private static final int FORMAT = 1;
    private static final String COMMENT = "Written by Shaders Companion. A modpack must not ship this file.";

    private record Content(String _comment, int format, State state) {
    }

    private final Path file;
    private final Path aside;

    StateFile(Path file) {
        this.file = file;
        this.aside = file.resolveSibling("state-unreadable.json");
    }

    /** The state, or null if there is no file yet. */
    State read() throws IOException {
        if (!Files.exists(this.file)) {
            return null;
        }
        Content content = JsonRecords.read(this.file, Content.class);
        if (content.format() != FORMAT) {
            throw new IOException(this.file + " is of format " + content.format() + ", which this version doesn't know");
        }
        State state = content.state();
        if (state == null || (state.level() == null) != (state.by() == null) || state.applied() != null && !state.applied().whole()) {
            throw new IOException(this.file + " lacks something");
        }
        return state;
    }

    void write(State state) throws IOException {
        JsonRecords.write(this.file, new Content(COMMENT, FORMAT, state));
    }

    /** Copies an unreadable file, so it isn't lost when a new one is written. */
    void setAside() throws IOException {
        if (Files.exists(this.file)) {
            Files.copy(this.file, this.aside, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /** Puts the unreadable file back in its place. */
    void bringBack() throws IOException {
        if (Files.exists(this.aside)) {
            Files.move(this.aside, this.file, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
