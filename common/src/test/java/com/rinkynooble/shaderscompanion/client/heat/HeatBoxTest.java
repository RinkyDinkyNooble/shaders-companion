package com.rinkynooble.shaderscompanion.client.heat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** The box of blocks the hot air is worked out in. */
class HeatBoxTest {
    private static HeatField.Box box(int x0, int y0, int z0, int x1, int y1, int z1) {
        HeatField.Box box = new HeatField.Box();
        box.set(x0, y0, z0, x1, y1, z1);
        return box;
    }

    private static void is(HeatField.Box box, int x0, int y0, int z0, int x1, int y1, int z1) {
        assertEquals("" + x0 + " " + y0 + " " + z0 + " " + x1 + " " + y1 + " " + z1,
                box.minX + " " + box.minY + " " + box.minZ + " " + box.maxX + " " + box.maxY + " " + box.maxZ);
    }

    @Test
    void aBoxGrowsAroundWhatIsAddedAndNothingAddsNothing() {
        HeatField.Box box = new HeatField.Box();
        assertTrue(box.empty());
        box.add(box(-16, 0, 32, 0, 16, 48));
        is(box, -16, 0, 32, 0, 16, 48);
        box.add(new HeatField.Box());
        is(box, -16, 0, 32, 0, 16, 48);
        box.add(box(16, -16, 32, 32, 0, 48));
        is(box, -16, -16, 32, 32, 16, 48);
    }

    @Test
    void whatLiesOutsideTheWindowIsCutOff() {
        HeatField.Box box = box(-40, -8, -8, 40, 48, 24);
        box.clip(-32, 0, -32, 32, 64, 32);
        is(box, -32, 0, -8, 32, 48, 24);
        box.clip(64, 0, 64, 128, 64, 128);
        assertTrue(box.empty());
        is(box, 0, 0, 0, 0, 0, 0);
    }

    @Test
    void boxesMeetWhereTheyShareABlock() {
        HeatField.Box box = box(0, 0, 0, 16, 16, 16);
        assertTrue(box.meets(box(8, 8, 8, 32, 32, 32)));
        assertFalse(box.meets(box(16, 0, 0, 32, 16, 16)));
        assertFalse(new HeatField.Box().meets(box));
    }

    @Test
    void hotnessRisesSmoothlyBetweenItsLimits() {
        assertEquals(0.0F, HeatPlace.step(30, 45, 15));
        assertEquals(0.5F, HeatPlace.step(30, 45, 37.5F), 1.0E-6F);
        assertEquals(1.0F, HeatPlace.step(30, 45, 150));
    }
}
