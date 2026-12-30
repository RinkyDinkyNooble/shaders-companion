package com.rinkynooble.shaderscompanion.client.view;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;

/** The six faces of a lamp that shines all round, as API.md tells packs to read them. */
class LampViewTest {
    private static final float TANGENT = 1.0F / (1.0F - 6.0F / 341.0F);

    @Test
    void everyPointIsWhereThePackLooks() {
        Random random = new Random(1);
        for (int i = 0; i < 1000; i++) {
            float[] p = {random.nextFloat() * 20.0F - 10.0F, random.nextFloat() * 20.0F - 10.0F, random.nextFloat() * 20.0F - 10.0F};
            int axis = Math.abs(p[0]) >= Math.abs(p[1]) && Math.abs(p[0]) >= Math.abs(p[2]) ? 0 : Math.abs(p[1]) >= Math.abs(p[2]) ? 1 : 2;
            float along = Math.abs(p[axis]);
            int face = axis * 2 + (p[axis] < 0.0F ? 1 : 0);
            Matrix4f matrix = LampView.face(face, 32.0F);
            Vector4f clip = matrix.transform(new Vector4f(p[0], p[1], p[2], 1.0F));
            assertEquals(along, clip.w, 1.0e-4F);
            assertEquals(p[axis == 0 ? 2 : 0] / along / TANGENT, clip.x / clip.w, 1.0e-4F);
            assertEquals(p[axis == 1 ? 2 : 1] / along / TANGENT, clip.y / clip.w, 1.0e-4F);
            assertTrue(Math.abs(clip.x / clip.w) < 1.0F && Math.abs(clip.y / clip.w) < 1.0F);
        }
    }
}
