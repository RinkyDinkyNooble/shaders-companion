package com.rinkynooble.shaderscompanion.client.cloud;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.rinkynooble.shaderscompanion.VanillaBiomes;
import com.rinkynooble.shaderscompanion.client.settings.SettingsText;
import com.rinkynooble.shaderscompanion.config.JsonSettings;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import net.minecraft.world.level.biome.Biomes;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The clouds' settings as players write them. */
class CloudConfigTest {
    private static final String OVERWORLD = "minecraft:overworld";

    @TempDir
    Path folder;
    private final JsonSettings<CloudConfig> settings = new JsonSettings<>("clouds", 2, CloudConfig::read);

    private CloudConfig read(String text) throws IOException {
        return SettingsText.read(this.settings, this.folder, text);
    }

    private void fine() {
        assertEquals(List.of(), this.settings.problems());
    }

    @Test
    void theBuiltInSettingsAreWhole() throws IOException {
        CloudConfig config = this.read("");
        this.fine();
        assertEquals(Set.of(OVERWORLD, "abza:eden"), config.dimensions().byDimension().keySet());
        CloudConfig.Profile overworld = config.dimensions().of(OVERWORLD);
        assertEquals("Profile{base=200.0, top=520.0, coverage=0.0, density=1.0, size=2.0, detail=1.0, windHeading=60.0, windSpeed=4.0, color=float[]{1.0, 1.0, 1.0}, ambient=1.0, "
                + "phaseForward=0.8, phaseBack=-0.3, phaseBlend=0.5, powder=1.0, blend=384.0, heal=40.0, interact=true, fallback=Climate{coverage=0.35, type=0.5, density=1.0, storm=0.0}, rules=",
                SettingsText.of(overworld).replaceFirst("\\[Rule.*", ""));
        assertEquals(3, overworld.rules.size());
        CloudConfig.Profile eden = config.dimensions().of("abza:eden");
        assertEquals("0.1 200.0 3.0 0.45 0.5 0", eden.coverage + " " + eden.windHeading + " " + eden.windSpeed + " " + eden.fallback.coverage() + " " + eden.fallback.type() + " " + eden.rules.size());
        assertEquals(SettingsText.of(overworld), SettingsText.of(this.read(SettingsText.shipped("clouds")).dimensions().of(OVERWORLD)));
        this.fine();
    }

    @Test
    void theNewFileHasItsHelpRight() throws IOException {
        String text = SettingsText.shipped("clouds-new");
        this.read(text);
        this.fine();
        String example = text.substring(text.indexOf("//   \"minecraft:overworld\""), text.indexOf("\n{")).replaceAll("(?m)^//", "");
        CloudConfig.Profile overworld = this.read("{ \"dimensions\": {" + example + "} }").dimensions().of(OVERWORLD);
        this.fine();
        assertEquals("160.0 520.0 60.0 2.0 4", overworld.base + " " + overworld.top + " " + overworld.windHeading + " " + overworld.windSpeed + " " + overworld.rules.size());
    }

    @Test
    void aTestBuildsFileBecomesOneThatChangesNothing() throws IOException {
        CloudConfig builtIn = this.read("");
        CloudConfig read = this.read(SettingsText.shipped("clouds-old"));
        this.fine();
        for (String dimension : builtIn.dimensions().byDimension().keySet()) {
            assertEquals(SettingsText.of(builtIn.dimensions().of(dimension)), SettingsText.of(read.dimensions().of(dimension)), dimension);
        }
        assertTrue(Files.readString(this.folder.resolve("shaderscompanion-clouds.json")).endsWith("{\n  \"format\": 2,\n  \"dimensions\": { }\n}\n"));
    }

    @Test
    void aTestBuildsFileKeepsWhatThePlayerChangedInIt() throws IOException {
        List<CloudConfig> read = SettingsText.readOld(this.settings, this.folder, "clouds", 2, file -> {
            JsonObject dimensions = file.getAsJsonObject("dimensions");
            JsonObject overworld = dimensions.getAsJsonObject(OVERWORLD);
            overworld.getAsJsonArray("biomes").add(JsonParser.parseString("{ \"match\": \"a:b\", \"storm\": 1 }"));
            overworld.getAsJsonObject("phase").addProperty("back", -0.5);
            dimensions.getAsJsonObject("abza:eden").addProperty("top", 700);
            dimensions.add("a:own", overworld.deepCopy());
        });
        assertEquals(4, read.get(0).dimensions().of(OVERWORLD).rules.size());
        for (String dimension : List.of(OVERWORLD, "abza:eden", "a:own")) {
            assertEquals(SettingsText.of(read.get(1).dimensions().of(dimension)), SettingsText.of(read.get(0).dimensions().of(dimension)), dimension);
        }
    }

    @Test
    void aLayerTopBelowItsBaseAndAWrongSwitch() throws IOException {
        CloudConfig config = this.read("{ \"dimensions\": { \"overworld\": { \"base\": 600, \"interact\": \"no\", \"heal\": 1 }, \"abza:eden\": false } }");
        CloudConfig.Profile overworld = config.dimensions().of(OVERWORLD);
        assertEquals("664.0 true 10.0", overworld.top + " " + overworld.interact + " " + overworld.heal);
        assertEquals(3, this.settings.problems().size(), this.settings.problems().toString());
        assertNull(config.dimensions().of("abza:eden"));
    }

    @Test
    void whatABiomeHas() throws IOException {
        CloudConfig.Profile overworld = this.read("{ \"dimensions\": { \"overworld\": { \"biomes\": [ { \"match\": \"minecraft:plains\", \"storm\": 0.5, \"color\": \"#FF0000\" }, \"built-in\" ] } } }")
                .dimensions().of(OVERWORLD);
        this.fine();
        CloudConfig.BiomeClouds desert = overworld.of(VanillaBiomes.of(Biomes.DESERT));
        assertEquals("Climate{coverage=0.08, type=0.35, density=1.0, storm=0.0} false", SettingsText.of(desert.climate()) + " " + desert.rains());
        // Plains: temperature 0.8, downfall 0.4
        CloudConfig.BiomeClouds plains = overworld.of(VanillaBiomes.of(Biomes.PLAINS));
        float warmth = (0.8F - 0.15F) / 0.85F;
        assertEquals(0.1F + 0.6F * 0.4F, plains.climate().coverage(), 1.0E-6F);
        assertEquals(0.15F + 0.45F * warmth + 0.4F * warmth * 0.4F, plains.climate().type(), 1.0E-6F);
        assertEquals(0.5F, plains.climate().storm());
        assertArrayEquals(new float[]{1.0F, 0.0F, 0.0F}, plains.color());
        assertEquals("Climate{coverage=0.35, type=0.5, density=1.0, storm=0.0} true", SettingsText.of(overworld.of(null).climate()) + " " + overworld.of(null).rains());
    }
}
