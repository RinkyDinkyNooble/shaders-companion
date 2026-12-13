package com.rinkynooble.shaderscompanion.mixin;

import java.util.Optional;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** The texture a texture shard binds; none for the shard without one. */
@Mixin(RenderStateShard.EmptyTextureStateShard.class)
public interface TextureShardInvoker {
    @Invoker("cutoutTexture")
    Optional<ResourceLocation> shaderscompanion$texture();
}
