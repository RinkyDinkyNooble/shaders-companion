package com.rinkynooble.shaderscompanion.verify;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;

/** What the dev scenes share (one scene a run): steps that follow one another, commands, shots named by scene and -PdevTag. */
final class SceneSteps {
    private record Step(int ticks, Runnable action) {
    }

    private static final List<Step> steps = new ArrayList<>();
    private static int next;
    private static int waited;

    private SceneSteps() {
    }

    /** Runs this so many ticks after the step before. */
    static void then(int wait, Runnable action) {
        steps.add(new Step(wait, action));
    }

    /** A tick of the scene: the steps that are due; true 20 ticks after the last one. */
    static boolean run() {
        waited++;
        while (next < steps.size() && waited >= steps.get(next).ticks) {
            steps.get(next++).action.run();
            waited = 0;
        }
        return next >= steps.size() && waited >= 20;
    }

    /** A command as the player. */
    static void command(String text, Object... values) {
        Minecraft.getInstance().player.connection.sendCommand(String.format(Locale.ROOT, text, values));
    }

    /** Takes "shaderscompanion-&lt;scene&gt;-&lt;-PdevTag&gt;-&lt;name&gt;.png". */
    static void shot(String scene, String name) {
        Minecraft mc = Minecraft.getInstance();
        Screenshot.grab(mc.gameDirectory, "shaderscompanion-" + scene + "-" + System.getProperty("shaderscompanion.devTag", "run") + "-" + name + ".png",
                mc.getMainRenderTarget(), message -> { });
    }
}
