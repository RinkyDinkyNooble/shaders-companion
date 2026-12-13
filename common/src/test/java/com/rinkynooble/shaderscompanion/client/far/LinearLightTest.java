package com.rinkynooble.shaderscompanion.client.far;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class LinearLightTest {
    private static int average(LinearLight.Texels texels, int size) {
        float[] mean = LinearLight.mean(texels, 0, 0, size, size);
        return LinearLight.rgba(mean[0], mean[1], mean[2], mean[3], mean[3]);
    }

    @Test
    void oneColourComesBackAsItIs() {
        for (int channel = 0; channel < 256; channel++) {
            int colour = 0xFF000000 | channel | 255 - channel << 8 | 128 << 16;
            assertEquals(colour, average((x, y) -> colour, 16));
        }
    }

    /** Black and white average to half the light, which is brighter than half the encoded value; clear texels don't count. */
    @Test
    void averagesAreOfTheLight() {
        int mixed = average((x, y) -> (x + y) % 2 == 0 ? 0xFFFFFFFF : 0xFF000000, 16);
        assertEquals(186, mixed & 0xFF);
        int halfClear = average((x, y) -> x < 8 ? 0xFF2040C0 : 0x00FFFFFF, 16);
        assertEquals(0x2040C0, halfClear & 0xFFFFFF);
        assertEquals(128, halfClear >>> 24);
    }

    /** A picture drawn in larger pixels has the same average, and reads no more than 32 x 32 of them. */
    @Test
    void highResolutionTexturesAreSampled() {
        LinearLight.Texels small = (x, y) -> 0xFF000000 | x * 16 | y * 16 << 8 | (x ^ y) << 20;
        int[] reads = {0};
        LinearLight.Texels large = (x, y) -> {
            reads[0]++;
            return small.at(x / 32, y / 32);
        };
        assertEquals(average(small, 16), average(large, 512));
        assertTrue(reads[0] <= 32 * 32, reads[0] + " reads");
    }
}
