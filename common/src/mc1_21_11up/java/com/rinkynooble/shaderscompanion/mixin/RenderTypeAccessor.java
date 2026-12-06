package com.rinkynooble.shaderscompanion.mixin;

import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** A render type's name and setup, for the views' entity capture (RenderTypeTextures). */
@Mixin(RenderType.class)
public interface RenderTypeAccessor {
    @Accessor("name")
    String shaderscompanion$name();

    @Accessor("state")
    RenderSetup shaderscompanion$state();
}
