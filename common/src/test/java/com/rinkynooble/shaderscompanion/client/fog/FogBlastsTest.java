package com.rinkynooble.shaderscompanion.client.fog;

import static org.junit.jupiter.api.Assertions.assertEquals;

import net.minecraft.world.phys.AABB;
import org.junit.jupiter.api.Test;

class FogBlastsTest {
    private static final AABB WINDOW = new AABB(0, 0, 0, 96, 48, 96);
    private final FogBlasts blasts = new FogBlasts();

    private void explosion(double x) {
        this.blasts.explosion(x, 20, 20, 4.0F, WINDOW);
    }

    private void steps(int count) {
        for (int i = 0; i < count; i++) {
            this.blasts.step(0, 0, 0);
        }
    }

    @Test
    void theParticlesOfAnExplosionDoNotCountAgain() {
        this.explosion(20);
        this.blasts.particle(20, 20, 20, false, WINDOW);
        this.blasts.particle(24, 21, 20, true, WINDOW);
        assertEquals(1, this.blasts.count());
    }

    @Test
    void particlesAloneAreAnExplosionOfTheirOwn() {
        this.blasts.particle(20, 20, 20, true, WINDOW);
        this.blasts.particle(21.5, 20, 20, true, WINDOW);
        assertEquals(1, this.blasts.count());
        this.blasts.particle(60, 20, 20, false, WINDOW);
        this.blasts.particle(60, 20, 20, false, WINDOW);
        assertEquals(2, this.blasts.count());
    }

    @Test
    void aClusterIsOneAndALaterOneBlowsAnew() {
        this.explosion(20);
        this.explosion(22);
        assertEquals(1, this.blasts.count());
        this.steps(5);
        this.explosion(22);
        this.steps(7);
        assertEquals(1, this.blasts.count(), "the second is still blowing");
        this.steps(4);
        assertEquals(0, this.blasts.count());
    }

    @Test
    void noMoreThanTheShaderHoldsAndNoneOutside() {
        for (int x = 0; x < 96; x += 12) {
            this.explosion(x);
        }
        assertEquals(4, this.blasts.count());
        this.blasts.clear();
        this.explosion(500);
        assertEquals(0, this.blasts.count());
    }
}
