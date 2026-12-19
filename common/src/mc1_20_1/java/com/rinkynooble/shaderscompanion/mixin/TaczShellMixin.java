package com.rinkynooble.shaderscompanion.mixin;

import com.rinkynooble.shaderscompanion.client.view.CaptureBufferSource;
import com.tacz.guns.client.model.functional.ShellRender;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * TaCZ gives each ejected casing the pose of the first draw of the gun after it left the chamber, and flies it from there.
 * A view drawn before the game's own draw of the gun took that place ({@link TaczMuzzleFlashMixin} tells how), and the
 * casings flew from beside the gun. The mod's views leave casings out, as TaCZ itself leaves them out of the shadow map.
 */
@Mixin(value = ShellRender.class, remap = false)
public abstract class TaczShellMixin {
    @Inject(method = "renderShell", at = @At("HEAD"), cancellable = true)
    private void shaderscompanion$noShellsInViews(CallbackInfo ci) {
        if (CaptureBufferSource.current() != null) {
            ci.cancel();
        }
    }
}
