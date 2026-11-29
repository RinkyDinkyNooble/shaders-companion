package com.rinkynooble.shaderscompanion.mixin;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.renderer.texture.SpriteContents;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * A sprite's image as loaded (all its animation frames; the first at the top left), for the far terrain's colour table
 * (StateColors). Forge's 1.20.1 build read it through Forge's own sprite pixel method.
 */
@Mixin(SpriteContents.class)
public interface SpriteContentsAccessor {
    @Accessor("originalImage")
    NativeImage shaderscompanion$originalImage();
}
