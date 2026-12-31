package com.rinkynooble.shaderscompanion.client.levels;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class PlayedSizeTest {
    private static final Pixels MONITOR = new Pixels(3840, 2160);

    /** Minecraft's own size, CurseForge's on the PC this was written on, and one somebody may have set in the launcher. */
    @ParameterizedTest
    @CsvSource({"854, 480", "1024, 768", "1600, 900"})
    void theLaunchersWindowSaysNothing(int width, int height) {
        PlayedSize size = new PlayedSize();
        Pixels opened = new Pixels(width, height);
        assertEquals(MONITOR, size.of(opened, false, MONITOR));
        assertEquals(MONITOR, size.of(opened, false, MONITOR), "nor later, while nobody has changed it");
        assertEquals(opened, new PlayedSize().of(opened, false, null), "no monitor is known");
    }

    @Test
    void aWindowOfThePlayersOwnCounts() {
        PlayedSize size = new PlayedSize();
        size.of(new Pixels(1024, 768), false, MONITOR);
        assertEquals(new Pixels(2560, 1369), size.of(new Pixels(2560, 1369), false, MONITOR));
        assertEquals(new Pixels(800, 600), size.of(new Pixels(800, 600), false, MONITOR));
        assertEquals(new Pixels(1920, 1080), size.of(new Pixels(1920, 1080), true, MONITOR), "full screen at another resolution");
    }

    @Test
    void fullScreenFromTheStartCounts() {
        assertEquals(new Pixels(1920, 1080), new PlayedSize().of(new Pixels(1920, 1080), true, MONITOR));
    }
}
