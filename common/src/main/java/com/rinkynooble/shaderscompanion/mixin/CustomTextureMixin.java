package com.rinkynooble.shaderscompanion.mixin;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.client.PackTextures;
import com.rinkynooble.shaderscompanion.client.pack.IrisTexture;
import java.util.function.IntSupplier;
import net.irisshaders.iris.gl.texture.TextureAccess;
import net.irisshaders.iris.gl.texture.TextureType;
import net.irisshaders.iris.pipeline.CustomTextureManager;
import net.irisshaders.iris.shaderpack.texture.CustomTextureData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Iris makes a shader pack's custom textures once per pipeline. One named in the mod's namespace
 * ({@code shaderscompanion:cube_albedo}) is handed over here as the mod's own texture, whose GL name Iris then asks for on
 * every bind (which counts the pack's demand for it). Iris itself would look it up among Minecraft's textures, where the
 * newer versions have no place for one, and bind it as a 2D texture, where some of the mod's are 3D. A name the mod
 * doesn't have goes on to Iris, which binds Minecraft's missing texture.
 */
@Mixin(value = CustomTextureManager.class, remap = false)
public abstract class CustomTextureMixin {
    @Inject(method = "createCustomTexture", at = @At("HEAD"), cancellable = true)
    private void shaderscompanion$ownTexture(CustomTextureData data, CallbackInfoReturnable<TextureAccess> cir) {
        if (data instanceof CustomTextureData.ResourceData resource && ShadersCompanion.MOD_ID.equals(resource.getNamespace())) {
            IntSupplier volume = PackTextures.volume(resource.getLocation());
            IntSupplier flat = volume != null ? null : PackTextures.flat(resource.getLocation());
            if (volume != null || flat != null) {
                cir.setReturnValue(volume != null ? new IrisTexture(TextureType.TEXTURE_3D, volume) : new IrisTexture(TextureType.TEXTURE_2D, flat));
            }
        }
    }
}
