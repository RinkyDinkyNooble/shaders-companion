package com.rinkynooble.shaderscompanion.fabric.mixin;

import com.rinkynooble.shaderscompanion.client.ClientInit;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.jetbrains.annotations.Nullable;

/**
 * The client's level is unloaded (Fabric API has no event for it): where NeoForge fires its level unload event for the
 * client, a level replaced by another, a disconnect (as the GUI lets go of the level, before the integrated server is
 * waited for; since 26.2 the HUD lets go of it) and a level cleared.
 */
@Mixin(Minecraft.class)
public abstract class FabricMinecraftMixin {
    @Shadow
    @Nullable
    public ClientLevel level;

    @Inject(method = "setLevel", at = @At("HEAD"))
    private void shaderscompanion$levelReplaced(ClientLevel newLevel, CallbackInfo ci) {
        if (this.level != null) {
            ClientInit.levelUnloaded(this.level);
        }
    }

    @Inject(method = "disconnect(Lnet/minecraft/client/gui/screens/Screen;ZZ)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/Hud;onDisconnected()V", shift = At.Shift.AFTER))
    private void shaderscompanion$disconnected(Screen screen, boolean keepResourcePacks, boolean stopSound, CallbackInfo ci) {
        if (this.level != null) {
            ClientInit.levelUnloaded(this.level);
        }
    }

    @Inject(method = "clearClientLevel", at = @At("HEAD"))
    private void shaderscompanion$levelCleared(Screen screen, CallbackInfo ci) {
        if (this.level != null) {
            ClientInit.levelUnloaded(this.level);
        }
    }
}
