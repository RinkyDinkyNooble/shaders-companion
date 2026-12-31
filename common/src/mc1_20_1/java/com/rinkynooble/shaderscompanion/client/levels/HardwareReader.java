package com.rinkynooble.shaderscompanion.client.levels;

import com.mojang.blaze3d.platform.GlUtil;
import com.mojang.blaze3d.platform.Monitor;
import com.mojang.blaze3d.platform.Window;
import net.minecraft.client.Minecraft;

/** Asks Minecraft about the graphics card and the size of its picture. Needs the game's window. */
final class HardwareReader {
    private static final PlayedSize PLAYED = new PlayedSize();

    private HardwareReader() {
    }

    static Hardware card() {
        return CardReader.read(GlUtil::getCpuInfo);
    }

    /** The size the game renders at, or the monitor's while the window is still the launcher's. */
    static Pixels pixels() {
        Window window = Minecraft.getInstance().getWindow();
        Monitor monitor = window.findBestMonitor();
        return PLAYED.of(new Pixels(window.getWidth(), window.getHeight()), window.isFullscreen(),
                monitor == null ? null : new Pixels(monitor.getCurrentMode().getWidth(), monitor.getCurrentMode().getHeight()));
    }
}
