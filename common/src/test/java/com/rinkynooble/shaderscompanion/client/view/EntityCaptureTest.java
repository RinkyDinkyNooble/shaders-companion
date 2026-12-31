package com.rinkynooble.shaderscompanion.client.view;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class EntityCaptureTest {
    @Test
    void whatTheViewsLeaveOut() {
        assertTrue(EntityCapture.leftOut("entity_shadow"));
        assertTrue(EntityCapture.leftOut("outline"));
        assertTrue(EntityCapture.leftOut("crumbling"));
        assertFalse(EntityCapture.leftOut("entity_cutout_no_cull"));
        // The colour and the patterns of banners and shields
        assertFalse(EntityCapture.leftOut("entity_no_outline"));
        assertFalse(EntityCapture.leftOut("translucent_no_crumbling"));
    }

    /** The game draws an enchanted item into two layers at once, and throws when they are one; here both are left out. */
    @Test
    void noTwoRenderTypesShareASink() {
        EntityCapture capture = new EntityCapture();
        Object item = new Object();
        Object glint = new Object();
        assertNotSame(capture.sink(glint), capture.sink(item));
        assertSame(capture.sink(item), capture.sink(item));
        assertEquals(0, capture.sinkCount());
    }

    /** The nearest, and what is in a beam (the even ones here) up to the same number. */
    @Test
    void whatIsInABeamIsntLeftOut() {
        List<Integer> few = new ArrayList<>(List.of(1, 2, 3));
        EntityCapture.cut(few, 3, i -> true);
        assertEquals(List.of(1, 2, 3), few);
        List<Integer> many = new ArrayList<>(List.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12));
        EntityCapture.cut(many, 3, i -> i % 2 == 0);
        assertEquals(List.of(1, 2, 3, 4, 6), many);
        EntityCapture.cut(many, 2, i -> false);
        assertEquals(List.of(1, 2), many);
    }

    /** Which ones in a beam (the even ones) are left doesn't change with how many others the views' faces show this frame. */
    @Test
    void theSameOnesInABeamAreLeftWhateverElseIsSeen() {
        for (int others = 0; others < 12; others++) {
            List<Integer> seen = new ArrayList<>();
            for (int i = 0; i < 12; i++) {
                if (i < others) {
                    seen.add(2 * i + 1);
                }
                seen.add(2 * i + 2);
            }
            EntityCapture.cut(seen, 5, i -> i % 2 == 0);
            assertEquals(List.of(2, 4, 6, 8, 10), seen.stream().filter(i -> i % 2 == 0).toList(), others + " others");
        }
    }

    /** Two settings, either of which may be the larger: how far the views show block entities, how far their shadows reach. */
    @Test
    void aBlockEntityFarAwayIsDrawnForItsShadowAlone() {
        assertEquals(EntityVertices.ALL, EntityCapture.blockEntityUse(24 * 24, 24, 64));
        assertEquals(EntityVertices.SHADOWS, EntityCapture.blockEntityUse(24.1 * 24.1, 24, 64));
        assertEquals(EntityVertices.VIEWS, EntityCapture.blockEntityUse(20 * 20, 24, 16));
        assertEquals(EntityVertices.VIEWS, EntityCapture.blockEntityUse(4, 24, 0));
    }

    @Test
    void whatGlowsAndWhatShowsWhatIsBehindIt() {
        assertEquals(EntityCapture.KIND_EMISSIVE, EntityCapture.kind("eyes"));
        assertEquals(EntityCapture.KIND_EMISSIVE, EntityCapture.kind("entity_translucent_emissive"));
        assertEquals(EntityCapture.KIND_EMISSIVE, EntityCapture.kind(DrawnType.BEAM));
        assertEquals(EntityCapture.KIND_TRANSLUCENT, EntityCapture.kind("entity_translucent_cull"));
        assertEquals(EntityCapture.KIND_OPAQUE, EntityCapture.kind("entity_cutout_no_cull"));
    }
}
