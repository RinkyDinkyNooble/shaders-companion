package com.rinkynooble.shaderscompanion.client.levels;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.stream.Stream;

/**
 * Keeps copies of the player's settings: {@code my-settings.json}, the player's own that "My settings" brings back, and in
 * {@code copies} what was there before each of the last switches, for bringing something back by hand.
 */
final class SettingsCopies {
    private static final int KEPT = 20;
    private static final DateTimeFormatter NAME = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss-SSS");

    private final Path mine;
    private final Path copies;

    SettingsCopies(Path folder) {
        this.mine = folder.resolve("my-settings.json");
        this.copies = folder.resolve("copies");
    }

    boolean hasMine() {
        return Files.isRegularFile(this.mine);
    }

    SettingsCopy readMine() throws IOException {
        SettingsCopy copy = JsonRecords.read(this.mine, SettingsCopy.class);
        if (copy.packs() == null) {
            throw new IOException(this.mine + " lacks the packs' options");
        }
        return copy;
    }

    /** Makes these the settings "My settings" brings back. The ones before go to the other copies. */
    void writeMine(SettingsCopy copy) throws IOException {
        if (this.hasMine()) {
            Path kept = this.next();
            Files.copy(this.mine, kept);
        }
        JsonRecords.write(this.mine, copy);
    }

    /** Keeps the settings from before a switch. */
    void keep(SettingsCopy copy) throws IOException {
        JsonRecords.write(this.next(), copy);
        List<Path> all;
        try (Stream<Path> files = Files.list(this.copies)) {
            all = files.filter(path -> path.toString().endsWith(".json")).sorted().toList();
        }
        for (Path old : all.subList(0, Math.max(0, all.size() - KEPT))) {
            Files.deleteIfExists(old);
        }
    }

    /** A free file name for another copy, after those of all earlier ones. */
    private Path next() throws IOException {
        Files.createDirectories(this.copies);
        String name = NAME.format(LocalDateTime.now());
        Path file = this.copies.resolve(name + ".json");
        for (int i = 2; Files.exists(file); i++) {
            file = this.copies.resolve(name + "_" + i + ".json");
        }
        return file;
    }
}
