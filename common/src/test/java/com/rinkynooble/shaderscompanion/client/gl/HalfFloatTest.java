package com.rinkynooble.shaderscompanion.client.gl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class HalfFloatTest {
    @Test
    void everyHalfFloatThereAndBack() {
        for (int bits = 0; bits < 0x7C00; bits++) {
            float value = HalfFloat.toFloat((short) bits);
            assertEquals(bits, HalfFloat.of(value));
            assertEquals(bits, HalfFloat.below(value));
            assertEquals((short) (bits | 0x8000), HalfFloat.of(-value));
            assertEquals(-value, HalfFloat.toFloat((short) (bits | 0x8000)));
        }
    }

    @Test
    void theNearestAndTheOneBelow() {
        for (float value = 1.0E-7F; value < 65000.0F; value *= 1.0137F) {
            float nearest = HalfFloat.toFloat(HalfFloat.of(value));
            float below = HalfFloat.toFloat(HalfFloat.below(value));
            float step = Math.max(value / 1024.0F, 5.9604645E-8F);
            assertTrue(Math.abs(nearest - value) <= step * 0.5F, value + " became " + nearest);
            assertTrue(below <= value && value - below <= step, value + " became " + below);
        }
        assertEquals(65504.0F, HalfFloat.toFloat(HalfFloat.of(1.0E9F)));
        assertEquals(1.0F, HalfFloat.toFloat((short) 0x3C00));
    }
}
