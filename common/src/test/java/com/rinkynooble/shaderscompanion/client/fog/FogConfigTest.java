package com.rinkynooble.shaderscompanion.client.fog;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.rinkynooble.shaderscompanion.VanillaBiomes;
import com.rinkynooble.shaderscompanion.client.settings.SettingsText;
import com.rinkynooble.shaderscompanion.config.JsonSettings;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.world.level.biome.Biomes;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The fog's settings as players write them. */
class FogConfigTest {
    private static final String OVERWORLD = "minecraft:overworld";

    @TempDir
    Path folder;
    private final JsonSettings<FogConfig> settings = new JsonSettings<>("fog", 3, FogConfig::read);

    private FogConfig read(String text) throws IOException {
        return SettingsText.read(this.settings, this.folder, text);
    }

    /** With one dimension's settings. */
    private FogConfig.Profile read(String dimension, String entries) throws IOException {
        return this.read("{ \"dimensions\": { \"" + dimension + "\": {" + entries + "} } }").dimensions().of(dimension);
    }

    private void fine() {
        assertEquals(List.of(), this.settings.problems());
    }

    @Test
    void theBuiltInSettingsAreWhole() throws IOException {
        FogConfig config = this.read("");
        this.fine();
        assertEquals(Set.of(OVERWORLD, "abza:eden", "abza:interloper", "abza:cinder", "abza:umbra"), config.dimensions().byDimension().keySet());
        FogConfig.Profile overworld = config.dimensions().of(OVERWORLD);
        assertEquals("mist", overworld.style.name());
        assertEquals(List.of("mist", "dust"), overworld.styles().stream().map(FogConfig.Style::name).toList());
        assertEquals(new FogConfig.Hours(1.0F, 0.08F, 0.35F, 0.6F, 0.55F, 0.6F), overworld.hours);
        assertEquals("1.0 1.0 60.0 0.8 1.0 0.5", overworld.density + " " + overworld.height + " " + overworld.windHeading + " " + overworld.windSpeed + " " + overworld.lampGlow + " "
                + overworld.moisture);
        FogConfig.Profile eden = config.dimensions().of("abza:eden");
        assertEquals(new FogConfig.Hours(1.0F, 0.45F, 0.7F, 0.8F, 0.55F, 0.6F), eden.hours);
        assertEquals("1.4 200.0 0.8 0.8", eden.density + " " + eden.windHeading + " " + eden.windSpeed + " " + eden.moisture);
        assertEquals(List.of(), eden.rules);
        assertEquals(List.of(), config.dimensions().of("abza:umbra").styles());
        // As a file of the player's it has no setting the mod doesn't know, and changes nothing
        String builtIn = SettingsText.of(config.dimensions().of(OVERWORLD));
        assertEquals(builtIn, SettingsText.of(this.read(SettingsText.shipped("fog")).dimensions().of(OVERWORLD)));
        this.fine();
    }

    @Test
    void theNewFileHasItsHelpRight() throws IOException {
        String text = SettingsText.shipped("fog-new");
        this.read(text);
        this.fine();
        // The example in it, with the comment signs taken away
        String example = text.substring(text.indexOf("//   \"minecraft:overworld\""), text.indexOf("\n{")).replaceAll("(?m)^//", "");
        FogConfig.Profile overworld = this.read("{ \"dimensions\": {" + example + "} }").dimensions().of(OVERWORLD);
        this.fine();
        assertEquals(1.5F, overworld.density);
        assertEquals(new FogConfig.Hours(1.0F, 0.3F, 0.35F, 0.6F, 0.55F, 0.6F), overworld.hours);
        assertEquals(2, overworld.rules.size());
    }

    @Test
    void aTestBuildsFileBecomesOneThatChangesNothing() throws IOException {
        FogConfig builtIn = this.read("");
        FogConfig read = this.read(SettingsText.shipped("fog-old"));
        this.fine();
        for (String dimension : builtIn.dimensions().byDimension().keySet()) {
            assertEquals(SettingsText.of(builtIn.dimensions().of(dimension)), SettingsText.of(read.dimensions().of(dimension)), dimension);
        }
        String written = java.nio.file.Files.readString(this.folder.resolve("shaderscompanion-fog.json"));
        assertFalse(written.contains("\"style\": \"mist\""), written);
        assertTrue(written.startsWith("// Your fog settings"), written);
    }

    @Test
    void aTestBuildsFileKeepsWhatThePlayerChangedInIt() throws IOException {
        List<FogConfig> read = SettingsText.readOld(this.settings, this.folder, "fog", 3, file -> {
            JsonObject styles = file.getAsJsonObject("styles");
            styles.getAsJsonObject("mist").getAsJsonArray("layers").add(JsonParser.parseString("{ \"from\": \"altitude\", \"height\": 200 }"));
            styles.getAsJsonObject("dust").getAsJsonArray("layers").remove(1);
            styles.getAsJsonObject("haze").getAsJsonArray("layers").get(0).getAsJsonObject().addProperty("density", 0.5);
            JsonObject dimensions = file.getAsJsonObject("dimensions");
            JsonArray rules = dimensions.getAsJsonObject("minecraft:overworld").getAsJsonArray("biomes");
            rules.add(JsonParser.parseString("{ \"match\": \"a:b\", \"style\": \"haze\" }"));
            dimensions.getAsJsonObject("abza:eden").addProperty("density", 2);
            dimensions.remove("abza:umbra");
            dimensions.add("a:own", dimensions.get("abza:eden").deepCopy());
            file.getAsJsonArray("vehicles").add(JsonParser.parseString("{ \"match\": \"a:car\" }"));
        });
        Map<String, FogConfig.Profile> upgraded = read.get(0).dimensions().byDimension();
        assertEquals(List.of(FogConfig.FROM_HOLLOWS, FogConfig.FROM_LAND, FogConfig.FROM_ALTITUDE),
                upgraded.get(OVERWORLD).style.layers().stream().map(FogConfig.Layer::from).toList());
        assertNull(upgraded.get("abza:umbra"));
        for (String dimension : upgraded.keySet()) {
            assertEquals(SettingsText.of(read.get(1).dimensions().of(dimension)), SettingsText.of(upgraded.get(dimension)), dimension);
        }
        assertEquals(SettingsText.of(read.get(1).cabins()), SettingsText.of(read.get(0).cabins()));
    }

    @Test
    void layersOfTheirOwnAroundTheBuiltInOnes() throws IOException {
        FogConfig config = this.read("{ \"styles\": { \"mist\": { \"layers\": [ { \"height\": 99 }, \"built-in\" ] } } }");
        this.fine();
        assertEquals(3, config.dimensions().of(OVERWORLD).style.layers().size());
        assertEquals(99.0F, config.dimensions().of(OVERWORLD).style.layers().get(0).height());
    }

    @Test
    void dimensionsByShortNameByNoneAndNew() throws IOException {
        FogConfig config = this.read("{ \"dimensions\": { \"overworld\": { \"density\": 2 }, \"abza:eden\": false, \"a:b\": {}, \"no id\": {}, \"_note\": 1 } }");
        assertEquals(2.0F, config.dimensions().of(OVERWORLD).density);
        assertNull(config.dimensions().of("abza:eden"));
        FogConfig.Profile own = config.dimensions().of("a:b");
        assertEquals("mist", own.style.name());
        assertEquals(1.0F, own.density);
        assertEquals(List.of(), own.rules);
        assertEquals(List.of("dimensions: no id isn't a dimension's id; left out"), this.settings.problems());
    }

    @Test
    void stylesOfTheirOwnAndChangedOnes() throws IOException {
        FogConfig config = this.read("""
                { "styles": { "mist": { "layers": [ { "from": "altitude", "height": 90, "rain": 1 } ] }, "deep": { "layers": [ { "from": "hollows" } ] } },
                  "dimensions": { "minecraft:overworld": { "biomes": [ { "match": "minecraft:swamp", "style": "deep" }, "built-in", { "match": ["a:*"], "style": "fgo" } ] } } }""");
        FogConfig.Profile overworld = config.dimensions().of(OVERWORLD);
        FogConfig.Layer mist = overworld.style.layers().get(0);
        assertEquals(FogConfig.FROM_ALTITUDE, mist.from());
        assertEquals(new FogConfig.Hours(1.0F, 1.0F, 1.0F, 1.0F, 1.0F, 0.0F), mist.hours());
        assertEquals(1.0F, overworld.rules.get(0).style().layers().get(0).gathers());
        assertNull(overworld.rules.get(0).style().layers().get(0).hours());
        assertEquals(List.of("deep", "dust", "none"), overworld.rules.stream().map(rule -> rule.style().name()).toList());
        assertEquals(List.of("dimensions minecraft:overworld biome rule 3: there is no style fgo (there are mist, dust, haze, deep, none); no fog there"), this.settings.problems());
    }

    @Test
    void limitsAreNamed() throws IOException {
        StringBuilder styles = new StringBuilder();
        StringBuilder rules = new StringBuilder();
        for (int i = 0; i < 9; i++) {
            styles.append(i == 0 ? "" : ", ").append("\"s").append(i).append("\": { \"layers\": [ {}, {}, {}, {}, {}, {}").append(i == 0 ? ", {}" : "").append(" ] }");
            rules.append(i == 0 ? "" : ", ").append("{ \"match\": \"a:").append(i).append("\", \"style\": \"s").append(i).append("\", \"density\": ").append(i).append(" }");
        }
        FogConfig config = this.read("{ \"styles\": { " + styles + " }, \"dimensions\": { \"minecraft:overworld\": { \"biomes\": [ " + rules + " ] } } }");
        FogConfig.Profile overworld = config.dimensions().of(OVERWORLD);
        assertEquals(6, overworld.rules.get(0).style().layers().size());
        assertEquals(FogConfig.MOST_DENSITY, overworld.rules.get(8).density());
        List<String> problems = this.settings.problems();
        assertTrue(problems.contains("styles s0: a style has at most 6 layers; the others are left out"), problems.toString());
        assertTrue(problems.contains("dimensions minecraft:overworld: a dimension uses at most 8 styles; no fog where it would be s7, s8"), problems.toString());
        assertEquals(6, problems.size(), "and the four densities above 4: " + problems);
    }

    @Test
    void vehicles() throws IOException {
        FogConfig config = this.read("{ \"vehicles\": [ { \"match\": [\"pig\", \"a:*\"], \"clear\": [1, 2, 99] }, { \"match\": [\"b:c\"], \"clear\": 0 }, { \"clear\": 1 }, { \"match\": \"c:d\", \"clear\": \"x\" } ] }");
        assertEquals(SettingsText.of(new FogConfig.Cabin(List.of("minecraft:pig"), List.of("a"), 1.0F, 2.0F, 32.0F)), SettingsText.of(config.cabins().get(0)));
        assertEquals(0.0F, config.cabins().get(1).width());
        assertEquals(2.5F, config.cabins().get(2).length());
        assertEquals(2, this.settings.problems().size(), this.settings.problems().toString());
    }

    @Test
    void whatABiomeHas() throws IOException {
        FogConfig.Profile overworld = this.read(OVERWORLD, """
                "biomes": [ { "match": ["minecraft:desert"], "style": "haze", "density": 2, "color": "#FF0000" }, { "match": ["minecraft:plains"], "moisture": 0.9 },
                { "match": ["minecraft:*"], "style": "none" } ]""");
        this.fine();
        FogConfig.BiomeFog desert = overworld.of(VanillaBiomes.of(Biomes.DESERT));
        assertEquals("haze", desert.style().name());
        assertEquals(2.0F, desert.density());
        assertArrayEquals(new float[]{1.0F, 0.0F, 0.0F}, desert.color());
        assertEquals(0.0F, desert.moisture(), "it never rains there");
        FogConfig.BiomeFog plains = overworld.of(VanillaBiomes.of(Biomes.PLAINS));
        assertEquals("mist 1.0 0.9", plains.style().name() + " " + plains.density() + " " + plains.moisture());
        FogConfig.BiomeFog jungle = overworld.of(VanillaBiomes.of(Biomes.JUNGLE));
        assertSame(FogConfig.NONE, jungle.style());
        assertEquals(0.9F, jungle.moisture());
        assertEquals("mist 0.5", overworld.of(null).style().name() + " " + overworld.of(null).moisture());
    }

    @Test
    void aStyleKeepsItsPlaceWhileAMapIsShown() throws IOException {
        String text = "{ \"dimensions\": { \"minecraft:overworld\": { \"style\": \"%s\", \"biomes\": [ { \"match\": \"a:b\", \"style\": \"%s\" } ] } } }";
        List<FogConfig.Style> before = this.read(text.formatted("mist", "dust")).dimensions().of(OVERWORLD).styles();
        List<FogConfig.Style> after = this.read(text.formatted("dust", "haze")).dimensions().of(OVERWORLD).styles();
        FogPlaces shown = new FogPlaces(before, null);
        assertEquals("mist, dust", names(shown));
        FogPlaces next = new FogPlaces(after, shown);
        assertEquals("mist, dust, haze", names(next));
        assertSame(after.get(0), next.style(1), "with what the style is now");
        assertEquals(1, next.of(after.get(0)));
        next.forgetUnused();
        assertEquals("-, dust, haze", names(next));
        assertEquals("mist, dust, haze", names(new FogPlaces(before, next)));
        assertEquals(-1, next.of(FogConfig.NONE));
    }

    private static String names(FogPlaces places) {
        List<String> names = new java.util.ArrayList<>();
        for (int i = 0; i < places.count(); i++) {
            names.add(places.style(i) == null ? "-" : places.style(i).name());
        }
        return String.join(", ", names);
    }
}
