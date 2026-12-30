package com.rinkynooble.shaderscompanion.client.view;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The views' vertices: what they hold, triangles among them, and the ones kept for another frame. */
class EntityVerticesTest {
    private static final int NONE = EntityVertices.overlayCode(0, 10);
    private static final int HURT = EntityVertices.overlayCode(0, 3);

    private final List<EntityVertices> made = new ArrayList<>();

    private EntityVertices vertices(boolean triangles, boolean overlay, boolean glowing) {
        EntityVertices vertices = new EntityVertices(new DrawnType("a type", null, triangles, overlay),
                glowing ? EntityCapture.KIND_EMISSIVE : EntityCapture.KIND_OPAQUE);
        made.add(vertices);
        return vertices;
    }

    private EntityVertices quads() {
        return vertices(false, true, false);
    }

    @AfterEach
    void free() {
        made.forEach(EntityVertices::free);
    }

    /** A vertex that can be told by its x. */
    private static void add(EntityVertices to, float x, int overlay) {
        to.add(x, 20.0F, 30.0F, 0x40302010, 0.25F, 0.75F, overlay, 0x00A00050, 0.0F, -1.0F, 0.5F, 0x8123);
    }

    private static void add(EntityVertices to, float... xs) {
        for (float x : xs) {
            add(to, x, NONE);
        }
    }

    private static List<String> runs(EntityVertices vertices) {
        List<String> runs = new ArrayList<>();
        vertices.eachRun((first, count, use) -> runs.add(first + "+" + count + (use == EntityVertices.ALL ? " all" : use == EntityVertices.VIEWS ? " views" : " shadows")));
        return runs;
    }

    /** What only the views show, or only the lamps' shadows, is told apart: every vertex stays, in the same order. */
    @Test
    void theOnesForOneThingAloneAreRunsOfTheirOwn() {
        EntityVertices vertices = quads();
        assertEquals(List.of(), runs(vertices));
        add(vertices, 0, 1, 2, 3);
        assertEquals(List.of("0+4 all"), runs(vertices));
        vertices.limitFrom(4, EntityVertices.VIEWS);
        assertEquals(List.of("0+4 all"), runs(vertices));
        add(vertices, 4, 5, 6, 7);
        vertices.limitFrom(4, EntityVertices.VIEWS);
        add(vertices, 8, 9, 10, 11);
        vertices.limitFrom(8, EntityVertices.VIEWS);
        assertEquals(List.of("0+4 all", "4+8 views"), runs(vertices));
        add(vertices, 12, 13, 14, 15);
        vertices.limitFrom(12, EntityVertices.SHADOWS);
        assertEquals(List.of("0+4 all", "4+8 views", "12+4 shadows"), runs(vertices));
        add(vertices, 16, 17, 18, 19);
        assertEquals(List.of("0+4 all", "4+8 views", "12+4 shadows", "16+4 all"), runs(vertices));
        vertices.empty();
        add(vertices, 0, 1, 2, 3);
        assertEquals(List.of("0+4 all"), runs(vertices));
    }

    /** Everything a layer holds, as ints. */
    private static int[] all(EntityVertices vertices) {
        int[] out = new int[EntityVertices.ints(vertices.count())];
        vertices.copyFrom(0, out, 0);
        return out;
    }

    /** One of a vertex's three coordinates, for each vertex. */
    private static float[] coordinate(EntityVertices vertices, int axis) {
        int[] all = all(vertices);
        float[] out = new float[vertices.count()];
        for (int i = 0; i < out.length; i++) {
            out[i] = Float.intBitsToFloat(all[EntityVertices.ints(i) + axis]);
        }
        return out;
    }

    /** The last field of a layer's first vertex. */
    private static int meta(EntityVertices vertices) {
        return all(vertices)[8] >>> 16;
    }

    @Test
    void aVertexIsLaidOutAsTheShaderReadsIt() {
        assertEquals(36, EntityVertices.STRIDE);
        EntityVertices quads = quads();
        add(quads, 10.0F, HURT);
        assertArrayEquals(new int[]{Float.floatToIntBits(10.0F), Float.floatToIntBits(20.0F), Float.floatToIntBits(30.0F), 0x40302010,
                Float.floatToIntBits(0.25F), Float.floatToIntBits(0.75F), 0x00A00050, 0x00408100, 0x8123 | HURT << 8 << 16}, all(quads));
    }

    @Test
    void theOverlayIsMinecrafts() {
        assertEquals(0, NONE);
        assertEquals(EntityVertices.RED_OVERLAY, HURT);
        // A hurt creeper about to explode is red all the same
        assertEquals(EntityVertices.RED_OVERLAY, EntityVertices.overlayCode(12, 3));
        assertEquals(12, EntityVertices.overlayCode(12, 10));
        assertEquals(15, EntityVertices.overlayCode(16, 10));
    }

    @Test
    void aLayerWithoutAnOverlayIsNeverTinted() {
        EntityVertices blocks = vertices(false, false, false);
        // A renderer that names no place in the overlay texture says 0, 0: the red's
        add(blocks, 0.0F, EntityVertices.overlayCode(0, 0));
        assertEquals(0, meta(blocks));
        EntityVertices mobs = quads();
        add(mobs, 0.0F, EntityVertices.overlayCode(0, 0));
        assertEquals(EntityVertices.RED_OVERLAY << EntityVertices.OVERLAY_SHIFT, meta(mobs));
    }

    @Test
    void aGlowingLayerIsFullyLit() {
        EntityVertices eyes = vertices(false, true, true);
        add(eyes, 0.0F);
        assertEquals(240 | 240 << 16, all(eyes)[6]);
        assertEquals(EntityVertices.GLOWS, meta(eyes));
    }

    @Test
    void trianglesAreQuadsWithTheLastCornerTwice() {
        EntityVertices triangles = vertices(true, true, false);
        add(triangles, 1, 2, 3, 4, 5, 6);
        assertArrayEquals(new float[]{1, 2, 3, 3, 4, 5, 6, 6}, coordinate(triangles, 0));
        // A triangle that was left unfinished goes
        add(triangles, 7, 8);
        triangles.cutToQuads();
        add(triangles, 9, 10, 11);
        assertArrayEquals(new float[]{1, 2, 3, 3, 4, 5, 6, 6, 9, 10, 11, 11}, coordinate(triangles, 0));
        // The second corner is all the same one
        int[] all = all(triangles);
        assertArrayEquals(Arrays.copyOfRange(all, 18, 27), Arrays.copyOfRange(all, 27, 36));
    }

    @Test
    void trianglesSurviveTheMemoryGrowing() {
        EntityVertices triangles = vertices(true, true, false);
        float[] expected = new float[4 * 2000];
        for (int i = 0; i < 2000; i++) {
            add(triangles, i, i + 0.25F, i + 0.5F);
            expected[i * 4] = i;
            expected[i * 4 + 1] = i + 0.25F;
            expected[i * 4 + 2] = i + 0.5F;
            expected[i * 4 + 3] = i + 0.5F;
        }
        assertArrayEquals(expected, coordinate(triangles, 0));
    }

    @Test
    void nowhereTakesNothing() {
        EntityVertices nowhere = EntityVertices.nowhere();
        add(nowhere, 1, 2, 3);
        assertEquals(0, nowhere.count());
        assertEquals(0L, nowhere.bytes());
    }

    @Test
    void keptVerticesComeBackToTheirLayersMoved() {
        // Two layers have another mob's vertices, the third is this one's first use
        EntitySink body = new EntitySink(quads(), null);
        EntitySink other = new EntitySink(quads(), null);
        EntitySink eyes = new EntitySink(vertices(true, true, true), null);
        add(body.out, 1, 2, 3, 4);
        add(other.out, 5, 6, 7, 8);
        int[] marks = {body.out.count(), other.out.count()};
        add(body.out, 11, 12, 13, 14, 15, 16, 17, 18);
        add(eyes.out, 21, 22, 23);
        KeptVertices kept = new KeptVertices();
        kept.copyFrom(List.of(body, other, eyes), marks);

        // The next frame: other vertices come first
        body.out.cutTo(0);
        other.out.cutTo(0);
        eyes.out.cutTo(0);
        add(body.out, 31, 32, 33, 34);
        kept.copyTo(100.0F, 0.5F, -1.0F);
        assertArrayEquals(new float[]{31, 32, 33, 34, 111, 112, 113, 114, 115, 116, 117, 118}, coordinate(body.out, 0));
        assertEquals(0, other.out.count());
        assertArrayEquals(new float[]{121, 122, 123, 123}, coordinate(eyes.out, 0));
        assertArrayEquals(new float[]{20.5F, 20.5F, 20.5F, 20.5F}, coordinate(eyes.out, 1));
        assertArrayEquals(new float[]{29, 29, 29, 29}, coordinate(eyes.out, 2));
        // All else as it was
        assertEquals(EntityVertices.GLOWS, meta(eyes.out));
        assertArrayEquals(Arrays.copyOfRange(all(body.out), 3, 9), Arrays.copyOfRange(all(body.out), 4 * 9 + 3, 5 * 9));
    }

    @Test
    void whatIsKeptIsTheLastDrawingOnly() {
        EntitySink body = new EntitySink(quads(), null);
        KeptVertices kept = new KeptVertices();
        add(body.out, 1, 2, 3, 4, 5, 6, 7, 8);
        kept.copyFrom(List.of(body), new int[]{0});
        body.out.cutTo(0);
        add(body.out, 9, 10, 11, 12);
        kept.copyFrom(List.of(body), new int[]{0});
        body.out.cutTo(0);
        kept.copyTo(0, 0, 0);
        assertArrayEquals(new float[]{9, 10, 11, 12}, coordinate(body.out, 0));
    }
}
