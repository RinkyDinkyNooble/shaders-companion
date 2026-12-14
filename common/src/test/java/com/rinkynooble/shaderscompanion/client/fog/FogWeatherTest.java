package com.rinkynooble.shaderscompanion.client.fog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class FogWeatherTest {
    private static final FogConfig.Hours HOURS = new FogConfig.Hours(1.0F, 0.1F, 0.4F, 0.6F, 0.0F, 0.0F);

    @Test
    void theHoursOfADay() {
        assertEquals(0.1F, FogWeather.atHour(HOURS, 0.0F), "noon");
        assertEquals(0.4F, FogWeather.atHour(HOURS, 0.25F), 1.0E-4F, "sunset");
        assertEquals(0.6F, FogWeather.atHour(HOURS, 0.5F), "midnight");
        assertEquals(1.0F, FogWeather.atHour(HOURS, 0.77F), "after sunrise");
        assertEquals(FogWeather.atHour(HOURS, 0.3F), FogWeather.atHour(HOURS, 4.3F), 1.0E-5F);
    }

    @Test
    void nothingJumpsThroughTheDay() {
        float before = FogWeather.atHour(HOURS, 0.0F);
        for (int i = 1; i <= 24000; i++) {
            float now = FogWeather.atHour(HOURS, i / 24000.0F);
            assertTrue(Math.abs(now - before) < 0.002F, "at " + i);
            before = now;
        }
    }
}
