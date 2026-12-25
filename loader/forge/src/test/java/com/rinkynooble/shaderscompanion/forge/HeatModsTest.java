package com.rinkynooble.shaderscompanion.forge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import org.junit.jupiter.api.Test;

class HeatModsTest {
    @Test
    void withoutTheModsClassesThereIsNoReader() {
        assertThrows(ClassNotFoundException.class, HeatMods.ColdSweat::new);
        assertThrows(ClassNotFoundException.class, HeatMods.AdAstra::new);
        assertThrows(ClassNotFoundException.class, HeatMods.Mekanism::new);
    }

    /** Rows as Cold Sweat's world.toml has them. */
    @Test
    void coldSweatsHotBlocksBecomeRules() {
        assertEquals("0.998 minecraft:lava", HeatMods.ColdSweat.line(List.of("minecraft:lava", 30, 7, "f", 200, "", "", 1000, true)));
        assertEquals("0.832 #minecraft:campfires[lit=true]", HeatMods.ColdSweat.line(List.of("#minecraft:campfires", 25, 7, "f", 50, "lit=true", " ", 400)));
        assertEquals("0.599 a:b[x=1,y=2] a:c[x=1,y=2]", HeatMods.ColdSweat.line(List.of("a:b, a:c", 10.0, 7, "c", 50, "x=1, y=2")));
        assertEquals("1.000 a:b", HeatMods.ColdSweat.line(List.of("a:b", 2.0)));
        assertNull(HeatMods.ColdSweat.line(List.of("minecraft:ice", -10, 4, "f", 24, "", "", 33)));
        assertNull(HeatMods.ColdSweat.line(List.of("minecraft:lava")));
        assertNull(HeatMods.ColdSweat.line(List.of(1, 2, 3)));
    }
}
