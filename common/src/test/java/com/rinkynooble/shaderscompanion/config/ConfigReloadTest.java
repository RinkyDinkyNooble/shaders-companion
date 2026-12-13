package com.rinkynooble.shaderscompanion.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** When a settings file is read again: when it changed, once, and never because it couldn't be written. */
class ConfigReloadTest {
    @TempDir
    Path folder;
    private Path file;
    private ConfigSpec spec;
    private ConfigSpec.IntValue size;
    /** A minute on, so no time set here is the one the file got when the spec wrote it. */
    private final long now = System.currentTimeMillis() + 60_000L;

    @BeforeEach
    void spec() {
        ConfigSpec.Builder builder = new ConfigSpec.Builder();
        size = builder.comment("How large").defineInRange("size", 5, 1, 10);
        spec = builder.build("The defaults are used");
        file = folder.resolve("settings.toml");
    }

    @AfterEach
    void writable() {
        file.toFile().setWritable(true);
    }

    private void write(String text, long time) throws IOException {
        Files.writeString(file, text);
        Files.setLastModifiedTime(file, FileTime.fromMillis(time));
    }

    private List<String> files() throws IOException {
        try (Stream<Path> files = Files.list(folder)) {
            return files.map(path -> path.getFileName().toString()).toList();
        }
    }

    @Test
    void aChangeIsReadOnce() throws IOException {
        spec.load(file, null);
        assertFalse(spec.reloadIfChanged(now));
        write("size = 7\n", now - 5000);
        assertTrue(spec.reloadIfChanged(now));
        assertEquals(7, size.get());
        // Written again with its comment: that is no change
        assertFalse(spec.reloadIfChanged(now + 60_000));
        assertTrue(Files.readString(file).contains("#How large"));
    }

    @Test
    void aFileAnEditorIsStillWritingWaits() throws IOException {
        spec.load(file, null);
        write("", now - 100);
        assertFalse(spec.reloadIfChanged(now));
        write("size = 3\n", now);
        assertFalse(spec.reloadIfChanged(now + 100));
        assertTrue(spec.reloadIfChanged(now + 1100));
        assertEquals(3, size.get());
    }

    @Test
    void aTypoKeepsWhatWasReadAndTheFile() throws IOException {
        write("size = 7\n", now - 9000);
        spec.load(file, null);
        assertEquals(7, size.get());
        long time = now - 8000;
        for (String typo : List.of("size = = 3\n", "size 3\n", "size = \"3\n", "size = [3\n")) {
            write(typo, time++);
            assertFalse(spec.reloadIfChanged(now), typo);
            assertEquals(7, size.get());
            assertEquals(typo, Files.readString(file));
            String news = spec.news();
            assertTrue(news.matches("settings\\.toml can't be read: line 1, column \\d+: .*The settings read before stay until it can\\."), news);
            assertFalse(spec.reloadIfChanged(now + 60_000), "read once");
            assertNull(spec.news());
        }
        write("size = 3\n", now - 5000);
        assertTrue(spec.reloadIfChanged(now));
        assertEquals(3, size.get());
        assertNull(spec.broken());
        assertEquals(List.of("settings.toml"), files());
    }

    @Test
    void aSettingWithoutAValidValueStaysAsItWas() throws IOException {
        write("size = 7\n", now - 9000);
        spec.load(file, null);
        long time = now - 8000;
        for (String wrong : List.of("size = \"many\"\n", "sise = 3\n", "")) {
            write(wrong, time++);
            assertTrue(spec.reloadIfChanged(now), wrong);
            assertEquals(7, size.get(), wrong);
            assertTrue(Files.readString(file).contains("size = 7"), "and the file says so again");
        }
        // A new start knows nothing but the file
        write("sise = 3\n", time);
        spec.load(file, null);
        assertEquals(5, size.get());
    }

    /** A folder in its place can't be read, as a file another program has open. */
    @Test
    void aFileTheDiskDidntGiveIsTriedAgain() throws IOException {
        Files.createDirectory(file);
        Files.setLastModifiedTime(file, FileTime.fromMillis(now - 9000));
        spec.load(file, null);
        assertFalse(spec.known());
        assertTrue(spec.news().contains("can't be read"));
        assertFalse(spec.reloadIfChanged(now));
        assertNull(spec.news(), "said once");
        Files.delete(file);
        // With the very time it had then
        write("size = 7\n", now - 9000);
        assertTrue(spec.reloadIfChanged(now));
        assertTrue(spec.known());
        assertEquals(7, size.get());
    }

    @Test
    void aFileThatCantBeWrittenIsReadOnce() throws IOException {
        // Its comment is missing, so reading it wants to write it
        write("size = 7\n", now - 5000);
        assertTrue(file.toFile().setReadOnly());
        spec.load(file, null);
        assertEquals(7, size.get());
        assertFalse(spec.reloadIfChanged(now));
        // Set in the game: it holds, though it can't be saved
        size.set(2);
        spec.save();
        assertFalse(spec.reloadIfChanged(now + 60_000));
        assertEquals(2, size.get());
        assertEquals(List.of("settings.toml"), files());
    }
}
