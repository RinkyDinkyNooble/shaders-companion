package com.rinkynooble.shaderscompanion.client.levels;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class LevelsReaderTest {
    @Test
    void aCompleteFile() {
        LevelsReader.Result result = LevelsReader.read("""
                { "mainMenuButton": false, "unknownCard": "light", "cards": { "Radeon 780M": 30 },
                  "levels": [
                    { "id": "none",  "name": "Fast",   "minScore": 0,  "shaders": false },
                    { "id": "light", "name": "Pretty", "minScore": 30, "pack": "LightPack.zip", "profile": "MEDIUM" },
                    { "id": "full",  "name": { "en_us": "Cinema", "de_de": "Kino" }, "minScore": 90, "minVramMb": 6000,
                      "pack": "BigPack.zip", "options": { "shadowDistance": 192, "BLOOM": true, "STYLE": "soft" } } ] }""");
        assertEquals(List.of(), result.errors());
        assertEquals(List.of(), result.warnings());
        LevelsFile file = result.file();
        assertEquals(Map.of("Radeon 780M", 30.0), file.cards());
        assertEquals("light", file.unknownCard());
        assertTrue(!file.mainMenuButton() && !file.level("none").shaders() && file.level("none").pack() == null);
        Level full = file.level("full");
        assertEquals("Kino", full.name("de_de"));
        assertEquals("Cinema", full.name("fr_fr"));
        assertEquals(6000, full.minMemoryMb());
        assertEquals(Map.of("shadowDistance", "192", "BLOOM", "true", "STYLE", "soft"), full.options());
        assertNull(file.level("other"));
    }

    /** Each line: a file with one mistake (with ' for "), and a part of the message about it. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '~', textBlock = """
            { 'levels': [                                                            | it can't be read: line 1
            []                                                                       | must be in { }
            {}                                                                       | levels is missing
            { 'levels': [] }                                                         | missing or empty
            { 'levels': 5 }                                                          | must be a list in [ ]
            { 'levels': [ LEVEL, 5 ] }                                               | level 2 must be a group
            { 'levels': [ { 'name': 'A', 'minScore': 1, 'pack': 'A.zip' } ] }        | level 1: it needs an "id"
            { 'levels': [ { 'id': 'My Level', 'name': 'A', 'minScore': 1, 'pack': 'A.zip' } ] } | small letters
            { 'levels': [ { 'id': 'a', 'minScore': 1, 'pack': 'A.zip' } ] }          | it needs a "name"
            { 'levels': [ { 'id': 'a', 'name': { 'de_de': 'A' }, 'minScore': 1, 'pack': 'A.zip' } ] } | "en_us"
            { 'levels': [ { 'id': 'a', 'name': { 'en_us': 'A', 'de_de': 5 }, 'minScore': 1, 'pack': 'A.zip' } ] } | level 1 name: de_de must be a text
            { 'levels': [ { 'id': 'a', 'name': 'A', 'pack': 'A.zip' } ] }            | it needs a "minScore"
            { 'levels': [ { 'id': 'a', 'name': 'A', 'minScore': '1', 'pack': 'A.zip' } ] } | minScore must be a number
            { 'levels': [ { 'id': 'a', 'name': 'A', 'minScore': -1, 'pack': 'A.zip' } ] }  | is outside 0.0
            { 'levels': [ { 'id': 'a', 'name': 'A', 'minScore': 1 } ] }              | it needs a "pack"
            { 'levels': [ { 'id': 'a', 'name': 'A', 'minScore': 1, 'pack': '../A.zip' } ] } | without a path
            { 'levels': [ { 'id': 'a', 'name': 'A', 'minScore': 1, 'pack': 'D:A.zip' } ] } | without a path
            { 'levels': [ { 'id': 'a', 'name': 'A', 'minScore': 1, 'pack': 'A?.zip' } ] } | without a path
            { 'levels': [ { 'id': 'a', 'name': 'A', 'minScore': 1, 'pack': '..' } ] } | without a path
            { 'levels': [ { 'id': 'a', 'name': 'A', 'minScore': 1, 'pack': '' } ] } | without a path
            { 'levels': [ { 'id': 'a', 'name': 'A', 'minScore': 1, 'pack': 5 } ] }   | pack must be a text
            { 'levels': [ { 'id': 'a', 'name': 'A', 'minScore': 1, 'shaders': 'no' } ] } | true or false
            { 'levels': [ { 'id': 'a', 'name': 'A', 'minScore': 1, 'pack': 'A.zip', 'options': { 'X': [1, 2] } } ] } | X needs one value
            { 'levels': [ { 'id': 'a', 'name': 'A', 'automatic': false, 'pack': 'A.zip' } ] } | none is left for the first start
            { 'levels': [ LEVEL, LEVEL ] }                                           | two levels have the id "a"
            { 'levels': [ LEVEL ], 'unknownCard': 'b' }                              | no level has this id
            { 'levels': [ LEVEL ], 'cards': { 'RTX 3060': 'fast' } }                 | cards: RTX 3060 must be a number
            """)
    void oneMistakeAndTheFileIsNotUsed(String json, String message) {
        LevelsReader.Result result = LevelsReader.read(json.replace("LEVEL", "{ 'id': 'a', 'name': 'A', 'minScore': 1, 'pack': 'A.zip' }").replace('\'', '"'));
        assertNull(result.file());
        assertTrue(result.errors().stream().anyMatch(error -> error.contains(message)), result.errors()::toString);
        assertTrue(result.errors().stream().noneMatch(error -> error.contains("used)") || error.contains("left out")), result.errors()::toString);
    }

    @Test
    void allMistakesAtOnce() {
        LevelsReader.Result result = LevelsReader.read("""
                { "levels": [ { "id": "a", "minScore": 1, "pack": "A.zip" }, { "id": "b", "name": "B", "minScore": 2 } ] }""");
        assertEquals(2, result.errors().size());
    }

    @Test
    void tooManyLevels() {
        StringBuilder levels = new StringBuilder();
        for (int i = 0; i < 11; i++) {
            levels.append(i == 0 ? "" : ",").append("{\"id\":\"l").append(i).append("\",\"name\":\"L\",\"minScore\":").append(i).append(",\"pack\":\"A.zip\"}");
        }
        assertTrue(LevelsReader.read("{\"levels\":[" + levels + "]}").errors().get(0).contains("only 10 fit"));
    }

    @Test
    void commentsAndACommaTooManyDoNoHarm() {
        LevelsReader.Result result = LevelsReader.read("""
                // The levels
                { "_note": "mine", "levels": [ { "id": "a", "name": "A", "minScore": 1, "pack": "A.zip" }, ] }""");
        assertEquals(1, result.file().levels().size());
        assertEquals(List.of(), result.warnings());
    }

    @Test
    void slipsThatDoNoHarmAreWarnings() {
        LevelsReader.Result result = LevelsReader.read("""
                { "levels": [ { "id": "a", "name": "A", "minScore": 1, "minVRAMMb": 4000, "pack": "A.zip" },
                              { "id": "b", "name": "B", "minScore": 1, "shaders": false, "profile": "LOW" } ] }""");
        assertNotNull(result.file());
        assertEquals(3, result.warnings().size());
        assertTrue(result.warnings().get(2).contains("no setting minVRAMMb"), result.warnings()::toString);
    }
}
