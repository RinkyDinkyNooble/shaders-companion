package com.rinkynooble.shaderscompanion.client.view;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

class RenderTypeTexturesTest {
    /** Without its patches into Minecraft's render types (tests run without mixins) the mod says which one is missing, and draws no entity. */
    @Test
    void aMissingPatchIsNamed() {
        assertNull(RenderTypeTextures.describe(RenderType.entityCutoutNoCull(new ResourceLocation("textures/entity/creeper/creeper.png"))));
        assertTrue(RenderTypeTextures.problem().contains("CompositeTypeAccessor"), RenderTypeTextures.problem());
    }

    @Test
    void aBeamIsKeptAndItsShellIsNot() {
        ResourceLocation texture = new ResourceLocation("textures/entity/beacon_beam.png");
        assertTrue(RenderTypeTextures.isBeamShell(DrawnType.BEAM, RenderType.beaconBeam(texture, true), texture));
        assertFalse(RenderTypeTextures.isBeamShell(DrawnType.BEAM, RenderType.beaconBeam(texture, false), texture));
        // Both have the name the mod looks for
        assertTrue(RenderType.beaconBeam(texture, true).toString().contains(DrawnType.BEAM));
    }
}
