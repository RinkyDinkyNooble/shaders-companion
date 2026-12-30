package com.rinkynooble.shaderscompanion.client.lamps;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;

/** The gun is drawn with the hand's field of view: its lens has to be where it is seen in the world's. */
class LensesTest {
    private static Matrix4f projection(double degrees) {
        return new Matrix4f().setPerspective((float) Math.toRadians(degrees), 16.0F / 9.0F, 0.05F, 512.0F);
    }

    private static Vector3f onScreen(Matrix4f projection, Vector3f place) {
        Vector4f clip = projection.transform(new Vector4f(place, 1.0F));
        return new Vector3f(clip.x / clip.w, clip.y / clip.w, clip.w);
    }

    private static void same(Vector3f expected, Vector3f is) {
        assertEquals(0.0F, expected.distance(is), 1.0e-4F, () -> expected + " and " + is);
    }

    @Test
    void theLensStaysWhereItIsSeen() {
        // As Oculus squeezes the hand's depth
        Matrix4f hand = new Matrix4f().scaling(1.0F, 1.0F, 0.125F).mul(projection(70.0));
        Matrix4f world = projection(100.0);
        Vector3f lens = new Vector3f(0.2F, -0.15F, -0.9F);
        Vector3f way = new Vector3f(-0.1F, 0.05F, -1.0F).normalize();
        Vector3f ahead = new Vector3f(way).mul(0.5F).add(lens);
        Vector3f seenLens = onScreen(hand, lens);
        Vector3f seenAhead = onScreen(hand, ahead);

        Lenses.seenAs(lens, way, hand, world);
        assertEquals(1.0F, way.length(), 1.0e-5F);
        same(seenLens, onScreen(world, lens));
        // The point ahead, as far before the eye as it was
        Vector3f moved = new Vector3f(way).mul((ahead.z - lens.z) / way.z).add(lens);
        same(seenAhead, onScreen(world, moved));
    }

    /** Somebody out of sight turns from south to west: the gun on their right goes from the west to the north of them. */
    @Test
    void whoIsOutOfSightTurnsWithTheirGun() {
        Lenses.Lens lens = new Lenses.Lens(new Vector3f(-0.3F, 1.2F, 0.6F), new Vector3f(0.0F, 0.0F, 1.0F), 5L, 0.0F);
        Lenses.Lens turned = lens.turnedTo(90.0F);
        same(new Vector3f(-0.6F, 1.2F, -0.3F), turned.place());
        same(new Vector3f(-1.0F, 0.0F, 0.0F), turned.way());
        same(lens.place(), lens.turnedTo(360.0F).place());
    }

    @Test
    void theLensOfTheGunBeforeIsntThisOnes() {
        Lenses.Lens lens = new Lenses.Lens(new Vector3f(), new Vector3f(), 5L, 0.0F);
        Lenses.Lens same = new Lenses.Lens(new Vector3f(), new Vector3f(), 5L, 0.0F);
        Lenses.Lens later = new Lenses.Lens(new Vector3f(), new Vector3f(), 60L, 0.0F);
        assertSame(lens, Lenses.ofGun(lens, same));
        assertSame(lens, Lenses.ofGun(lens, null));
        assertSame(later, Lenses.ofGun(lens, later));
        assertSame(later, Lenses.ofGun(null, later));
        assertNull(Lenses.ofGun(null, null));
    }

    @Test
    void aBeamAlongTheSightStaysSo() {
        Vector3f way = new Vector3f(0.0F, 0.0F, -1.0F);
        Lenses.seenAs(new Vector3f(0.3F, -0.2F, -1.0F), way, projection(70.0), projection(110.0));
        same(new Vector3f(0.0F, 0.0F, -1.0F), way);
    }
}
