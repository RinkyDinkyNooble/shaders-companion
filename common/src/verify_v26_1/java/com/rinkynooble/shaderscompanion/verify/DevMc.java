package com.rinkynooble.shaderscompanion.verify;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.jetbrains.annotations.Nullable;

/**
 * Dev checks only: the parts of Minecraft the scenes use that 26.2 moved (the screen and the hidden GUI to the GUI and the HUD, coloured blocks into colour collections), as
 * they are on 26.1.
 */
public final class DevMc {
    private DevMc() {
    }

    public static void setScreen(@Nullable Screen screen) {
        Minecraft.getInstance().setScreen(screen);
    }

    public static @Nullable Screen screen() {
        return Minecraft.getInstance().screen;
    }

    /** Hides or shows the HUD and hand (F1). */
    public static void hideGui(boolean hide) {
        Minecraft.getInstance().options.hideGui = hide;
    }

    public static Block WHITE_CONCRETE() {
        return Blocks.WHITE_CONCRETE;
    }

    public static Block LIGHT_GRAY_STAINED_GLASS() {
        return Blocks.LIGHT_GRAY_STAINED_GLASS;
    }

    public static Block GRAY_CONCRETE() {
        return Blocks.GRAY_CONCRETE;
    }

    public static Block BLACK_STAINED_GLASS() {
        return Blocks.BLACK_STAINED_GLASS;
    }

    public static Block RED_CONCRETE() {
        return Blocks.RED_CONCRETE;
    }

    public static Block RED_TERRACOTTA() {
        return Blocks.RED_TERRACOTTA;
    }

    public static Block LIGHT_BLUE_STAINED_GLASS() {
        return Blocks.LIGHT_BLUE_STAINED_GLASS;
    }
}
