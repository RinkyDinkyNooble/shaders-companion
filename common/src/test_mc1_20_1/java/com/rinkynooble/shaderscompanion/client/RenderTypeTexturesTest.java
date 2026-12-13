package com.rinkynooble.shaderscompanion.client;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

/** Without its patches into Minecraft's render types (tests run without mixins) the mod says which one is missing, and draws no entity. */
class RenderTypeTexturesTest {
    @Test
    void aMissingPatchIsNamed() {
        assertNull(RenderTypeTextures.describe(RenderType.entityCutoutNoCull(new ResourceLocation("textures/entity/creeper/creeper.png"))));
        assertTrue(RenderTypeTextures.problem().contains("CompositeTypeAccessor"), RenderTypeTextures.problem());
    }
}
