package com.rinkynooble.shaderscompanion.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A settings file that holds only what the player changed, with settings of its own in the test resources (settings/test.json). */
class JsonSettingsTest {
    private record Settings(float density, float heading, float speed, List<String> rules) {
        Settings with(JsonEntry entry) {
            JsonEntry wind = entry.group("wind");
            entry.has("dimensions");
            return new Settings(entry.number("density", this.density, 0, 8), wind.number("heading", this.heading, -360, 360), wind.number("speed", this.speed, 0, 50),
                    entry.list("rules", "rule", this.rules, rule -> rule.text("name", null)));
        }
    }

    private static final Settings BUILT_IN = new Settings(1.5F, 60.0F, 4.0F, List.of("desert", "ocean"));

    @TempDir
    Path folder;
    private Path file;
    private JsonSettings<Settings> settings;
    /** A moment long after the last save. */
    private long now;

    @BeforeEach
    void start() {
        this.file = this.folder.resolve("shaderscompanion-test.json");
        this.newGame();
    }

    private void newGame() {
        this.settings = new JsonSettings<>("test", 2, (builtIn, own) -> new Settings(0.0F, 0.0F, 0.0F, List.of()).with(builtIn).with(own));
    }

    private void save(String text) throws IOException {
        this.now += 10_000L;
        Files.writeString(this.file, text);
        Files.setLastModifiedTime(this.file, FileTime.fromMillis(this.now));
        this.now += 5_000L;
    }

    /** Saves the file while the game runs, and has it noticed. */
    private void edit(String text) throws IOException {
        this.save(text);
        assertTrue(this.settings.reloadIfChanged(this.now));
    }

    @Test
    void aNewFileHoldsHelpAndNoSettings() throws IOException {
        this.settings.load(this.folder);
        assertEquals(BUILT_IN, this.settings.get());
        assertNull(this.settings.news());
        String text = Files.readString(this.file);
        assertTrue(text.startsWith("// Help"), text);
        assertFalse(text.contains("density"), text);
        assertTrue(Files.readString(this.folder.resolve("shaderscompanion/test-defaults.json")).contains("\"density\": 1.5"));
    }

    @Test
    void settingsThatWereNotChangedFollowTheMod() throws IOException {
        this.save("{ \"format\": 2, \"wind\": { \"speed\": 2 } }");
        this.settings.load(this.folder);
        assertEquals(new Settings(1.5F, 60.0F, 2.0F, BUILT_IN.rules), this.settings.get());
        assertEquals(List.of(), this.settings.problems());
    }

    @Test
    void aListTakesTheBuiltInOnesPlaceUnlessItAsksForIt() throws IOException {
        this.save("{ \"rules\": [ { \"name\": \"jungle\" }, ] }");
        this.settings.load(this.folder);
        assertEquals(List.of("jungle"), this.settings.get().rules);
        this.edit("{ \"rules\": [ { \"name\": \"jungle\" }, \"built-in\" ] }");
        assertEquals(List.of("jungle", "desert", "ocean"), this.settings.get().rules);
    }

    @Test
    void aTypoAtTheStartLeavesTheBuiltInSettingsAndTheFile() throws IOException {
        String typo = "{\n  \"density\": 2,\n}";
        this.save(typo);
        this.settings.load(this.folder);
        assertEquals(BUILT_IN, this.settings.get());
        assertEquals(typo, Files.readString(this.file));
        String news = this.settings.news();
        assertTrue(news.contains("shaderscompanion-test.json") && news.contains("line 3, column 2") && news.contains("built-in"), news);
        assertNull(this.settings.news(), "told once");
        assertEquals(1, this.settings.problems().size());
        this.edit("{\n  \"density\": 2\n}");
        assertEquals(2.0F, this.settings.get().density);
        assertEquals(List.of(), this.settings.problems());
    }

    @Test
    void aTypoLaterKeepsWhatWasRead() throws IOException {
        this.save("{ \"density\": 2 }");
        this.settings.load(this.folder);
        Settings read = this.settings.get();
        int version = this.settings.version();
        for (String typo : List.of("{ \"density\": 3", "{ \"density\" 3 }", "{ \"density\": 3 } }", "{ \"density\": \"3 }", "[ 3 ]", "{ \"wind\": { \"speed\": 3 \"heading\": 1 } }")) {
            this.edit(typo);
            assertSame(read, this.settings.get(), typo);
            assertEquals(version, this.settings.version());
            String news = this.settings.news();
            assertTrue(news.matches("(?s).*line 1, column \\d+: .*The settings read before stay.*"), typo + " -> " + news);
        }
        this.edit("{ \"density\": 3 }");
        assertEquals(3.0F, this.settings.get().density);
        assertNull(this.settings.news());
    }

    @Test
    void aFileInAnotherEncodingIsNamedAsThat() throws IOException {
        Files.write(this.file, "{ \"density\": 2, \"_note\": \"d\u00fcnn\" }".getBytes(StandardCharsets.ISO_8859_1));
        this.settings.load(this.folder);
        assertEquals(BUILT_IN, this.settings.get());
        assertTrue(this.settings.news().contains("UTF-8"));
    }

    @Test
    void aSaveThatChangesNothingChangesNothing() throws IOException {
        this.save("{ \"density\": 2 }");
        this.settings.load(this.folder);
        Settings read = this.settings.get();
        int version = this.settings.version();
        this.edit("// a note\n{ \"density\": 2.0 }");
        assertSame(read, this.settings.get());
        assertEquals(version, this.settings.version());
        this.edit("{ \"density\": 2.5 }");
        assertNotSame(read, this.settings.get());
        assertEquals(version + 1, this.settings.version());
    }

    @Test
    void anEmptyFileChangesNothing() throws IOException {
        this.save("{ \"density\": 2 }");
        this.settings.load(this.folder);
        this.edit("");
        assertEquals(BUILT_IN, this.settings.get());
        this.edit("// only a note");
        assertEquals(BUILT_IN, this.settings.get());
        assertEquals(List.of(), this.settings.problems());
    }

    @Test
    void wrongEntriesAreNamedWithTheirPlaceAndTheRestCounts() throws IOException {
        this.save("{ \"density\": \"thick\", \"densty\": 2, \"_mine\": 1, \"wind\": { \"speed\": 80, \"heading\": 90, \"sped\": 1 }, \"rules\": [ 5, { \"name\": \"a\", \"x\": 1 } ] }");
        this.settings.load(this.folder);
        assertEquals(new Settings(1.5F, 90.0F, 50.0F, List.of("a")), this.settings.get());
        assertEquals(List.of("wind: speed 80.0 is outside 0.0 to 50.0 (50.0 used)", "density must be a number (1.5 used)", "rule 1 must be a group of settings in { }; left out",
                "there is no setting densty here (ignored)", "wind: there is no setting sped here (ignored)", "rule 2: there is no setting x here (ignored)").stream().sorted().toList(),
                this.settings.problems().stream().sorted().toList());
        String news = this.settings.news();
        assertTrue(news.contains("5 more: /shaderscompanion test status"), news);
    }

    @Test
    void whatTheWorldDoesNotHaveIsToldOnlyAfterASave() throws IOException {
        this.save("{ \"density\": 2 }");
        this.settings.load(this.folder);
        this.settings.notHere(List.of("this world has no dimension a:b"));
        assertEquals(List.of("this world has no dimension a:b"), this.settings.problems());
        assertNull(this.settings.news());
        this.edit("{ \"density\": 3 }");
        this.settings.notHere(List.of("this world has no dimension a:b"));
        assertTrue(this.settings.news().contains("a:b"));
    }

    @Test
    void aFileIsReadOnceItIsSettledAndGoneOnlyAfterTwoLooks() throws IOException {
        this.save("{ \"density\": 2 }");
        this.settings.load(this.folder);
        assertFalse(this.settings.reloadIfChanged(this.now));
        this.save("{ \"density\": 3 }");
        assertFalse(this.settings.reloadIfChanged(this.now - 4_900L), "an editor may still be writing it");
        assertTrue(this.settings.reloadIfChanged(this.now));
        Files.delete(this.file);
        assertFalse(this.settings.reloadIfChanged(this.now));
        assertEquals(3.0F, this.settings.get().density);
        assertTrue(this.settings.reloadIfChanged(this.now));
        assertEquals(BUILT_IN, this.settings.get());
        assertTrue(Files.isRegularFile(this.file));
    }

    /** A folder in its place can't be read, as a file another program has open. */
    @Test
    void aFileTheDiskDidntGiveIsTriedAgain() throws IOException {
        Files.createDirectory(this.file);
        this.now += 10_000L;
        Files.setLastModifiedTime(this.file, FileTime.fromMillis(this.now));
        this.settings.load(this.folder);
        assertEquals(BUILT_IN, this.settings.get());
        assertTrue(this.settings.news().contains("The built-in settings are used until it can"));
        this.settings.reloadIfChanged(this.now + 5_000L);
        assertNull(this.settings.news(), "told once");
        assertTrue(this.settings.reload().contains("can't be read"), "but whoever asks is told");
        Files.delete(this.file);
        // With the very time it had then
        Files.writeString(this.file, "{ \"density\": 2 }");
        Files.setLastModifiedTime(this.file, FileTime.fromMillis(this.now));
        assertTrue(this.settings.reloadIfChanged(this.now + 5_000L));
        assertEquals(2.0F, this.settings.get().density);
        assertEquals(List.of(), this.settings.problems());
        assertFalse(this.settings.reloadIfChanged(this.now + 6_000L));
    }

    @Test
    void aFileOfANewerVersionIsReadAsFarAsItGoes() throws IOException {
        this.save("{ \"format\": 9, \"density\": 2, \"shape\": 1 }");
        this.settings.load(this.folder);
        assertEquals(2.0F, this.settings.get().density);
        assertTrue(this.settings.problems().get(0).startsWith("format 9 is a newer"), this.settings.problems().toString());
    }

    @Test
    void anOldFileIsWrittenAgainOnceWithAllItHeldKept() throws IOException {
        String old = "{ \"format\": 1, \"_help\": [\"x\"], \"density\": 3 }";
        this.save(old);
        this.settings.load(this.folder);
        assertEquals(3.0F, this.settings.get().density);
        assertEquals(old, Files.readString(this.folder.resolve("shaderscompanion-test.json.bak")));
        String written = Files.readString(this.file);
        assertTrue(written.startsWith("// Help for players\n// on two lines\n{\n  \"format\": 2,\n  \"density\": 3"), written);
        assertFalse(written.contains("_help"));
        assertTrue(this.settings.news().contains(".bak"));
        this.newGame();
        this.settings.load(this.folder);
        assertEquals(3.0F, this.settings.get().density);
        assertEquals(written, Files.readString(this.file));
        assertNull(this.settings.news());
    }
}
