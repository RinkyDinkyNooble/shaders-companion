package com.rinkynooble.shaderscompanion.client.material;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.rinkynooble.shaderscompanion.client.material.MirrorSurfaces.Pixels;
import com.rinkynooble.shaderscompanion.client.material.MirrorSurfaces.Surface;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/** Which part of a block's model is a mirror, and which rays meet it. */
class MirrorSurfacesTest {
    private static final int[] MIRROR = {250, 237, 0, 255};
    private static final int[] FRAME = {150, 255, 0, 255};
    private static final int[] WOOD = {70, 9, 16, 255};
    private static final int[] NOTHING = {0, 0, 0, 0};

    /** A map of this size: mirror from pixel (x0, y0) to before (x1, y1), something else around it. */
    private static Pixels map(int width, int height, int x0, int y0, int x1, int y1, int[] mirror, int[] around) {
        byte[] rgba = new byte[width * height * 4];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int[] value = x >= x0 && x < x1 && y >= y0 && y < y1 ? mirror : around;
                for (int c = 0; c < 4; c++) {
                    rgba[(y * width + x) * 4 + c] = (byte) value[c];
                }
            }
        }
        return new Pixels(width, height, rgba);
    }

    /** The north face of a box in sixteenths, its corners in the game's order, turned round the block's middle by quarters. */
    private static float[] north(double x0, double y0, double z, double x1, double y1, int quarters) {
        double[][] corners = {{x1, y1, z}, {x1, y0, z}, {x0, y0, z}, {x0, y1, z}};
        float[] out = new float[12];
        for (int v = 0; v < 4; v++) {
            double x = corners[v][0] / 16 - 0.5;
            double at = corners[v][2] / 16 - 0.5;
            for (int q = 0; q < quarters; q++) {
                double turned = -at;
                at = x;
                x = turned;
            }
            out[v * 3] = (float) (x + 0.5);
            out[v * 3 + 1] = (float) (corners[v][1] / 16);
            out[v * 3 + 2] = (float) (at + 0.5);
        }
        return out;
    }

    /** Texture coordinates of a face in sixteenths of the texture, in the game's order. */
    private static float[] uvs(double u0, double v0, double u1, double v1) {
        return new float[]{(float) u0 / 16, (float) v0 / 16, (float) u0 / 16, (float) v1 / 16, (float) u1 / 16, (float) v1 / 16, (float) u1 / 16, (float) v0 / 16};
    }

    private static void assertSurface(Direction face, double at, double minA, double minB, double maxA, double maxB, Surface found) {
        assertNotNull(found);
        assertEquals(face, found.face());
        double[] wanted = {at, minA, minB, maxA, maxB};
        double[] is = {found.at(), found.minA(), found.minB(), found.maxA(), found.maxB()};
        for (int i = 0; i < 5; i++) {
            assertEquals(wanted[i] / 16, is[i], 1.0E-5, "value " + i);
        }
    }

    /** A thin pane with a frame of one pixel down each side, the mirror on the same face, turned to every side. */
    @Test
    void theFrameIsLeftOut() {
        Pixels map = map(64, 64, 1, 1, 15, 47, MIRROR, FRAME);
        float[] uvs = uvs(0, 4, 4, 8);
        assertSurface(Direction.NORTH, 15, 1, 0, 15, 16, MirrorSurfaces.surface(north(0, 0, 15, 16, 16, 0), uvs, map, 1, true));
        assertSurface(Direction.EAST, 1, 0, 1, 16, 15, MirrorSurfaces.surface(north(0, 0, 15, 16, 16, 1), uvs, map, 1, true));
        assertSurface(Direction.SOUTH, 1, 1, 0, 15, 16, MirrorSurfaces.surface(north(0, 0, 15, 16, 16, 2), uvs, map, 1, true));
        assertSurface(Direction.WEST, 15, 0, 1, 16, 15, MirrorSurfaces.surface(north(0, 0, 15, 16, 16, 3), uvs, map, 1, true));
        // The frame's top edge counts from where the mirror ends
        assertSurface(Direction.NORTH, 15, 1, 0, 15, 15, MirrorSurfaces.surface(north(0, 0, 15, 16, 16, 0), uvs(0, 0, 4, 4), map, 1, true));
    }

    @Test
    void whatIsNoMirrorHasNone() {
        Pixels map = map(32, 32, 1, 1, 9, 10, MIRROR, FRAME);
        // The back, with the frame's pixels alone
        assertNull(MirrorSurfaces.surface(north(3, 4, 15.75, 13, 15, 2), uvs(5, 0, 10, 5.5), map, 1, false));
        // A shelf's front edge and a lamp's bar, mirror all over
        Pixels all = map(16, 16, 0, 0, 16, 16, MIRROR, MIRROR);
        assertNull(MirrorSurfaces.surface(north(3, 4, 13, 13, 4.25, 0), uvs(0, 0, 10, 0.25), all, 1, false));
        assertNull(MirrorSurfaces.surface(north(1, 1, 14, 15, 3, 0), uvs(0, 0, 14, 2), all, 1, false));
        // A face that leans
        float[] leaning = north(0, 0, 8, 16, 16, 0);
        leaning[2] += 0.1F;
        leaning[11] += 0.1F;
        assertNull(MirrorSurfaces.surface(leaning, uvs(0, 0, 16, 16), all, 1, false));
        assertNull(MirrorSurfaces.surface(north(0, 0, 0, 16, 16, 0), uvs(0, 0, 16, 16), map(16, 16, 0, 0, 0, 0, MIRROR, WOOD), 1, false));
    }

    @Test
    void withoutAMapAllOfItIsMirrorButNotMarked() {
        float[] corners = north(0, 0, 15, 16, 16, 0);
        float[] uvs = uvs(0, 0, 16, 16);
        assertSurface(Direction.NORTH, 15, 0, 0, 16, 16, MirrorSurfaces.surface(corners, uvs, null, 1, false));
        assertNull(MirrorSurfaces.surface(corners, uvs, null, 1, true));
        // Pixels a map leaves empty count as without one
        Pixels half = map(16, 16, 0, 0, 16, 8, NOTHING, WOOD);
        assertSurface(Direction.NORTH, 15, 0, 8, 16, 16, MirrorSurfaces.surface(corners, uvs, half, 1, false));
        assertNull(MirrorSurfaces.surface(corners, uvs, half, 1, true));
    }

    /** A map may be smaller than its texture, turned on the face, and hold frames one under the other. */
    @Test
    void mapsOfOtherShapes() {
        float[] corners = north(0, 0, 15, 16, 16, 0);
        assertSurface(Direction.NORTH, 15, 0, 0, 16, 16, MirrorSurfaces.surface(corners, uvs(3, 3, 9, 9), map(1, 1, 0, 0, 1, 1, MIRROR, MIRROR), 1, true));
        // North shows the texture's left on the block's east; turned by a quarter its left is up
        float[] turned = {0, 1, 1, 1, 1, 0, 0, 0};
        Pixels left = map(16, 16, 0, 0, 4, 16, MIRROR, FRAME);
        assertSurface(Direction.NORTH, 15, 12, 0, 16, 16, MirrorSurfaces.surface(corners, uvs(0, 0, 16, 16), left, 1, true));
        Surface up = MirrorSurfaces.surface(corners, turned, left, 1, true);
        assertNotNull(up);
        assertEquals(4.0 / 16, up.maxB() - up.minB(), 1.0E-5);
        assertEquals(1, up.maxA() - up.minA(), 1.0E-5);
        // The second frame is no part of the first
        assertNull(MirrorSurfaces.surface(corners, uvs(0, 0, 16, 16), map(16, 32, 0, 16, 16, 32, MIRROR, FRAME), 1, true));
    }

    @Test
    void onlyRaysFromTheFrontMeetIt() {
        // Glass half a pixel behind the front of its hitbox, on the wall at the block's south
        Surface glass = new Surface(Direction.NORTH, 15.5 / 16, 4 / 16.0, 5 / 16.0, 12 / 16.0, 14 / 16.0);
        assertTrue(glass.meets(0.5, 0.6, -3, 0, 0, 1));
        assertTrue(glass.meets(-1.4, 0.6, -1, 0.7, 0, 0.7));
        assertFalse(glass.meets(0.5, 0.6, 3, 0, 0, -1), "from behind");
        assertFalse(glass.meets(0.5, 0.6, -3, 0, 0, -1), "away from it");
        assertFalse(glass.meets(0.5, 0.95, -3, 0, 0, 1), "over it");
        assertFalse(glass.meets(0.1, 0.6, -3, 0, 0, 1), "beside it");
        assertFalse(glass.meets(0.5, 0.6, -3, 1, 0, 0), "along it");
        Surface table = new Surface(Direction.UP, 0.5, 0, 0, 1, 1);
        assertTrue(table.meets(0.5, 2, 0.5, 0.1, -1, 0.1));
        assertFalse(table.meets(0.5, 0.2, 0.5, 0, 1, 0));
    }
}
