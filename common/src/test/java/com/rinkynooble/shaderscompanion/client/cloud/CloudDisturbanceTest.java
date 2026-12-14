package com.rinkynooble.shaderscompanion.client.cloud;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** What entities carve out of the clouds, and what of it goes to the texture. */
class CloudDisturbanceTest {
    private static final float HEAL = 40.0F;
    private static final int BRICKS = 256;
    /** What the texture holds: only what was handed over for it. */
    private final short[] texture = new short[CloudDisturbance.data.length];

    @BeforeEach
    void start() {
        CloudDisturbance.clear();
        CloudDisturbance.place(0.0, 300.0, 0.0, 200.0F, 520.0F);
    }

    private int upload(int most) {
        return CloudDisturbance.takeChanged(most, box -> {
            for (int z = box[2]; z < box[2] + box[5]; z++) {
                for (int y = box[1]; y < box[1] + box[4]; y++) {
                    int row = ((z * CloudDisturbance.SY + y) * CloudDisturbance.SX + box[0]) * 2;
                    System.arraycopy(CloudDisturbance.data, row, this.texture, row, box[3] * 2);
                }
            }
        });
    }

    private static int carve(double x, double y, double z, float clock) {
        return CloudDisturbance.stamp(x - 3.0, y, z, x, y, z, 3.0, clock, HEAL);
    }

    @Test
    void theTextureGetsAllThatChanged() {
        Random random = new Random(7);
        double x = 0.0;
        double z = 0.0;
        for (int tick = 0; tick < 2000; tick++) {
            x += random.nextDouble() * 12.0 - 4.0;
            z += random.nextDouble() * 12.0 - 6.0;
            double y = 300.0 + 100.0 * Math.sin(tick * 0.01);
            CloudDisturbance.place(x, y, z, 200.0F, 520.0F);
            for (int i = 0; i < 6; i++) {
                carve(x + random.nextInt(200) - 100, y + random.nextInt(80) - 40, z + random.nextInt(200) - 100, tick * 0.05F);
            }
            CloudDisturbance.clearHealed(tick * 0.05F, HEAL);
            this.upload(5);
        }
        while (this.upload(64) > 0) {
            // The rest
        }
        assertArrayEquals(CloudDisturbance.data, this.texture);
        assertFalse(allZero());
    }

    @Test
    void aCrowdNeverWaitsForMoreThanTheWholeTexture() {
        Random random = new Random(3);
        for (int tick = 0; tick < 50; tick++) {
            for (int i = 0; i < 300; i++) {
                carve(random.nextInt(240) - 120, 260 + random.nextInt(80), random.nextInt(240) - 120, tick * 0.05F);
            }
        }
        assertTrue(this.upload(Integer.MAX_VALUE) <= BRICKS);
        assertEquals(0, this.upload(Integer.MAX_VALUE));
        assertArrayEquals(CloudDisturbance.data, this.texture);
    }

    /** The clock starts over after 4096 seconds: what was left in the data would count as new then. */
    @Test
    void whatHasHealedIsGoneAlsoWhileSomethingCarvesBesideIt() {
        assertTrue(carve(0.0, 300.0, 0.0, 100.0F) > 0);
        for (int tick = 0; tick < 2000; tick++) {
            float clock = 100.0F + tick * 0.05F;
            carve(20.0, 300.0, 0.0, clock);
            CloudDisturbance.clearHealed(clock, HEAL);
        }
        assertEquals(0, CloudDisturbance.data[index(-1.0, 300.0, 0.0)]);
        assertTrue(CloudDisturbance.data[index(19.0, 300.0, 0.0)] != 0);
        for (int tick = 0; tick < BRICKS; tick++) {
            CloudDisturbance.clearHealed(250.0F, HEAL);
        }
        assertTrue(allZero());
    }

    @Test
    void whatLeavesTheWindowIsGoneWhenItComesBack() {
        carve(120.0, 300.0, 0.0, 10.0F);
        for (int x = 0; x > -60; x -= 4) {
            CloudDisturbance.place(x, 300.0, 0.0, 200.0F, 520.0F);
        }
        assertTrue(allZero());
    }

    private static int index(double x, double y, double z) {
        int sx = Math.floorMod((int) Math.floor(x / 2.0), CloudDisturbance.SX);
        int sy = Math.floorMod((int) Math.floor(y / 2.0), CloudDisturbance.SY);
        int sz = Math.floorMod((int) Math.floor(z / 2.0), CloudDisturbance.SZ);
        return ((sz * CloudDisturbance.SY + sy) * CloudDisturbance.SX + sx) * 2;
    }

    private static boolean allZero() {
        for (short value : CloudDisturbance.data) {
            if (value != 0) {
                return false;
            }
        }
        return true;
    }
}
