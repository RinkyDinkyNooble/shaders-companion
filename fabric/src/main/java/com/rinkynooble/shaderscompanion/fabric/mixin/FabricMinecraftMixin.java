package com.rinkynooble.shaderscompanion.fabric.mixin;

import com.rinkynooble.shaderscompanion.client.ClientInit;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.gui.screens.ReceivingLevelScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.jetbrains.annotations.Nullable;

/**
 * The client's level is unloaded (Fabric API has no event for it): where NeoForge fires its level unload event for the
 * client, a level replaced by another, a disconnect (after its screen's last tick, before the integrated server is
 * waited for) and a level cleared.
 */
@Mixin(Minecraft.class)
public abstract class FabricMinecraftMixin {
    @Shadow
    @Nullable
    public ClientLevel level;

    @Inject(method = "setLevel", at = @At("HEAD"))
    private void shaderscompanion$levelReplaced(ClientLevel newLevel, ReceivingLevelScreen.Reason reason, CallbackInfo ci) {
        if (this.level != null) {
            ClientInit.levelUnloaded(this.level);
        }
    }

    @Inject(method = "disconnect(Lnet/minecraft/client/gui/screens/Screen;Z)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;updateScreenAndTick(Lnet/minecraft/client/gui/screens/Screen;)V", shift = At.Shift.AFTER))
    private void shaderscompanion$disconnected(Screen screen, boolean keepResourcePacks, CallbackInfo ci) {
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
