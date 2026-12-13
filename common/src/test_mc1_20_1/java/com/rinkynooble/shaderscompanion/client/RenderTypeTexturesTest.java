package com.rinkynooble.shaderscompanion.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

/** Render types are read by the shape of Minecraft's private classes: this version's have that shape. */
class RenderTypeTexturesTest {
    private static final ResourceLocation CREEPER = new ResourceLocation("textures/entity/creeper/creeper.png");

    @Test
    void anEntityTypesNameAndTextureAreFound() {
        DrawnType type = RenderTypeTextures.describe(RenderType.entityCutoutNoCull(CREEPER));
        assertEquals("entity_cutout_no_cull", type.name());
        assertEquals(new GameTexture(CREEPER), type.texture());
        assertFalse(type.triangles());
        assertEquals("entity_translucent", RenderTypeTextures.describe(RenderType.entityTranslucent(CREEPER)).name());
    }

    @Test
    void typesTheViewsCantUseAreLeftOut() {
        assertNull(RenderTypeTextures.describe(RenderType.lines()));
        assertNull(RenderTypeTextures.describe(RenderType.entityGlint()));
        assertNull(RenderTypeTextures.describe("not a render type"));
    }
}
