package com.rinkynooble.shaderscompanion.verify;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.jetbrains.annotations.Nullable;

/**
 * Dev checks only: the parts of Minecraft the scenes use that 26.2 moved: the screen to the GUI, the hidden GUI to the HUD, coloured blocks into colour collections (26.2
 * and 26.3).
 */
public final class DevMc {
    private DevMc() {
    }

    public static void setScreen(@Nullable Screen screen) {
        Minecraft.getInstance().gui.setScreen(screen);
    }

    public static @Nullable Screen screen() {
        return Minecraft.getInstance().gui.screen();
    }

    /** Hides or shows the HUD and hand (F1). */
    public static void hideGui(boolean hide) {
        var hud = Minecraft.getInstance().gui.hud;
        if (hud.isHidden() != hide) {
            hud.toggle();
        }
    }

    public static Block WHITE_CONCRETE() {
        return Blocks.CONCRETE.white();
    }

    public static Block LIGHT_GRAY_STAINED_GLASS() {
        return Blocks.STAINED_GLASS.lightGray();
    }

    public static Block GRAY_CONCRETE() {
        return Blocks.CONCRETE.gray();
    }

    public static Block BLACK_STAINED_GLASS() {
        return Blocks.STAINED_GLASS.black();
    }

    public static Block RED_CONCRETE() {
        return Blocks.CONCRETE.red();
    }

    public static Block RED_TERRACOTTA() {
        return Blocks.DYED_TERRACOTTA.red();
    }

    public static Block LIGHT_BLUE_STAINED_GLASS() {
        return Blocks.STAINED_GLASS.lightBlue();
    }
}
