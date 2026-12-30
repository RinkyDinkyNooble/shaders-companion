package com.rinkynooble.shaderscompanion.client.levels;

import com.mojang.blaze3d.platform.GlUtil;
import com.mojang.blaze3d.platform.Monitor;
import com.mojang.blaze3d.platform.Window;
import net.minecraft.client.Minecraft;

/** Asks Minecraft about the graphics card and the size of its picture. Needs the game's window. */
final class HardwareReader {
    /** The window's size when nobody has chosen one. */
    private static final int DEFAULT_WIDTH = 854;
    private static final int DEFAULT_HEIGHT = 480;

    private HardwareReader() {
    }

    static Hardware card() {
        return CardReader.read(GlUtil::getCpuInfo);
    }

    /** The size the game renders at. A window that still has the default size says nothing about how it will be played: then the monitor's. */
    static Pixels pixels() {
        Window window = Minecraft.getInstance().getWindow();
        if (!window.isFullscreen() && window.getScreenWidth() == DEFAULT_WIDTH && window.getScreenHeight() == DEFAULT_HEIGHT) {
            Monitor monitor = window.findBestMonitor();
            if (monitor != null) {
                return new Pixels(monitor.getCurrentMode().getWidth(), monitor.getCurrentMode().getHeight());
            }
        }
        return new Pixels(window.getWidth(), window.getHeight());
    }
}
