package com.rinkynooble.shaderscompanion.mixin;

import com.rinkynooble.shaderscompanion.client.EntityMaterials;
import com.rinkynooble.shaderscompanion.client.ItemMaterials;
import it.unimi.dsi.fastutil.objects.Object2IntFunction;
import net.irisshaders.iris.shaderpack.materialmap.NamespacedId;
import net.irisshaders.iris.shaderpack.materialmap.WorldRenderingSettings;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Iris hands each new pipeline's entity and item id maps (the shader pack's entity.properties and item.properties) to
 * the renderers through WorldRenderingSettings as it builds the pipeline, before the block state to id map (which it
 * builds as the pipeline first draws the world). The maps are wrapped here so that, once that pack's block merge has
 * worked them out (when the pack reads the material table), the entities' and items' material classes are in them.
 */
@Mixin(value = WorldRenderingSettings.class, remap = false)
public abstract class MaterialIdsMixin {
    @ModifyVariable(method = "setItemIds", at = @At("HEAD"), argsOnly = true)
    private Object2IntFunction<NamespacedId> shaderscompanion$itemClasses(Object2IntFunction<NamespacedId> itemIds) {
        return ItemMaterials.wrap(itemIds);
    }

    @ModifyVariable(method = "setEntityIds", at = @At("HEAD"), argsOnly = true)
    private Object2IntFunction<NamespacedId> shaderscompanion$entityClasses(Object2IntFunction<NamespacedId> entityIds) {
        return EntityMaterials.wrap(entityIds);
    }
}
