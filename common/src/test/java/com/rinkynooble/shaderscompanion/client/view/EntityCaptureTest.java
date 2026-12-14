package com.rinkynooble.shaderscompanion.client.view;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.blaze3d.vertex.VertexMultiConsumer;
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

    /** As the game draws an enchanted item: into two layers at once, here both left out. */
    @Test
    void noTwoRenderTypesShareASink() {
        EntityCapture capture = new EntityCapture();
        Object item = new Object();
        Object glint = new Object();
        assertDoesNotThrow(() -> VertexMultiConsumer.create(capture.sink(glint), capture.sink(item)));
        assertSame(capture.sink(item), capture.sink(item));
        assertEquals(0, capture.sinkCount());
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
