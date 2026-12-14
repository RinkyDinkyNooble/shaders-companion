package com.rinkynooble.shaderscompanion.mixin;

import com.rinkynooble.shaderscompanion.client.material.EntityMaterials;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * An entity type's class is inferred from the first entity of it drawn, before Iris looks up its id (since 1.21.2 the
 * game draws an entity from a render state extracted from it first: the class is worked out as it is extracted).
 */
@Mixin(EntityRenderDispatcher.class)
public abstract class EntityRenderDispatcherMixin {
    @Inject(method = "extractEntity", at = @At("HEAD"))
    private <E extends Entity> void shaderscompanion$entityClass(E entity, float partialTick, CallbackInfoReturnable<EntityRenderState> cir) {
        EntityMaterials.drawing(entity);
    }
}
