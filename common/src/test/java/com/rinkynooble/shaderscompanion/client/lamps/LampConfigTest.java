package com.rinkynooble.shaderscompanion.client.lamps;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.rinkynooble.shaderscompanion.client.settings.SettingsText;
import com.rinkynooble.shaderscompanion.config.JsonSettings;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The lights file as players and modpacks write it. */
class LampConfigTest {
    @TempDir
    Path folder;
    private final JsonSettings<LampConfig> settings = new JsonSettings<>("lights", 1, LampConfig::read);

    private LampConfig read(String text) throws IOException {
        return SettingsText.read(this.settings, this.folder, text);
    }

    private void oneProblem(String part) {
        assertEquals(1, this.settings.problems().size(), () -> this.settings.problems().toString());
        assertTrue(this.settings.problems().get(0).contains(part), () -> this.settings.problems().toString());
    }

    @Test
    void nothingShinesByItself() throws IOException {
        assertTrue(this.read("").isEmpty());
        assertEquals(List.of(), this.settings.problems());
    }

    /** The file as the modpack was told to write it. */
    @Test
    void theModpacksFile() throws IOException {
        LampConfig config = this.read("""
                {
                  "format": 1,
                  "lights": {
                    "handheld": { "shape": "cone", "angle": 25, "core": 12, "reach": 32, "color": "#FFF2BF", "strength": 1.0 },
                    "weapon":   { "shape": "cone", "angle": 14, "core": 6, "reach": 96, "color": "#FFF2BF", "strength": 1.0 }
                  },
                  "items": { "abza:flashlight": "handheld" },
                  "taczAttachments": { "abza:weapon_light": "weapon" }
                }""");
        assertEquals(List.of(), this.settings.problems());
        assertEquals(Set.of("abza:flashlight"), config.items().keySet());
        LampLook gun = config.attachments().get("abza:weapon_light");
        assertEquals("true 14.0 6.0 96.0 1.0", gun.cone() + " " + gun.angle() + " " + gun.core() + " " + gun.reach() + " " + gun.strength());
        assertArrayEquals(new float[]{1.0F, 0.8880F, 0.5210F}, gun.color(), 0.001F);
    }

    @Test
    void whatALightLeavesOutIsTheBuiltInOnes() throws IOException {
        LampConfig config = this.read("{ \"lights\": { \"weapon\": { \"reach\": 50 }, \"mine\": { \"angle\": 50 } }, \"items\": { \"torch\": \"weapon\", \"a:b\": \"mine\" } }");
        assertEquals(List.of(), this.settings.problems());
        assertEquals("14.0 50.0", config.items().get("minecraft:torch").angle() + " " + config.items().get("minecraft:torch").reach());
        assertEquals("50.0 24.0", config.items().get("a:b").angle() + " " + config.items().get("a:b").core());
    }

    @Test
    void aLightThatIsntThere() throws IOException {
        assertTrue(this.read("{ \"items\": { \"a:b\": \"hanheld\" } }").isEmpty());
        this.oneProblem("there is no light hanheld");
    }

    @Test
    void notAnId() throws IOException {
        assertTrue(this.read("{ \"taczAttachments\": { \"A b\": \"weapon\" } }").isEmpty());
        this.oneProblem("A b isn't an id");
    }

    @Test
    void numbersOutOfRange() throws IOException {
        assertEquals(75.0F, this.read("{ \"lights\": { \"x\": { \"angle\": 120, \"core\": 5 } }, \"items\": { \"a:b\": \"x\" } }").items().get("a:b").angle());
        this.oneProblem("angle 120.0 is outside");
        assertEquals(10.0F, this.read("{ \"lights\": { \"x\": { \"angle\": 10, \"core\": 20 } }, \"items\": { \"a:b\": \"x\" } }").items().get("a:b").core());
        this.oneProblem("core 20.0 is wider");
    }

    @Test
    void allRound() throws IOException {
        LampLook lantern = this.read("{ \"lights\": { \"x\": { \"shape\": \"point\", \"reach\": 30 } }, \"items\": { \"a:b\": \"x\" } }").items().get("a:b");
        assertEquals("false 30.0", lantern.cone() + " " + lantern.reach());
        assertEquals(List.of(), this.settings.problems());
        assertEquals(64.0F, this.read("{ \"lights\": { \"x\": { \"shape\": \"point\", \"reach\": 200 } }, \"items\": { \"a:b\": \"x\" } }").items().get("a:b").reach());
        this.oneProblem("reach 200.0 is outside");
    }

    @Test
    void everyGunFlashesByItself() throws IOException {
        LampLook muzzle = this.read("").flash("tacz:ak47");
        assertEquals("false 28.0 2.0", muzzle.cone() + " " + muzzle.reach() + " " + muzzle.strength());
    }

    @Test
    void flashesByGun() throws IOException {
        LampConfig config = this.read("""
                {
                  "lights": { "muzzle": { "strength": 1.0 }, "small": { "shape": "point", "reach": 8 } },
                  "taczMuzzleFlashes": { "tacz:m249": "none", "tacz:glock_17": "small" }
                }""");
        assertEquals(List.of(), this.settings.problems());
        assertNull(config.flash("tacz:m249"));
        assertEquals(8.0F, config.flash("tacz:glock_17").reach());
        assertEquals("28.0 1.0", config.flash("tacz:ak47").reach() + " " + config.flash("tacz:ak47").strength());
        assertNull(this.read("{ \"taczMuzzleFlashes\": { \"*\": \"none\" } }").flash("tacz:ak47"));
    }

    /** It takes no lamp's place then. */
    @Test
    void aLightWithoutStrengthIsOff() throws IOException {
        LampConfig config = this.read("{ \"lights\": { \"weapon\": { \"strength\": 0 }, \"muzzle\": { \"strength\": 0 } }, \"items\": { \"a:b\": \"weapon\" } }");
        assertEquals(List.of(), this.settings.problems());
        assertTrue(config.isEmpty());
        assertNull(config.flash("tacz:ak47"));
    }

    /** Only shots can be named none or by a star. */
    @Test
    void noStarForItems() throws IOException {
        assertTrue(this.read("{ \"items\": { \"*\": \"weapon\" } }").isEmpty());
        this.oneProblem("* isn't an id");
    }
}
