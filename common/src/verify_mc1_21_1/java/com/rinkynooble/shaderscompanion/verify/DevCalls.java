package com.rinkynooble.shaderscompanion.verify;

import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;

/** What {@link DevRun} asks of the client, in the words of Minecraft 1.21.1. */
final class DevCalls {
    /** The game rules turned off so that a place stays as it is: the sun, the weather and new mobs. */
    static final String[] STILL = {"doDaylightCycle", "doWeatherCycle", "doMobSpawning"};

    private DevCalls() {
    }

    /** Runs a task between two ticks. */
    static void later(Runnable task) {
        Minecraft.getInstance().tell(task);
    }

    /** The open screen; null while the game still loads over it. */
    static Screen screen() {
        return Minecraft.getInstance().getOverlay() == null ? Minecraft.getInstance().screen : null;
    }

    static void openWorld(String folder) {
        Minecraft.getInstance().createWorldOpenFlows().openWorld(folder, () -> Minecraft.getInstance().setScreen(new TitleScreen()));
    }

    /** Hides the HUD and the hand (F1). */
    static void hideGui(boolean hidden) {
        Minecraft.getInstance().options.hideGui = hidden;
    }

    static float partialTick() {
        return Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(true);
    }

    static void shot(String name) {
        Screenshot.grab(Minecraft.getInstance().gameDirectory, name, Minecraft.getInstance().getMainRenderTarget(), message -> { });
    }
}
