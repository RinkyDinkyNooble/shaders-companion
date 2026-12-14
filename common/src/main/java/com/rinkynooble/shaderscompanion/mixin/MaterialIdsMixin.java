package com.rinkynooble.shaderscompanion.mixin;

import com.rinkynooble.shaderscompanion.client.material.EntityMaterials;
import com.rinkynooble.shaderscompanion.client.material.ItemMaterials;
import it.unimi.dsi.fastutil.objects.Object2IntFunction;
import net.irisshaders.iris.shaderpack.materialmap.NamespacedId;
import net.irisshaders.iris.shaderpack.materialmap.WorldRenderingSettings;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Iris hands each new pipeline's entity and item id maps (the shader pack's entity.properties and item.properties) to the
 * renderers through WorldRenderingSettings, Oculus right after it has built the block state to id map, Iris since 1.8 before.
 * The maps are wrapped here, so that once the material classes are worked out ({@link PipelineIds}, when the pack reads the
 * material table) the entities' and items' are in them.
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
