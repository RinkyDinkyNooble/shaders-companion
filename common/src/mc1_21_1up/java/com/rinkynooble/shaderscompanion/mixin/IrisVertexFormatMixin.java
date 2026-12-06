package com.rinkynooble.shaderscompanion.mixin;

import net.irisshaders.iris.vertices.sodium.terrain.FormatAnalyzer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Iris 1.8 gives Sodium's chunk vertices only the extra attributes the shader pack's own programs use (Oculus 1.8.0 gave
 * them all). The mod's views read the block id, the normal and the block's own light (mid-block) from every vertex for
 * their surface data (API.md), so those three are always in Iris's format while a pack is on: ABZA Shader's programs
 * use no mid-block attribute, and without it the views would lose every block's own light. The pack's programs don't
 * see an attribute they don't declare.
 */
@Mixin(value = FormatAnalyzer.class, remap = false)
public abstract class IrisVertexFormatMixin {
    @ModifyVariable(method = "createFormat", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private static boolean shaderscompanion$blockId(boolean blockId) {
        return true;
    }

    @ModifyVariable(method = "createFormat", at = @At("HEAD"), argsOnly = true, ordinal = 1)
    private static boolean shaderscompanion$normal(boolean normal) {
        return true;
    }

    @ModifyVariable(method = "createFormat", at = @At("HEAD"), argsOnly = true, ordinal = 3)
    private static boolean shaderscompanion$midBlock(boolean midBlock) {
        return true;
    }
}
