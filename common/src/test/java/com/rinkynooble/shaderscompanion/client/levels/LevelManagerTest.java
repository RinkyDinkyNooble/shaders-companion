package com.rinkynooble.shaderscompanion.client.levels;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.rinkynooble.shaderscompanion.client.levels.LevelManager.Kind;
import com.rinkynooble.shaderscompanion.client.levels.LevelManager.Result;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Every row of the plan's table "Whose choice wins", and what must never happen, against a stand-in for Oculus. */
class LevelManagerTest {
    private static final String ABZA = "ABZA Shader.zip";
    private static final String OTHER = "Other.zip";
    private static final String GOOD_CARD = "NVIDIA GeForce RTX 5050/PCIe/SSE2";
    private static final String WEAK_CARD = "Intel(R) UHD Graphics 620";
    private static final String LEVELS = """
            { "levels": [
                { "id": "off",  "name": "No Shaders", "minScore": 0,  "shaders": false },
                { "id": "good", "name": "Good", "minScore": 20, "pack": "ABZA Shader.zip", "profile": "LOW",  "options": { "MODPACK": "true" } },
                { "id": "high", "name": "High", "minScore": 57, "pack": "ABZA Shader.zip", "profile": "HIGH", "options": { "MODPACK": "true" } },
                { "id": "max",  "name": "Maximum", "automatic": false, "pack": "ABZA Shader.zip", "profile": "MAX" } ] }""";

    @TempDir
    Path game;
    private FakeOculus oculus;
    private LevelManager manager;
    private String levels = LEVELS;
    private String card = GOOD_CARD;
    private Pixels pixels = new Pixels(1920, 1080);

    @BeforeEach
    void installPacks() throws IOException {
        oculus = new FakeOculus(game.resolve("shaderpacks"));
        oculus.install(ABZA).option("SHADOWS", "low").option("BLOOM", "false").option("MODPACK", "false").option("EXPOSURE", "1.0")
                .profile("LOW", Map.of("SHADOWS", "low", "BLOOM", "false"))
                .profile("HIGH", Map.of("SHADOWS", "high", "BLOOM", "true"))
                .profile("MAX", Map.of("SHADOWS", "ultra", "BLOOM", "true"));
        oculus.install(OTHER).option("FOG", "thin");
    }

    /** A start of the game. */
    private void start(String earlierSettings, String otherChooser) throws IOException {
        oculus.restart();
        manager = create();
        manager.start(earlierSettings, otherChooser);
    }

    private LevelManager create() {
        Path config = game.resolve("config/shaderscompanion/levels");
        LevelsFile file = LevelsReader.read(levels).file();
        Card found = Card.of(new Hardware(card, CardName.clean(card), 0, 0, false, true), CardSpecs.table(), file.cards());
        return new LevelManager(file, found, true, () -> pixels, oculus,
                new PackOptionFiles(game.resolve("shaderpacks")), new SettingsCopies(config), new StateFile(config.resolve("state.json")));
    }

    private void firstStart() throws IOException {
        start(null, null);
    }

    /** Every later start: the game has written its options.txt by then. */
    private void nextStart() throws IOException {
        start("options.txt", null);
    }

    /** The game ends in the main menu, where Oculus compiles the pack, and is started again. */
    private void crashInTheMenu() throws IOException {
        manager.menuOpens();
        nextStart();
    }

    private void playAndClose() {
        manager.menuOpens();
        manager.provedItself();
        manager.closing(true);
    }

    /** An existing player with a pack and options of their own. */
    private void ownSettings() throws IOException {
        oculus.playerPicks(ABZA);
        oculus.playerSets("SHADOWS", "medium");
        oculus.playerSets("EXPOSURE", "1.5");
    }

    private void assertInUse(Kind kind, String level) {
        LevelManager.Status status = manager.status();
        assertEquals(kind, status.kind());
        assertEquals(level, status.level() == null ? null : status.level().id());
    }

    private Result choose(String level) {
        return manager.choose(manager.file().level(level));
    }

    private String option(String name) {
        return oculus.packOptions().get(name);
    }

    private Path stateFile() {
        return game.resolve("config/shaderscompanion/levels/state.json");
    }

    /** How many of the copies hold this text. */
    private long copiesWith(String text) throws IOException {
        try (var copies = Files.list(game.resolve("config/shaderscompanion/levels/copies"))) {
            long count = 0;
            for (Path copy : copies.toList()) {
                count += Files.readString(copy).contains(text) ? 1 : 0;
            }
            return count;
        }
    }

    /** "My settings" brings back what {@link #ownSettings} has set. */
    private void assertTheWayBack() {
        assertTrue(manager.hasMySettings());
        assertEquals(Result.DONE, manager.chooseMySettings());
        assertInUse(Kind.OWN, null);
        assertTrue(oculus.on);
        assertEquals(Map.of("SHADOWS", "medium", "BLOOM", "false", "MODPACK", "false", "EXPOSURE", "1.5"), oculus.packOptions());
    }

    // Row 1: first start

    @Test
    void firstStartTheScoreChooses() throws IOException {
        firstStart();
        assertInUse(Kind.LEVEL, "high");
        assertTrue(oculus.on);
        assertEquals(ABZA, oculus.chosen);
        assertEquals("high", option("SHADOWS"));
        assertEquals("true", option("BLOOM"));
        assertEquals("true", option("MODPACK"));
        assertFalse(manager.hasMySettings());
    }

    @Test
    void firstStartOfAWeakComputerTurnsShadersOffWithoutLoadingAPack() throws IOException {
        card = WEAK_CARD;
        firstStart();
        assertInUse(Kind.LEVEL, "off");
        assertFalse(oculus.on);
        assertNull(oculus.packOptions());
    }

    @Test
    void theChoiceStaysAtLaterStarts() throws IOException {
        firstStart();
        playAndClose();
        nextStart();
        assertInUse(Kind.LEVEL, "high");
        assertFalse(manager.status().newSettings());
    }

    @Test
    void anotherChoosingModGoesFirst() throws IOException {
        start(null, "Sodium Config Presets");
        assertInUse(Kind.OWN, null);
        assertNull(oculus.chosen);
        nextStart();
        assertInUse(Kind.OWN, null);
    }

    // Row 2: the mod comes with an update

    @Test
    void existingPlayersKeepEverything() throws IOException {
        ownSettings();
        String before = Files.readString(game.resolve("shaderpacks/" + ABZA + ".txt"));
        start("options.txt", null);
        assertInUse(Kind.OWN, null);
        assertEquals("high", manager.recommendation().level().id());
        assertEquals(ABZA, oculus.chosen);
        assertEquals("medium", option("SHADOWS"));
        assertEquals("1.5", option("EXPOSURE"));
        assertEquals(before.lines().skip(1).toList(), Files.readString(game.resolve("shaderpacks/" + ABZA + ".txt")).lines().skip(1).toList());
        nextStart();
        assertInUse(Kind.OWN, null);
        assertEquals("medium", option("SHADOWS"));
    }

    @Test
    void existingPlayersCanSwitchAndGoBack() throws IOException {
        ownSettings();
        start("options.txt", null);
        assertEquals(Result.DONE, choose("high"));
        assertEquals("high", option("SHADOWS"));
        assertEquals("1.5", option("EXPOSURE"), "an option the level doesn't name");
        assertEquals(Result.DONE, choose("off"));
        assertEquals(Result.DONE, choose("max"));
        assertEquals(Result.DONE, manager.chooseMySettings());
        assertInUse(Kind.OWN, null);
        assertTrue(oculus.on);
        assertEquals("medium", option("SHADOWS"));
        assertEquals("false", option("BLOOM"));
        assertEquals("1.5", option("EXPOSURE"));
    }

    @Test
    void mySettingsBringBackAnotherPack() throws IOException {
        oculus.playerPicks(OTHER);
        oculus.playerSets("FOG", "thick");
        start("options.txt", null);
        choose("good");
        assertEquals(ABZA, oculus.chosen);
        manager.chooseMySettings();
        assertEquals(OTHER, oculus.chosen);
        assertEquals("thick", option("FOG"));
        assertFalse(Files.exists(game.resolve("shaderpacks/" + ABZA + ".txt")), "there was no options file for this pack");
    }

    // Row 3: the player picks a level

    @Test
    void aPickedLevelIsKept() throws IOException {
        firstStart();
        assertEquals(Result.DONE, choose("max"));
        assertInUse(Kind.LEVEL, "max");
        playAndClose();
        nextStart();
        assertInUse(Kind.LEVEL, "max");
        assertEquals("ultra", option("SHADOWS"));
    }

    @Test
    void aPickedLevelSurvivesACrash() throws IOException {
        firstStart();
        choose("max");
        crashInTheMenu();
        assertInUse(Kind.LEVEL, "max");
        assertFalse(manager.fellBack());
    }

    // Row 4: the player changes options or the pack in the shader menu

    @Test
    void aChangedOptionShowsAndStays() throws IOException {
        firstStart();
        oculus.playerSets("SHADOWS", "medium");
        assertInUse(Kind.CHANGED, "high");
        playAndClose();
        nextStart();
        assertInUse(Kind.CHANGED, "high");
        assertEquals("medium", option("SHADOWS"));
        choose("good");
        assertFalse(manager.hasMySettings(), "a changed level is no settings of one's own");
        assertEquals(1, copiesWith("medium"));
    }

    @Test
    void mySettingsAreThePlayersOwnAndNothingElse() throws IOException {
        ownSettings();
        start("options.txt", null);
        choose("high");
        oculus.playerSets("SHADOWS", "higher");
        assertInUse(Kind.CHANGED, "high");
        choose("high");
        assertEquals(1, copiesWith("higher"));
        // Oculus's key for shaders on and off
        oculus.on = false;
        oculus.restart();
        assertInUse(Kind.CHANGED, "high");
        for (int i = 0; i < 25; i++) {
            choose(i % 2 == 0 ? "good" : "high");
        }
        assertTheWayBack();
        // Own settings changed since then are the ones that count
        oculus.playerSets("EXPOSURE", "1.7");
        choose("high");
        manager.chooseMySettings();
        assertEquals("1.7", option("EXPOSURE"));
    }

    @Test
    void noShadersIsAChangeAndAPackNoLevelUsesIsThePlayersOwn() throws IOException {
        firstStart();
        oculus.playerPicks(OTHER);
        assertInUse(Kind.OWN, null);
        oculus.playerPicks(ABZA);
        assertInUse(Kind.LEVEL, "high");
        oculus.on = false;
        oculus.restart();
        assertInUse(Kind.CHANGED, "high");
    }

    @Test
    void goingBackInTheShaderMenuCountsAsTheWayBack() throws IOException {
        ownSettings();
        oculus.playerPicks(OTHER);
        oculus.playerSets("FOG", "thick");
        start("options.txt", null);
        choose("high");
        // Back to their own pack in Oculus's screen, and more changes there
        oculus.playerPicks(OTHER);
        oculus.playerSets("FOG", "thicker");
        assertInUse(Kind.OWN, null);
        nextStart();
        assertInUse(Kind.OWN, null);
        choose("good");
        assertInUse(Kind.LEVEL, "good");
        assertEquals(Result.DONE, manager.chooseMySettings());
        assertEquals(OTHER, oculus.chosen);
        assertEquals("thicker", option("FOG"));
        // And their own options of the pack the levels use, not those of the level
        oculus.playerPicks(ABZA);
        assertEquals(Map.of("SHADOWS", "medium", "BLOOM", "false", "MODPACK", "false", "EXPOSURE", "1.5"), oculus.packOptions());
    }

    @Test
    void mySettingsReplaceNothingNewerInAPackOfThePlayersOwn() throws IOException {
        oculus.playerPicks(OTHER);
        oculus.playerSets("FOG", "thick");
        start("options.txt", null);
        choose("high");
        oculus.playerPicks(OTHER);
        oculus.playerSets("FOG", "thicker");
        oculus.playerPicks(ABZA);
        assertInUse(Kind.LEVEL, "high");
        assertEquals(Result.DONE, manager.chooseMySettings());
        assertEquals(OTHER, oculus.chosen);
        assertEquals("thicker", option("FOG"));
    }

    @Test
    void whatTheWayBackReplacesIsInACopy() throws IOException {
        oculus.playerPicks(OTHER);
        oculus.playerSets("FOG", "thick");
        start("options.txt", null);
        choose("high");
        oculus.playerPicks(OTHER);
        oculus.playerSets("FOG", "thicker");
        oculus.playerPicks(ABZA);
        // Without its memory the mod can't tell whose options these are, and brings all of the copy back
        Files.writeString(stateFile(), "");
        nextStart();
        assertEquals(Result.DONE, manager.chooseMySettings());
        assertEquals("thick", option("FOG"));
        assertEquals(1, copiesWith("thicker"));
    }

    @Test
    void anOptionTheLevelDoesNotNameIsNoChange() throws IOException {
        firstStart();
        oculus.playerSets("EXPOSURE", "2.0");
        assertInUse(Kind.LEVEL, "high");
    }

    // Row 5: an update changes a level

    @Test
    void anAutomaticLevelFollowsTheUpdate() throws IOException {
        firstStart();
        oculus.playerSets("EXPOSURE", "2.0");
        playAndClose();
        oculus.packs.get(ABZA).profile("HIGH", Map.of("SHADOWS", "higher", "BLOOM", "true"));
        nextStart();
        assertInUse(Kind.LEVEL, "high");
        assertEquals("higher", option("SHADOWS"));
        assertEquals("2.0", option("EXPOSURE"));
        assertFalse(manager.status().newSettings());
    }

    @Test
    void anAutomaticLevelFollowsToAnotherPack() throws IOException {
        firstStart();
        playAndClose();
        levels = LEVELS.replace("\"pack\": \"ABZA Shader.zip\", \"profile\": \"HIGH\"", "\"pack\": \"Other.zip\"");
        nextStart();
        assertInUse(Kind.LEVEL, "high");
        assertEquals(OTHER, oculus.chosen);
    }

    @Test
    void anUpdateNeverReplacesWhatThePlayerHasSet() throws IOException {
        firstStart();
        oculus.playerSets("EXPOSURE", "2.0");
        playAndClose();
        // The level names an option it left alone before
        oculus.packs.get(ABZA).profile("HIGH", Map.of("SHADOWS", "higher", "BLOOM", "true", "EXPOSURE", "1.2"));
        nextStart();
        assertInUse(Kind.LEVEL, "high");
        assertEquals("2.0", option("EXPOSURE"));
        assertEquals("high", option("SHADOWS"));
        assertTrue(manager.status().newSettings(), "it is offered");
        choose("high");
        assertEquals("1.2", option("EXPOSURE"));
    }

    @Test
    void aNewOptionThePlayerHasNotSetIsFollowed() throws IOException {
        firstStart();
        playAndClose();
        oculus.packs.get(ABZA).profile("HIGH", Map.of("SHADOWS", "high", "BLOOM", "true", "EXPOSURE", "1.2"));
        nextStart();
        assertInUse(Kind.LEVEL, "high");
        assertEquals("1.2", option("EXPOSURE"));
    }

    @Test
    void anUpdateToAnotherPackNeverReplacesThePlayersOptionsForIt() throws IOException {
        firstStart();
        oculus.playerPicks(OTHER);
        oculus.playerSets("FOG", "thick");
        oculus.playerPicks(ABZA);
        playAndClose();
        levels = LEVELS.replace("\"pack\": \"ABZA Shader.zip\", \"profile\": \"HIGH\", \"options\": { \"MODPACK\": \"true\" }", "\"pack\": \"Other.zip\", \"options\": { \"FOG\": \"none\" }");
        nextStart();
        assertEquals(ABZA, oculus.chosen);
        assertTrue(manager.status().newSettings());
        oculus.playerPicks(OTHER);
        assertEquals("thick", option("FOG"));
    }

    @Test
    void aChangedAutomaticLevelDoesNotFollow() throws IOException {
        firstStart();
        oculus.playerSets("BLOOM", "false");
        playAndClose();
        oculus.packs.get(ABZA).profile("HIGH", Map.of("SHADOWS", "higher", "BLOOM", "true"));
        nextStart();
        assertInUse(Kind.CHANGED, "high");
        assertEquals("high", option("SHADOWS"));
        assertEquals("false", option("BLOOM"));
    }

    @Test
    void aPickedLevelOnlyOffersTheUpdate() throws IOException {
        firstStart();
        choose("high");
        playAndClose();
        oculus.packs.get(ABZA).profile("HIGH", Map.of("SHADOWS", "higher", "BLOOM", "true"));
        nextStart();
        assertEquals("high", option("SHADOWS"));
        assertTrue(manager.status().newSettings());
        choose("high");
        assertEquals("higher", option("SHADOWS"));
        assertFalse(manager.status().newSettings());
    }

    @Test
    void aPresetsValueThatBecomesTheDefaultIsNotThePlayersChange() throws IOException {
        firstStart();
        playAndClose();
        // Oculus drops it from the options file
        oculus.packs.get(ABZA).option("SHADOWS", "high");
        nextStart();
        assertInUse(Kind.LEVEL, "high");
        assertEquals("high", option("SHADOWS"));
        assertFalse(manager.status().newSettings());
    }

    @Test
    void severalMovedDefaultsAreNotThePlayersChangeEither() throws IOException {
        oculus.packs.get(ABZA).profile("HIGH", Map.of("SHADOWS", "high", "BLOOM", "true", "EXPOSURE", "1.0"));
        firstStart();
        playAndClose();
        // One of the level's values becomes the default and leaves the options file, one that was the default no longer is
        oculus.packs.get(ABZA).option("SHADOWS", "high").option("EXPOSURE", "1.1");
        nextStart();
        assertInUse(Kind.LEVEL, "high");
        assertEquals("high", option("SHADOWS"));
        assertEquals("1.0", option("EXPOSURE"), "it follows");
        oculus.playerSets("SHADOWS", "low");
        assertInUse(Kind.CHANGED, "high");
    }

    @Test
    void aMovedDefaultIsSetAgainForAnAutomaticLevel() throws IOException {
        card = "NVIDIA GeForce GTX 1060 6GB/PCIe/SSE2";
        firstStart();
        assertInUse(Kind.LEVEL, "good");
        playAndClose();
        // The level says false, which was the default and so isn't in the options file
        oculus.packs.get(ABZA).option("BLOOM", "true");
        nextStart();
        assertInUse(Kind.LEVEL, "good");
        assertEquals("false", option("BLOOM"));
        int loads = oculus.loads;
        nextStart();
        assertEquals(loads + 1, oculus.loads, "only the start's own");
    }

    @Test
    void aMovedDefaultIsOnlyOfferedForAPickedLevel() throws IOException {
        firstStart();
        choose("good");
        playAndClose();
        oculus.packs.get(ABZA).option("BLOOM", "true");
        nextStart();
        assertInUse(Kind.LEVEL, "good");
        assertEquals("true", option("BLOOM"));
        assertTrue(manager.status().newSettings());
        playAndClose();
        // The next update takes an option away
        oculus.packs.get(ABZA).defaults.remove("SHADOWS");
        nextStart();
        assertInUse(Kind.LEVEL, "good");
    }

    @Test
    void anOptionThePackDoesNotTakeIsLeftOut() throws IOException {
        levels = LEVELS.replace("\"MODPACK\": \"true\"", "\"MODPACK\": \"yes\"");
        firstStart();
        assertInUse(Kind.LEVEL, "high");
        assertEquals("false", option("MODPACK"));
        playAndClose();
        int loads = oculus.loads;
        nextStart();
        assertEquals(loads + 1, oculus.loads, "only the start's own");
    }

    @Test
    void aLevelThatIsGoneLeavesTheSettings() throws IOException {
        firstStart();
        playAndClose();
        levels = LEVELS.replace("\"high\"", "\"higher\"");
        nextStart();
        assertInUse(Kind.OTHER, null);
        assertEquals("high", option("SHADOWS"));
        choose("good");
        assertInUse(Kind.LEVEL, "good");
        assertFalse(manager.hasMySettings(), "a level's settings aren't the player's own");
    }

    @Test
    void aLevelThatIsGoneLeavesTheWayBack() throws IOException {
        ownSettings();
        start("options.txt", null);
        choose("high");
        levels = LEVELS.replace("\"high\"", "\"higher\"");
        nextStart();
        assertInUse(Kind.OTHER, null);
        assertTheWayBack();
        choose("higher");
        levels = LEVELS;
        nextStart();
        choose("good");
        assertTheWayBack();
    }

    // Row 6: a new graphics card

    @Test
    void aNewCardIsOnlyAHint() throws IOException {
        firstStart();
        playAndClose();
        card = WEAK_CARD;
        nextStart();
        assertInUse(Kind.LEVEL, "high");
        assertEquals("high", option("SHADOWS"));
        assertTrue(manager.newCard());
        assertEquals("off", manager.recommendation().level().id());
        choose("off");
        assertFalse(manager.newCard());
    }

    @Test
    void aDriverUpdateIsNoNewCard() throws IOException {
        card = "AMD Radeon RX 6800 (radeonsi, navi21, LLVM 15.0.7, DRM 3.49, 6.2.0)";
        firstStart();
        playAndClose();
        card = "AMD Radeon RX 6800 (radeonsi, navi21, LLVM 17.0.6, DRM 3.57, 6.9.3)";
        nextStart();
        assertFalse(manager.newCard());
    }

    // The size the game renders at

    @Test
    void anotherSizeChangesOnlyTheRecommendation() throws IOException {
        firstStart();
        playAndClose();
        pixels = new Pixels(3840, 2160);
        assertEquals("good", manager.recommendation().level().id());
        assertInUse(Kind.LEVEL, "high");
        assertFalse(manager.newCard());
        nextStart();
        assertInUse(Kind.LEVEL, "high");
        assertEquals("high", option("SHADOWS"));
    }

    @Test
    void theFirstStartOnALargeMonitorTakesALowerLevel() throws IOException {
        pixels = new Pixels(3840, 2160);
        firstStart();
        assertInUse(Kind.LEVEL, "good");
    }

    // Row 7: a crash during the first start with a level

    @Test
    void aCrashAtTheFirstStartTakesTheLowestLevel() throws IOException {
        firstStart();
        crashInTheMenu();
        assertInUse(Kind.LEVEL, "off");
        assertTrue(manager.fellBack());
        nextStart();
        assertInUse(Kind.LEVEL, "off");
        assertFalse(manager.fellBack());
    }

    @Test
    void aStartThatEndsWhileTheGameLoadsIsNoCrashOfTheLevel() throws IOException {
        firstStart();
        for (int i = 0; i < 3; i++) {
            nextStart();
            assertInUse(Kind.LEVEL, "high");
            assertFalse(manager.fellBack());
        }
        crashInTheMenu();
        assertInUse(Kind.LEVEL, "off");
        assertTrue(manager.fellBack());
    }

    @Test
    void aCrashWhileTheFirstChoiceIsBeingSetCountsToo() throws IOException {
        new StateFile(stateFile()).write(new State("high", State.By.SCORE, "NVIDIA GeForce RTX 5050", null, true, true));
        nextStart();
        assertInUse(Kind.LEVEL, "off");
        assertTrue(manager.fellBack());
    }

    @Test
    void theLowestLevelIsSetAgainIfTheGameEndedOnTheWay() throws IOException {
        levels = LEVELS.replace("{ \"id\": \"off\",  \"name\": \"No Shaders\", \"minScore\": 0,  \"shaders\": false },", "");
        pixels = new Pixels(3840, 2160);
        // The pack is chosen by then, its options aren't set
        oculus.endsAt = oculus.loads + 2;
        assertThrows(FakeOculus.GameEnded.class, this::firstStart);
        nextStart();
        assertInUse(Kind.LEVEL, "good");
        assertEquals("true", option("MODPACK"));
        assertTrue(manager.fellBack());
        nextStart();
        assertInUse(Kind.LEVEL, "good");
        assertFalse(manager.fellBack());
    }

    @Test
    void theLowestLevelIsTriedOnlyOnceMore() throws IOException {
        firstStart();
        oculus.endsAt = oculus.loads + 2;
        levels = LEVELS.replace("{ \"id\": \"off\",  \"name\": \"No Shaders\", \"minScore\": 0,  \"shaders\": false },", "");
        assertThrows(FakeOculus.GameEnded.class, this::crashInTheMenu);
        int loads = oculus.loads;
        nextStart();
        assertInUse(Kind.CHANGED, "good");
        assertEquals(loads + 1, oculus.loads, "only the start's own");
    }

    @Test
    void aCrashAfterThePlayerChangedSomethingLeavesIt() throws IOException {
        firstStart();
        oculus.playerSets("SHADOWS", "medium");
        crashInTheMenu();
        assertInUse(Kind.CHANGED, "high");
        assertFalse(manager.fellBack());
    }

    @Test
    void closingBeforeTheMenuIsNoCrashButProvesNothing() throws IOException {
        firstStart();
        manager.closing(false);
        nextStart();
        assertInUse(Kind.LEVEL, "high");
        // This time it crashes
        crashInTheMenu();
        assertInUse(Kind.LEVEL, "off");
        assertTrue(manager.fellBack());
    }

    @Test
    void aLaterCrashMeansNothing() throws IOException {
        firstStart();
        manager.menuOpens();
        manager.provedItself();
        nextStart();
        assertInUse(Kind.LEVEL, "high");
        crashInTheMenu();
        assertInUse(Kind.LEVEL, "high");
    }

    // In doubt nothing changes

    @Test
    void anUnreadableMemoryChangesNothing() throws IOException {
        ownSettings();
        Path file = stateFile();
        Files.createDirectories(file.getParent());
        Files.writeString(file, "{ \"format\": 1, \"state\": ");
        start(null, null);
        assertInUse(Kind.OWN, null);
        assertEquals("medium", option("SHADOWS"));
        assertEquals("{ \"format\": 1, \"state\": ", Files.readString(file));
        choose("high");
        assertTrue(Files.exists(file.resolveSibling("state-unreadable.json")));
        manager.chooseMySettings();
        assertEquals("medium", option("SHADOWS"));
    }

    @Test
    void anUnreadableMemoryLeavesTheWayBack() throws IOException {
        ownSettings();
        start("options.txt", null);
        choose("high");
        Files.writeString(stateFile(), "");
        nextStart();
        assertInUse(Kind.OTHER, null);
        assertEquals("high", option("SHADOWS"));
        // A switch that fails changes nothing about that
        oculus.packs.get(ABZA).profiles.remove("MAX");
        assertEquals(Result.FAILED, choose("max"));
        assertInUse(Kind.OTHER, null);
        nextStart();
        assertInUse(Kind.OTHER, null);
        choose("good");
        assertInUse(Kind.LEVEL, "good");
        assertTheWayBack();
        nextStart();
        assertInUse(Kind.OWN, null);
    }

    @Test
    void aGameThatEndsDuringASwitchLeavesTheWayBack() throws IOException {
        ownSettings();
        // While the pack is loaded, and while its options are set
        for (int load = 1; load <= 2; load++) {
            start("options.txt", null);
            oculus.endsAt = oculus.loads + load;
            assertThrows(FakeOculus.GameEnded.class, () -> choose("high"));
            nextStart();
            assertInUse(Kind.CHANGED, "high");
            choose("good");
            assertTheWayBack();
        }
        // The way back itself
        choose("high");
        oculus.endsAt = oculus.loads + 1;
        assertThrows(FakeOculus.GameEnded.class, manager::chooseMySettings);
        nextStart();
        assertTheWayBack();
    }

    @Test
    void aMissingPackOfMySettingsPushesNoCopyOut() throws IOException {
        oculus.playerPicks(OTHER);
        oculus.playerSets("FOG", "thick");
        start("options.txt", null);
        choose("high");
        Files.delete(game.resolve("shaderpacks/" + OTHER));
        for (int i = 0; i < 25; i++) {
            assertEquals(Result.PACK_MISSING, manager.chooseMySettings());
        }
        assertInUse(Kind.LEVEL, "high");
        assertEquals(1, copiesWith("\"pack\": \"Other.zip\""));
        oculus.install(OTHER).option("FOG", "thin");
        assertEquals(Result.DONE, manager.chooseMySettings());
        assertEquals("thick", option("FOG"));
    }

    @Test
    void withoutACopyNothingIsSwitched() throws IOException {
        ownSettings();
        start("options.txt", null);
        // A file where the folder for the copies has to go
        Files.writeString(game.resolve("config/shaderscompanion/levels/copies"), "in the way");
        assertEquals(Result.NOT_COPIED, choose("high"));
        assertInUse(Kind.OWN, null);
        assertEquals("medium", option("SHADOWS"));
    }

    @Test
    void anUnreadableOptionsFileStopsTheSwitch() throws IOException {
        ownSettings();
        start("options.txt", null);
        Files.writeString(game.resolve("shaderpacks/" + ABZA + ".txt"), "SHADOWS=\\u00zz");
        assertEquals(Result.NOT_COPIED, choose("high"));
        assertEquals("SHADOWS=\\u00zz", Files.readString(game.resolve("shaderpacks/" + ABZA + ".txt")));
    }

    @Test
    void aSwitchThatFailsIsUndone() throws IOException {
        oculus.playerPicks(OTHER);
        oculus.playerSets("FOG", "thick");
        start("options.txt", null);
        oculus.packs.get(ABZA).broken = true;
        assertEquals(Result.FAILED, choose("high"));
        assertInUse(Kind.OWN, null);
        assertEquals(OTHER, oculus.chosen);
        assertEquals("thick", option("FOG"));
    }

    @Test
    void aPresetThePackDoesNotHaveIsUndone() throws IOException {
        ownSettings();
        start("options.txt", null);
        oculus.packs.get(ABZA).profiles.remove("HIGH");
        assertEquals(Result.FAILED, choose("high"));
        assertInUse(Kind.OWN, null);
        assertEquals("medium", option("SHADOWS"));
        assertEquals("1.5", option("EXPOSURE"));
    }

    @Test
    void aFailedFirstChoiceLeavesWhatOculusBeganWith() throws IOException {
        oculus.packs.get(ABZA).broken = true;
        firstStart();
        assertInUse(Kind.OWN, null);
        assertNull(oculus.chosen);
        nextStart();
        assertInUse(Kind.OWN, null);
        assertFalse(manager.fellBack());
    }

    @Test
    void aMissingPackIsNeverChosen() throws IOException {
        Files.delete(game.resolve("shaderpacks/" + ABZA));
        firstStart();
        assertInUse(Kind.LEVEL, "off");
        assertEquals(LevelManager.Block.PACK_MISSING, manager.blockOf(manager.file().level("high")));
        assertEquals(Result.PACK_MISSING, choose("high"));
        assertInUse(Kind.LEVEL, "off");
    }

    @Test
    void everySwitchLeavesACopy() throws IOException {
        ownSettings();
        start("options.txt", null);
        choose("high");
        choose("good");
        try (var copies = Files.list(game.resolve("config/shaderscompanion/levels/copies"))) {
            assertEquals(2, copies.count());
        }
        for (int i = 0; i < 25; i++) {
            choose(i % 2 == 0 ? "high" : "good");
        }
        try (var copies = Files.list(game.resolve("config/shaderscompanion/levels/copies"))) {
            assertEquals(20, copies.count());
        }
        manager.chooseMySettings();
        assertEquals("medium", option("SHADOWS"), "however many switches ago");
    }

    @Test
    void anUnknownOptionInALevelIsLeftOut() throws IOException {
        levels = LEVELS.replace("\"MODPACK\": \"true\"", "\"MODPACK\": \"true\", \"TYPO\": \"1\"");
        firstStart();
        assertInUse(Kind.LEVEL, "high");
        assertNull(option("TYPO"));
    }
}
