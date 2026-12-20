package com.rinkynooble.shaderscompanion.neoforge.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.rinkynooble.shaderscompanion.client.view.CaptureBufferSource;
import java.util.List;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.BlockModelPart;
import net.minecraft.client.renderer.block.model.BlockStateModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.RenderTypeHelper;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Blocks that entities draw (primed TNT, item frames, what an enderman carries) go into the views as Minecraft draws them.
 * Sodium for NeoForge 1.21.11 draws them its own way and throws for a vertex consumer that isn't one of its writers, which
 * the views' aren't; the priority puts this before it.
 */
@Mixin(value = ModelBlockRenderer.class, priority = 500)
public abstract class CapturedBlockModelMixin {
    @Shadow
    @Final
    private static Direction[] DIRECTIONS;

    @Shadow
    private static void renderQuadList(PoseStack.Pose pose, VertexConsumer buffer, float red, float green, float blue, List<BakedQuad> quads, int light,
                                       int overlay) {
        throw new AssertionError();
    }

    @Inject(method = "renderModel(Lcom/mojang/blaze3d/vertex/PoseStack$Pose;Lnet/minecraft/client/renderer/MultiBufferSource;"
            + "Lnet/minecraft/client/renderer/block/model/BlockStateModel;FFFIILnet/minecraft/world/level/BlockAndTintGetter;"
            + "Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)V", at = @At("HEAD"), cancellable = true)
    private static void shaderscompanion$intoTheViews(PoseStack.Pose pose, MultiBufferSource buffers, BlockStateModel model, float red, float green, float blue,
                                                      int light, int overlay, BlockAndTintGetter level, BlockPos pos, BlockState state, CallbackInfo ci) {
        if (CaptureBufferSource.current() == null) {
            return;
        }
        ci.cancel();
        for (BlockModelPart part : model.collectParts(level, pos, state, RandomSource.create(42L))) {
            VertexConsumer buffer = buffers.getBuffer(RenderTypeHelper.getEntityRenderType(part.getRenderType(state)));
            for (Direction side : DIRECTIONS) {
                renderQuadList(pose, buffer, red, green, blue, part.getQuads(side), light, overlay);
            }
            renderQuadList(pose, buffer, red, green, blue, part.getQuads(null), light, overlay);
        }
    }
}
