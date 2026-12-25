package com.rinkynooble.shaderscompanion.far.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class ChoiceTest {
    private static boolean has(List<String> entries, String id, String group, String... tags) {
        return new Choice(entries).has(id, group, List.of(tags)::contains);
    }

    @Test
    void anIdAModATagOrAGroupChooses() {
        assertTrue(has(List.of("player"), "minecraft:player", null));
        assertTrue(has(List.of(" minecraft:boat "), "minecraft:boat", null));
        assertFalse(has(List.of("minecraft:boat"), "minecraft:chest_boat", null));
        assertTrue(has(List.of("immersive_aircraft:*"), "immersive_aircraft:biplane", null));
        assertFalse(has(List.of("immersive_aircraft:*"), "minecraft:boat", null));
        assertTrue(has(List.of("#raiders"), "minecraft:pillager", null, "minecraft:raiders"));
        assertFalse(has(List.of("#raiders"), "minecraft:zombie", null));
        assertTrue(has(List.of("@superbwarfare_vehicles"), "addon:tank", "superbwarfare_vehicles"));
        assertFalse(has(List.of("@superbwarfare_vehicles"), "superbwarfare:c4", null));
        assertFalse(has(List.of(), "minecraft:player", null));
    }

    @Test
    void anExclamationMarkLeavesOut() {
        List<String> entries = List.of("!superbwarfare:drone", "@superbwarfare_vehicles", "minecraft:*", "!#bosses");
        assertFalse(has(entries, "superbwarfare:drone", "superbwarfare_vehicles"));
        assertTrue(has(entries, "superbwarfare:truck", "superbwarfare_vehicles"));
        assertFalse(has(entries, "minecraft:wither", null, "minecraft:bosses"));
    }

    @Test
    void whatMeansNothingIsNamed() {
        assertEquals(List.of("Player One", "a:b:c", "*"), new Choice(List.of("Player One", "a:b:c", "*", "minecraft:player")).unknown);
    }
}
