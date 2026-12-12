package com.rinkynooble.shaderscompanion.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.client.Config;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import me.jellysquid.mods.sodium.client.render.immediate.model.EntityRenderer;
import net.caffeinemc.mods.sodium.api.vertex.buffer.VertexBufferWriter;
import net.minecraft.client.model.geom.ModelPart;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Entity Texture Features (ETF) draws a texture's emissive overlay (a resource pack's {@code _e.png}: glowing eyes)
 * after the model part, from the end of Minecraft's ModelPart.render or of Embeddium's EntityRenderer.render. Flerovium
 * cancels the first at its start and draws the part with its own renderer, so neither end is reached and no overlay is
 * ever drawn. A part whose texture has an emissive overlay is handed to Embeddium's renderer here, which draws the same
 * vertices without Flerovium's back face culling, and ETF adds its overlay there as it does without Flerovium (both
 * through the same code, so their depths match). Every other part stays with Flerovium.
 * <p>
 * The mod's own views don't come through here: their vertex consumers aren't Embeddium buffer writers, which Flerovium
 * leaves to Minecraft's own code. Applied only when both mods are installed and Flerovium has this class
 * ({@code MixinPlugin}; checked against Flerovium 1.2.19 and ETF 7.2.7).
 */
@Pseudo
@Mixin(targets = "com.moepus.flerovium.functions.FastEntityRenderer", remap = false)
public abstract class FleroviumEntityMixin {
    /** ETF's interface on the vertex consumers it knows the texture of; null when ETF isn't as expected (then nothing changes). */
    @Unique
    private static final Class<?> shaderscompanion$etfConsumer = shaderscompanion$find("traben.entity_texture_features.utils.ETFVertexConsumer");
    @Unique
    private static final Class<?> shaderscompanion$etfTexture = shaderscompanion$find("traben.entity_texture_features.features.texture_handlers.ETFTexture");
    /** ETFVertexConsumer.etf$getETFTexture, as (Object) to Object. */
    @Unique
    private static final MethodHandle shaderscompanion$texture = shaderscompanion$handle(shaderscompanion$etfConsumer, "etf$getETFTexture", shaderscompanion$etfTexture, Object.class);
    /** ETFTexture.isEmissive, as (Object) to boolean. */
    @Unique
    private static final MethodHandle shaderscompanion$isEmissive = shaderscompanion$handle(shaderscompanion$etfTexture, "isEmissive", boolean.class, boolean.class);

    @Inject(method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/caffeinemc/mods/sodium/api/vertex/buffer/VertexBufferWriter;Lnet/minecraft/client/model/geom/ModelPart;III)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private static void shaderscompanion$emissiveParts(PoseStack poseStack, VertexBufferWriter writer, ModelPart part, int light, int overlay, int color,
                                                       CallbackInfo ci) {
        if (shaderscompanion$emissive(writer) && Config.EMISSIVE_TEXTURES.get()) {
            ci.cancel();
            EntityRenderer.render(poseStack, writer, part, light, overlay, color);
        }
    }

    /** Whether the texture these vertices are drawn with has an ETF emissive overlay. Runs for every model part Flerovium draws. */
    @Unique
    private static boolean shaderscompanion$emissive(Object writer) {
        if (shaderscompanion$texture == null || shaderscompanion$isEmissive == null || !shaderscompanion$etfConsumer.isInstance(writer)) {
            return false;
        }
        try {
            Object texture = (Object) shaderscompanion$texture.invokeExact(writer);
            return texture != null && (boolean) shaderscompanion$isEmissive.invokeExact(texture);
        } catch (Throwable e) {
            // Plain getters: only an error could come out of them
            throw new IllegalStateException("Shaders Companion: reading ETF's texture failed", e);
        }
    }

    @Unique
    private static Class<?> shaderscompanion$find(String name) {
        try {
            return Class.forName(name);
        } catch (ClassNotFoundException | LinkageError e) {
            ShadersCompanion.LOGGER.warn("Shaders Companion: Entity Texture Features has no {} ({}); its emissive textures stay off with Flerovium",
                    name.substring(name.lastIndexOf('.') + 1), e.toString());
            return null;
        }
    }

    /** A public getter of {@code owner} as a handle from Object to {@code as}; null when it isn't there. */
    @Unique
    private static MethodHandle shaderscompanion$handle(Class<?> owner, String name, Class<?> result, Class<?> as) {
        if (owner == null || result == null) {
            return null;
        }
        try {
            return MethodHandles.publicLookup().findVirtual(owner, name, MethodType.methodType(result)).asType(MethodType.methodType(as, Object.class));
        } catch (ReflectiveOperationException | LinkageError e) {
            ShadersCompanion.LOGGER.warn("Shaders Companion: Entity Texture Features' {} isn't as expected ({}); its emissive textures stay off with Flerovium",
                    owner.getSimpleName(), e.toString());
            return null;
        }
    }
}
