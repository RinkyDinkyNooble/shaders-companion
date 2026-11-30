package com.rinkynooble.shaderscompanion.mixin;

import java.util.Map;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * The textures the texture manager holds, to bind an entity texture only if it is registered: since 1.21.5 the manager
 * has no lookup that leaves a missing name alone (getTexture loads it as a file, or registers the missing texture).
 */
@Mixin(TextureManager.class)
public interface TextureManagerAccessor {
    @Accessor("byPath")
    Map<Identifier, AbstractTexture> shaderscompanion$byPath();
}
