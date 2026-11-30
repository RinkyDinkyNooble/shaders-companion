package com.rinkynooble.shaderscompanion.mixin;

import java.util.Map;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * A render setup's textures by sampler name, each a package-private record of the texture's location and its sampler
 * (RenderTypeTextures reads the location by the record's shape).
 */
@Mixin(RenderSetup.class)
public interface RenderSetupAccessor {
    @Accessor("textures")
    Map<String, ?> shaderscompanion$textures();
}
