package com.rinkynooble.shaderscompanion.verify;

import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;

/** What {@link DevRun} asks of the client, in the words of Minecraft 26.2 and later. */
final class DevCalls {
    /** The game rules turned off so that a place stays as it is: the sun, the weather and new mobs. */
    static final String[] STILL = {"advance_time", "advance_weather", "spawn_mobs"};

    private DevCalls() {
    }

    /** Runs a task between two ticks. */
    static void later(Runnable task) {
        Minecraft.getInstance().schedule(task);
    }

    /** The open screen; null while the game still loads over it. */
    static Screen screen() {
        return Minecraft.getInstance().gui.overlay() == null ? Minecraft.getInstance().gui.screen() : null;
    }

    static void openWorld(String folder) {
        Minecraft.getInstance().createWorldOpenFlows().openWorld(folder, () -> Minecraft.getInstance().gui.setScreen(new TitleScreen()));
    }

    /** Hides the HUD and the hand (F1). */
    static void hideGui(boolean hidden) {
        if (Minecraft.getInstance().gui.hud.isHidden() != hidden) {
            Minecraft.getInstance().gui.hud.toggle();
        }
    }

    static float partialTick() {
        return Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(true);
    }

    static void shot(String name) {
        Screenshot.grab(Minecraft.getInstance().gameDirectory, name, Minecraft.getInstance().gameRenderer.mainRenderTarget(), 1, message -> { });
    }
}
