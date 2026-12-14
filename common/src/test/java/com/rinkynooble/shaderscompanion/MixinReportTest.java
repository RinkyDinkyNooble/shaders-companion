package com.rinkynooble.shaderscompanion;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class MixinReportTest {
    @Test
    void aTargetIsTheSameWithSlashesAndWithDots() {
        String expected = MixinReport.key("com.example.mixin.SomeAccessor", "net/minecraft/client/renderer/RenderType$CompositeRenderType");
        String applied = MixinReport.key("com.example.mixin.SomeAccessor", "net.minecraft.client.renderer.RenderType$CompositeRenderType");
        assertEquals("SomeAccessor into RenderType$CompositeRenderType", expected);
        assertEquals(expected, applied);
    }
}
