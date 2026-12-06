package com.rinkynooble.shaderscompanion.mixin;

import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/**
 * The box an entity's renderer culls it by (protected; the views cull entities the same way). Since 26.3 the renderer
 * takes the frame's partial tick for it.
 */
@Mixin(EntityRenderer.class)
public interface EntityRendererInvoker {
    @Invoker("getBoundingBoxForCulling")
    AABB shaderscompanion$boundingBoxForCulling(Entity entity, float partialTick);
}
