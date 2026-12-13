package com.rinkynooble.shaderscompanion.mixin;

import net.minecraft.client.renderer.RenderStateShard;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** A render type's name ("entity_cutout_no_cull" ...). */
@Mixin(RenderStateShard.class)
public interface RenderStateShardAccessor {
    @Accessor("name")
    String shaderscompanion$name();
}
