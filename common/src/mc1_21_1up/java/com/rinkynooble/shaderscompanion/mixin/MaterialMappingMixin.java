package com.rinkynooble.shaderscompanion.mixin;

import com.rinkynooble.shaderscompanion.client.Materials;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import net.irisshaders.iris.shaderpack.materialmap.BlockMaterialMapping;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Iris turns a shader pack's block.properties (block ids and, since Iris 1.8, tags) into a block state to id map once per
 * pipeline, as the pipeline first draws the world, after it has created the pack's custom textures. When that pack reads
 * the material table, the material classes go into the map here.
 */
@Mixin(value = BlockMaterialMapping.class, remap = false)
public abstract class MaterialMappingMixin {
    @Inject(method = "createBlockStateIdMap", at = @At("RETURN"))
    private static void shaderscompanion$materialClasses(CallbackInfoReturnable<Object2IntMap<BlockState>> cir) {
        Materials.mergeInto(cir.getReturnValue());
    }
}
