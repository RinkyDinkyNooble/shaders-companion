package com.rinkynooble.shaderscompanion.client.lamps;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.rinkynooble.shaderscompanion.api.ShadersCompanionLights;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Lights that are there for a moment. */
class FlashesTest {
    @Test
    void brightAtOnceThenLess() {
        assertEquals(1.0, Flashes.share(0.0, Flashes.SHOT_SECONDS));
        double before = 1.0;
        for (double at = 0.01; at < Flashes.SHOT_SECONDS; at += 0.01) {
            double share = Flashes.share(at, Flashes.SHOT_SECONDS);
            assertTrue(share > 0.0 && share < before);
            before = share;
        }
        assertEquals(0.0, Flashes.share(1.0, Flashes.SHOT_SECONDS));
    }

    @Test
    void whatNobodyTakesDoesntPileUp() {
        ShadersCompanionLights.takeFlashes();
        for (int i = 0; i < 1000; i++) {
            ShadersCompanionLights.flash(i, 0.0, 0.0, 20.0F, 0xFFC27A, 2.0F, 9.0);
        }
        List<ShadersCompanionLights.Flash> flashes = ShadersCompanionLights.takeFlashes();
        assertEquals(64, flashes.size());
        assertEquals(999.0, flashes.get(63).light().x());
        assertEquals(5.0, flashes.get(63).seconds());
        assertEquals(List.of(), ShadersCompanionLights.takeFlashes());
    }
}
