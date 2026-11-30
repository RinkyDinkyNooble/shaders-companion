package com.rinkynooble.shaderscompanion.fabric.verify.mixin;

import com.rinkynooble.shaderscompanion.verify.DevRun;
import com.rinkynooble.shaderscompanion.verify.MultiplayerRun;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Dev runs only: a screen is opening (NeoForge's screen opening event; since 26.2 the GUI sets the screen), and the
 * multiplayer check may replace it.
 */
@Mixin(Gui.class)
public abstract class DevScreenMixin {
    @ModifyVariable(method = "setScreen", at = @At("HEAD"), argsOnly = true)
    private Screen shaderscompanion$screenOpening(Screen screen) {
        DevRun.onScreenOpening(screen);
        Screen replacement = MultiplayerRun.onScreenOpening(screen);
        return replacement != null ? replacement : screen;
    }
}
