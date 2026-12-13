package com.rinkynooble.shaderscompanion.config;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** What is left of a test build's file that held every setting (settings/test-old.json is the one that was written). */
class OldSettingsTest {
    private JsonObject shipped;

    @BeforeEach
    void read() throws IOException {
        try (var in = OldSettingsTest.class.getResourceAsStream("/assets/shaderscompanion/settings/test-old.json")) {
            this.shipped = JsonSettings.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    private void leaves(String expected, JsonObject had) {
        assertEquals(JsonSettings.parse(expected), OldSettings.changes(had, this.shipped));
    }

    private JsonObject dimension(JsonObject file, String name) {
        return file.getAsJsonObject("dimensions").getAsJsonObject(name);
    }

    @Test
    void nothingOfAFileNobodyTouched() {
        this.leaves("{ 'dimensions': {} }", this.shipped.deepCopy());
    }

    @Test
    void whatThePlayerChanged() {
        JsonObject had = this.shipped.deepCopy();
        had.addProperty("_help", "the help then");
        this.dimension(had, "minecraft:overworld").getAsJsonObject("wind").addProperty("speed", 2);
        this.dimension(had, "minecraft:overworld").addProperty("_mine", "a note");
        had.getAsJsonObject("styles").add("own", JsonSettings.parse("{ 'layers': [] }"));
        had.getAsJsonArray("vehicles").add(JsonSettings.parse("{ 'match': ['x:y'] }"));
        this.leaves("{ 'styles': { 'own': { 'layers': [] } }, 'vehicles': [ { 'match': ['x:y'] } ], 'dimensions': { 'minecraft:overworld': { 'wind': { 'speed': 2 }, '_mine': 'a note' } } }", had);
    }

    @Test
    void rulesAroundTheBuiltInOnesKeepThemFollowingTheMod() {
        JsonObject had = this.shipped.deepCopy();
        this.dimension(had, "minecraft:overworld").getAsJsonArray("biomes").add(JsonSettings.parse("{ 'match': ['c'] }"));
        this.leaves("{ 'dimensions': { 'minecraft:overworld': { 'biomes': ['built-in', { 'match': ['c'] } ] } } }", had);
        this.dimension(had, "minecraft:overworld").getAsJsonArray("biomes").remove(0);
        this.leaves("{ 'dimensions': { 'minecraft:overworld': { 'biomes': [ { 'match': ['b'] }, { 'match': ['c'] } ] } } }", had);
    }

    @Test
    void aDimensionThatWasTakenOutStaysOut() {
        JsonObject had = this.shipped.deepCopy();
        had.getAsJsonObject("dimensions").remove("abza:eden");
        this.leaves("{ 'dimensions': { 'abza:eden': false } }", had);
    }

    @Test
    void aDimensionOfTheirOwnIsMeasuredAgainstTheOverworld() {
        JsonObject had = this.shipped.deepCopy();
        JsonObject own = this.dimension(had, "minecraft:overworld").deepCopy();
        own.addProperty("density", 2);
        had.getAsJsonObject("dimensions").add("a:b", own);
        had.getAsJsonObject("dimensions").add("a:c", new JsonObject());
        this.leaves("{ 'dimensions': { 'a:b': { 'density': 2, 'biomes': [ { 'match': ['a'] }, { 'match': ['b'] } ] }, 'a:c': {} } }", had);
    }

    /** A setting left out had the overworld's value in those builds, and has the dimension's own now. */
    @Test
    void aSettingThatWasLeftOutKeepsTheValueItHad() {
        JsonObject had = this.shipped.deepCopy();
        this.dimension(had, "abza:eden").remove("density");
        this.dimension(had, "minecraft:overworld").remove("density");
        this.leaves("{ 'dimensions': { 'abza:eden': { 'density': 1.0 } } }", had);
    }

    @Test
    void aDimensionWithoutItsNamespaceIsMinecrafts() {
        JsonObject had = JsonSettings.parse("{ 'format': 1, 'dimensions': { 'overworld': { 'density': 2, 'biomes': [] }, 'abza:eden': { 'density': 1.4, 'wind': { 'heading': 200, 'speed': 3 } } } }");
        this.leaves("{ 'dimensions': { 'minecraft:overworld': { 'density': 2, 'biomes': [] } } }", had);
    }

    @Test
    void theTextReadsBackTheSame() {
        JsonObject json = JsonSettings.parse("{ 'a': 1, 'b': { 'c': [1, 2, { 'd': 'x' }], 'e': {}, 'f': [] }, 'long': ['" + "y".repeat(400) + "', 'z'] }");
        String text = OldSettings.text(json);
        assertEquals(json, JsonSettings.parse(text));
        assertEquals("{\n  \"a\": 1,\n  \"b\": { \"c\": [1, 2, { \"d\": \"x\" }], \"e\": { }, \"f\": [] },\n  \"long\": [\n    \"" + "y".repeat(400) + "\",\n    \"z\"\n  ]\n}", text);
    }
}
