package com.rinkynooble.shaderscompanion.mixin;

import com.rinkynooble.shaderscompanion.client.view.CaptureBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.eventbus.api.IEventBus;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * No name tags while the mod draws an entity into its views, nor what other mods draw beside them when Forge asks about the
 * tag (Simple Voice Chat's icons). The capture drops text anyway, but a mod may send it elsewhere: Realistic Nametag keeps
 * every tag in a buffer of its own until the world is drawn, where one placed for a view stands in the wrong spot.
 */
@Mixin(EntityRenderer.class)
public abstract class EntityRendererMixin {
    @Redirect(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraftforge/eventbus/api/IEventBus;post(Lnet/minecraftforge/eventbus/api/Event;)Z", remap = false))
    private boolean shaderscompanion$askAboutTag(IEventBus bus, Event event) {
        return CaptureBufferSource.current() == null && bus.post(event);
    }

    @Inject(method = "renderNameTag", at = @At("HEAD"), cancellable = true)
    private void shaderscompanion$noTagInViews(CallbackInfo ci) {
        if (CaptureBufferSource.current() != null) {
            ci.cancel();
        }
    }
}
