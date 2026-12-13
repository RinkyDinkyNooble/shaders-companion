package com.rinkynooble.shaderscompanion.client.far;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

/** Where the far shadow map puts a place, as it is drawn and as a shader pack looks it up later. */
class ShadowCascadeTest {
    private static final int RANGE = 2000;
    private static final int SIZE = 2048;

    /** A light's rows, high enough for its shadows to count. */
    private static double[] light(Random random) {
        Matrix4f m = new Matrix4f().rotateX((float) Math.toRadians(20 + random.nextInt(60))).rotateZ(random.nextFloat() * 0.5f).rotateY(random.nextFloat() * 6);
        return new double[]{m.m00(), m.m10(), m.m20(), m.m01(), m.m11(), m.m21(), m.m02(), m.m12(), m.m22()};
    }

    /** The map's u, v and depth, all 0 to 1, where the draw puts a place relative to the camera it was drawn from. */
    private static double[] drawnAt(ShadowCascade cascade, double x, double y, double z) {
        float[] m = cascade.matrix();
        double[] out = new double[3];
        for (int row = 0; row < 3; row++) {
            out[row] = 0.5 + 0.5 * (m[row] * x + m[4 + row] * y + m[8 + row] * z + m[12 + row]);
        }
        return out;
    }

    @Test
    void aLaterCameraFindsAPlaceWhereItWasDrawn() {
        Random random = new Random(60);
        for (int round = 0; round < 100; round++) {
            ShadowCascade cascade = new ShadowCascade(512, 30);
            double x = random.nextDouble() * 20000 - 10000;
            double y = random.nextDouble() * 200;
            double z = random.nextDouble() * 20000 - 10000;
            cascade.place(light(random), x, y, z, RANGE, SIZE, 1, 1);
            double movedX = random.nextDouble() * 60 - 30;
            double movedY = random.nextDouble() * 60 - 30;
            double movedZ = random.nextDouble() * 60 - 30;
            float[] rows = new float[12];
            cascade.writeRows(rows, 0, x + movedX, y + movedY, z + movedZ);
            for (int i = 0; i < 20; i++) {
                double px = random.nextDouble() * 600 - 300;
                double py = random.nextDouble() * 200 - 100;
                double pz = random.nextDouble() * 600 - 300;
                double[] drawn = drawnAt(cascade, px, py, pz);
                for (int row = 0; row < 3; row++) {
                    double found = rows[row * 4] * (px - movedX) + rows[row * 4 + 1] * (py - movedY) + rows[row * 4 + 2] * (pz - movedZ) + rows[row * 4 + 3];
                    // A tenth of a texel, or the same share of the depth
                    assertEquals(drawn[row], found, 0.1 / SIZE, "row " + row);
                }
            }
        }
    }

    /** Drawn again from elsewhere, a place has the same spot within its texel: shadows don't swim. */
    @Test
    void texelsStayWhereTheyAre() {
        Random random = new Random(61);
        double[] light = light(random);
        double placeX = 12.3;
        double placeY = 71.7;
        double placeZ = -45.1;
        double[] first = null;
        for (int redraw = 0; redraw < 50; redraw++) {
            double x = placeX + random.nextDouble() * 400 - 200;
            double y = placeY + random.nextDouble() * 60 - 30;
            double z = placeZ + random.nextDouble() * 400 - 200;
            ShadowCascade cascade = new ShadowCascade(512, 30);
            cascade.place(light, x, y, z, RANGE, SIZE, redraw, redraw);
            double[] at = drawnAt(cascade, placeX - x, placeY - y, placeZ - z);
            for (int axis = 0; axis < 2; axis++) {
                at[axis] = at[axis] * SIZE % 1.0;
            }
            first = first == null ? at : first;
            for (int axis = 0; axis < 2; axis++) {
                double apart = Math.abs(at[axis] - first[axis]);
                assertTrue(Math.min(apart, 1 - apart) < 0.01, "moved within its texel by " + apart);
            }
        }
    }

    @Test
    void itIsRedrawnWhenItMust() {
        double[] light = light(new Random(62));
        ShadowCascade cascade = new ShadowCascade(512, 30);
        assertEquals("new", cascade.due(light, 0, 80, 0, RANGE, SIZE, 1, 1));
        cascade.place(light, 0, 80, 0, RANGE, SIZE, 1, 1);
        assertNull(cascade.due(light, 60, 80, 0, RANGE, SIZE, 2, 1));
        assertEquals("moved", cascade.due(light, 65, 80, 0, RANGE, SIZE, 2, 1));
        assertNull(cascade.due(light, 0, 80, 0, RANGE, SIZE, 30, 2));
        assertEquals("meshes", cascade.due(light, 0, 80, 0, RANGE, SIZE, 31, 2));
        double[] night = light.clone();
        for (int i = 6; i < 9; i++) {
            night[i] = -night[i];
        }
        assertTrue(cascade.flipped(night) && !cascade.flipped(light));
        assertNotNull(cascade.due(night, 0, 80, 0, RANGE, SIZE, 2, 1));
        // Faces away from a light above: the undersides always, the tops never
        assertTrue((cascade.backFaces() & 1) != 0 && (cascade.backFaces() & 2) == 0);
        assertEquals(3, Integer.bitCount(cascade.backFaces()));
    }

    /** What didn't get into it the last time gets there the next: nothing else may ever make it due again. */
    @Test
    void anIncompleteOneIsDrawnAgain() {
        double[] light = light(new Random(61));
        ShadowCascade cascade = new ShadowCascade(512, 30);
        cascade.place(light, 0, 80, 0, RANGE, SIZE, 1, 1);
        assertNull(cascade.due(light, 0, 80, 0, RANGE, SIZE, 1000, 1));
        cascade.incomplete();
        assertTrue(cascade.valid(), "still read meanwhile");
        assertNotNull(cascade.due(light, 0, 80, 0, RANGE, SIZE, 2, 1));
        cascade.place(light, 0, 80, 0, RANGE, SIZE, 2, 1);
        assertNull(cascade.due(light, 0, 80, 0, RANGE, SIZE, 1000, 1));
    }
}
