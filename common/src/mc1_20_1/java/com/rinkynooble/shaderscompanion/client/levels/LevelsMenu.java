package com.rinkynooble.shaderscompanion.client.levels;

import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;

/** The main menu's button, switching at the end of a tick, and noticing that the first start has gone well. */
public final class LevelsMenu {
    // FancyMenu finds a button by its place, so it never moves
    private static final int BUTTON_X = 4;
    private static final int BUTTON_Y = 4;
    private static final int BUTTON_WIDTH = 170;
    /** Ticks in a world after which the first start counts as gone well: one minute. */
    private static final int PROVED_AFTER = 1200;

    private static boolean menuReached;
    private static int worldTicks;
    private static Runnable task;
    private static int taskIn;

    private LevelsMenu() {
    }

    /**
     * Runs this at the end of a tick, once the screen had time to say that it takes a moment.
     *
     * @return whether it will be run: not while something else is waiting
     */
    static boolean soon(Runnable what) {
        if (task != null) {
            return false;
        }
        task = what;
        taskIn = 3;
        return true;
    }

    /** A screen is about to be set up: the main menu, in which the shader loader compiles its pack. */
    public static void screenOpening(Screen screen) {
        LevelManager manager = Levels.manager();
        if (manager != null && screen instanceof TitleScreen) {
            manager.menuOpens();
        }
    }

    /** A screen has been set up, also again after the window changed its size. */
    public static void screenOpened(Screen screen, Consumer<Button> add) {
        if (!(screen instanceof TitleScreen)) {
            return;
        }
        Levels.checkStarted();
        LevelManager manager = Levels.manager();
        if (manager == null) {
            return;
        }
        if (!menuReached && manager.fellBack()) {
            SystemToast.add(Minecraft.getInstance().getToasts(), SystemToast.SystemToastIds.PERIODIC_NOTIFICATION,
                    Component.translatable("shaderscompanion.levels.crash.title"), Component.translatable("shaderscompanion.levels.crash.short"));
        }
        menuReached = true;
        if (manager.file().mainMenuButton()) {
            add.accept(Button.builder(Component.translatable("shaderscompanion.levels.button", Texts.inUse(manager.status())),
                            button -> Minecraft.getInstance().setScreen(new LevelsScreen(screen)))
                    .bounds(BUTTON_X, BUTTON_Y, BUTTON_WIDTH, 20)
                    .tooltip(Tooltip.create(Texts.recommended(manager)))
                    .build());
        }
    }

    /** The end of each client tick. */
    public static void tick() {
        LevelManager manager = Levels.manager();
        if (manager == null) {
            return;
        }
        if (task != null && --taskIn <= 0) {
            Runnable now = task;
            task = null;
            now.run();
        }
        if (Minecraft.getInstance().level != null && worldTicks <= PROVED_AFTER && ++worldTicks == PROVED_AFTER) {
            manager.provedItself();
        }
    }

    /** The game closes properly. */
    public static void closing() {
        LevelManager manager = Levels.manager();
        if (manager != null) {
            manager.closing(menuReached);
        }
    }
}
