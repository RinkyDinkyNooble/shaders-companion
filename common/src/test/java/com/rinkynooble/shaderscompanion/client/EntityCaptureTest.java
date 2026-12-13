package com.rinkynooble.shaderscompanion.client;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class EntityCaptureTest {
    @Test
    void whatGlowsAndWhatShowsWhatIsBehindIt() {
        assertEquals(EntityCapture.KIND_EMISSIVE, EntityCapture.kind("eyes"));
        assertEquals(EntityCapture.KIND_EMISSIVE, EntityCapture.kind("entity_translucent_emissive"));
        assertEquals(EntityCapture.KIND_EMISSIVE, EntityCapture.kind(DrawnType.BEAM));
        assertEquals(EntityCapture.KIND_TRANSLUCENT, EntityCapture.kind("entity_translucent_cull"));
        assertEquals(EntityCapture.KIND_OPAQUE, EntityCapture.kind("entity_cutout_no_cull"));
    }
}
