package com.rinkynooble.shaderscompanion.mixin;

import com.rinkynooble.shaderscompanion.client.pack.IrisTexture;
import java.util.function.Function;
import java.util.function.Supplier;
import net.irisshaders.iris.helpers.OptionalBoolean;
import net.irisshaders.iris.pipeline.CustomTextureManager;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.pipeline.programs.ShaderKey;
import net.irisshaders.iris.shaderpack.properties.PackShadowDirectives;
import net.irisshaders.iris.shadows.ShadowRenderTargets;
import net.minecraft.client.renderer.ShaderInstance;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/**
 * Oculus makes the shadow map late where no pass reads it (ABZA's Nether and End, whose shadow step is there for the beams of
 * flashlights and for the player's own reflection alone): after the programs, of which it then leaves out those for the shadow
 * step. Blocks have theirs from Embeddium, but mobs were drawn by Minecraft's own: into the beams at some other place, where they
 * cast no shadow, and without what the pack's would record. So for a pack that reads any of the mod's textures the map comes first.
 */
@Mixin(value = IrisRenderingPipeline.class, remap = false)
public abstract class PipelineShadowMixin {
    @Shadow
    @Final
    private PackShadowDirectives shadowDirectives;
    @Shadow
    @Final
    private CustomTextureManager customTextureManager;
    @Shadow
    @Final
    private Supplier<ShadowRenderTargets> shadowTargetsSupplier;

    @ModifyArg(method = "<init>", at = @At(value = "INVOKE", target = "Lnet/irisshaders/iris/pipeline/programs/ShaderMap;<init>(Ljava/util/function/Function;)V"))
    private Function<ShaderKey, ShaderInstance> shaderscompanion$shadowMapFirst(Function<ShaderKey, ShaderInstance> programs) {
        if (this.shadowDirectives.isShadowEnabled() == OptionalBoolean.TRUE && this.customTextureManager.getIrisCustomTextures().values().stream().anyMatch(IrisTexture.class::isInstance)) {
            this.shadowTargetsSupplier.get();
        }
        return programs;
    }
}
