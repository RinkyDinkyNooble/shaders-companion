package com.rinkynooble.shaderscompanion.client.fog;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.rinkynooble.shaderscompanion.client.world.AirSources;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class FogMoversTest {
    private static final AABB BODY = new AABB(10, 5, 10, 12, 7, 12);
    private final FogMovers movers = new FogMovers();

    @Test
    void aBodyPushesTheAirItsWayAndPartsTheFogWhenFast() {
        this.movers.add(BODY, new Vec3(14, 0, 0), false);
        this.movers.add(BODY, new Vec3(1.5, 0, 0), false);
        assertArrayEquals(new float[]{11, 6, 11, 0.5F, 1.7F, 1.35F, 1.7F, 0, 14, 0, 0, 0}, this.movers.place(0), 1.0E-5F);
        assertEquals(0.0F, this.movers.place(1)[3]);
    }

    @Test
    void whatThePlayerLooksOutOfPushesOnlyBehind() {
        this.movers.add(BODY, new Vec3(14, 0, 0), true);
        float[] place = this.movers.place(0);
        assertTrue(place[0] + (place[4] + 0.5F) * 4.0F / 3.0F <= 11 - 2.99F, "reaches to " + place[0]);
    }

    @Test
    void underItsRotorABodyPushesNothingUpOrDown() {
        assertEquals(new Vec3(3, 0, 4), FogMovers.push(new Vec3(3, 6, 4), true));
        assertEquals(new Vec3(3, 6, 4), FogMovers.push(new Vec3(3, 6, 4), false));
    }

    @Test
    void aSourceBlowsItsOwnWayOutOfAFlatDisc() {
        this.movers.add(new AirSources.Source(new Vec3(120, 70, -30), new Vec3(0, -1, 0), 8, 5, 0.25), new Vec3(100, 50, -60));
        float[] place = this.movers.place(0);
        assertArrayEquals(new float[]{20, 20, 30, 0.25F, 3.5F, 0.75F, 3.5F, 0, 0, -8, 0, 0}, place, 1.0E-5F);
        assertEquals("0 things moving in it, 1 rotors blowing", this.movers.status());
    }

    @Test
    void rotorsLeavePlacesToWhatMoves() {
        assertTrue(FogMovers.MOST_SOURCES < FogMovers.MOST);
    }
}
