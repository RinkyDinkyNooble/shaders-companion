package com.rinkynooble.shaderscompanion.client.world;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class AirSourcesTest {
    private static final AirSources.Source WIND = new AirSources.Source(Vec3.ZERO, new Vec3(0, -1, 0), 8, 4, 0.25);
    private static int asked;

    @Test
    void aReaderThatFailsIsNotAskedAgainAndTheOthersAre() {
        assertNull(AirSources.of(null, 1.0F));
        AirSources.add((entity, partialTick) -> {
            asked++;
            throw new IllegalStateException("another version");
        });
        AirSources.add((entity, partialTick) -> WIND);
        assertEquals(WIND, AirSources.of(null, 1.0F));
        assertEquals(WIND, AirSources.of(null, 1.0F));
        assertEquals(1, asked);
        AirSources.toggle();
        assertNull(AirSources.of(null, 1.0F), "switched off");
        AirSources.toggle();
        assertEquals(WIND, AirSources.of(null, 1.0F));
    }
}
