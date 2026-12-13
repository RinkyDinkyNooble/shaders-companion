package com.rinkynooble.shaderscompanion.mixin;

import net.minecraft.client.renderer.RenderType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The render state of a render type that is made of shards, as every one a mob or block entity draws with is. */
@Mixin(targets = "net.minecraft.client.renderer.RenderType$CompositeRenderType")
public interface CompositeTypeAccessor {
    @Accessor("state")
    RenderType.CompositeState shaderscompanion$state();
}
