package com.rinkynooble.shaderscompanion.forge.verify;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.stream.Collectors;
import net.irisshaders.iris.Iris;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.AccessibilityOnboardingScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;

/**
 * Dev runs only (never shipped): plays the shader levels at the main menu, as a player would, and keeps the settings files after
 * each step (research/hardware-levels/play.sh). {@code -PdevLevels=<steps>}, one after another, with ";" between:
 * {@code keep:name} copies the settings files into kept/name, {@code shot:name}, {@code press:text} presses the button with this
 * text in it, {@code option:NAME:VALUE} changes an option as the shader menu does, {@code quit} closes the game,
 * {@code halt} ends it as the Task Manager does.
 */
final class LevelsProbe {
    private static final String STEPS = System.getProperty("shaderscompanion.devLevels", "");
    private static final int BETWEEN = 20;
    private static final List<String> FILES = List.of("config/oculus.properties", "config/shaderscompanion/levels/state.json", "shaderpacks/ABZA Shader.zip.txt", "options.txt");

    private static int ticks;
    private static int step;

    private LevelsProbe() {
    }

    static void tick() {
        Minecraft mc = Minecraft.getInstance();
        if (!STEPS.isEmpty() && mc.screen instanceof AccessibilityOnboardingScreen welcome && mc.getOverlay() == null) {
            // (a new player's first start shows it before the main menu)
            ShadersCompanion.LOGGER.info("Levels probe: the welcome screen is closed");
            welcome.onClose();
            return;
        }
        if (STEPS.isEmpty() || mc.getOverlay() != null || step == 0 && !(mc.screen instanceof TitleScreen) || ++ticks % BETWEEN != 0) {
            return;
        }
        String[] steps = STEPS.split(";");
        String[] words = (step < steps.length ? steps[step] : "quit").split(":");
        step++;
        try {
            run(mc, words);
        } catch (Exception e) {
            ShadersCompanion.LOGGER.error("Levels probe: {} failed", String.join(":", words), e);
        }
    }

    private static void run(Minecraft mc, String[] words) throws Exception {
        switch (words[0]) {
            case "keep" -> keep(mc.gameDirectory.toPath(), words[1]);
            case "shot" -> Screenshot.grab(mc.gameDirectory, "levels-" + words[1] + ".png", mc.getMainRenderTarget(), message -> { });
            case "press" -> press(mc.screen, words[1]);
            case "option" -> {
                Iris.getShaderPackOptionQueue().put(words[1], words[2]);
                Iris.reload();
            }
            case "quit" -> mc.stop();
            case "halt" -> Runtime.getRuntime().halt(1);
            default -> throw new IllegalArgumentException(words[0]);
        }
        ShadersCompanion.LOGGER.info("Levels probe: {} done; buttons: {}", String.join(":", words), buttons(mc.screen).stream()
                .map(button -> button.getMessage().getString() + (button.active ? "" : " (off)")).filter(text -> !text.isBlank()).collect(Collectors.joining(" | ")));
    }

    private static void press(Screen screen, String text) {
        Button button = buttons(screen).stream().filter(one -> one.getMessage().getString().contains(text)).findFirst().orElseThrow(() -> new IllegalArgumentException("no button " + text));
        if (!button.active) {
            throw new IllegalStateException("the button is off: " + text);
        }
        button.onPress();
    }

    private static List<Button> buttons(Screen screen) {
        return screen == null ? List.of() : screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast).toList();
    }

    private static void keep(Path game, String name) throws IOException {
        Path folder = Files.createDirectories(game.resolve("kept").resolve(name));
        for (String file : FILES) {
            Path from = game.resolve(file);
            if (Files.exists(from)) {
                Files.copy(from, folder.resolve(from.getFileName()), StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }
}
