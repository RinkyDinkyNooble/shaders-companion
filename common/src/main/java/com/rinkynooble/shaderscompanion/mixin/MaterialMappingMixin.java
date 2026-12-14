package com.rinkynooble.shaderscompanion.mixin;

import com.rinkynooble.shaderscompanion.client.material.PipelineIds;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import net.irisshaders.iris.shaderpack.materialmap.BlockMaterialMapping;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Iris turns a shader pack's block.properties into a block state to id map once per pipeline: Oculus as it builds the
 * pipeline, Iris since 1.8 as the pipeline first draws the world. When that pack reads the material table, the material classes
 * go into the map, and when it reads the fluid table, the modded liquids' ids ({@link PipelineIds}).
 */
@Mixin(value = BlockMaterialMapping.class, remap = false)
public abstract class MaterialMappingMixin {
    @Inject(method = "createBlockStateIdMap", at = @At("RETURN"))
    private static void shaderscompanion$materialClasses(CallbackInfoReturnable<Object2IntMap<BlockState>> cir) {
        PipelineIds.built(cir.getReturnValue());
    }
}
