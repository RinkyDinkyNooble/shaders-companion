package com.rinkynooble.shaderscompanion.client.material;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.rinkynooble.shaderscompanion.client.material.PipelineIds.Made;
import org.junit.jupiter.api.Test;

/** When a pipeline's block ids are made, and made again. */
class PipelineIdsTest {
    private static final Made MADE = new Made(true, 3, 0);

    @Test
    void theFirstTimeWaitsForTags() {
        assertTrue(PipelineIds.due(null, true, 0, 0, true, 0, false));
        assertFalse(PipelineIds.due(null, true, 0, 0, false, 1, false));
        assertFalse(PipelineIds.due(null, true, 0, 0, false, PipelineIds.TAGS_WAIT - 1, false));
        // A server that never sends any
        assertTrue(PipelineIds.due(null, true, 0, 0, false, PipelineIds.TAGS_WAIT, false));
    }

    @Test
    void madeOnceTheyStay() {
        assertFalse(PipelineIds.due(MADE, true, 3, 0, true, 0, false));
        assertFalse(PipelineIds.due(MADE, true, 3, 0, false, 10 * PipelineIds.TAGS_WAIT, false));
    }

    @Test
    void otherTagsMakeThemAgain() {
        assertTrue(PipelineIds.due(MADE, true, 4, 0, true, 0, false));
        assertTrue(PipelineIds.due(MADE, false, 4, 0, true, 0, false));
    }

    @Test
    void turningTheModOffLeavesThemAndOnMakesThemAgain() {
        assertFalse(PipelineIds.due(MADE, false, 3, 0, true, 0, false));
        // Made while it was off
        assertFalse(PipelineIds.due(new Made(false, 3, 0), false, 3, 0, true, 0, false));
        assertTrue(PipelineIds.due(new Made(false, 3, 0), true, 3, 0, true, 0, false));
    }

    @Test
    void aFailedFluidTableIsTriedAgain() {
        assertTrue(PipelineIds.due(MADE, true, 3, 0, true, 0, true));
    }

    @Test
    void otherModelsMakeThemAgainWhereTheyMatter() {
        Made withMirrors = new Made(true, 3, 1);
        assertFalse(PipelineIds.due(withMirrors, true, 3, 1, true, 0, false));
        assertTrue(PipelineIds.due(withMirrors, true, 3, 2, true, 0, false));
    }
}
