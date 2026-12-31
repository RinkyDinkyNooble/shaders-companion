package com.rinkynooble.shaderscompanion.client.levels;

import com.mojang.logging.LogUtils;
import com.rinkynooble.shaderscompanion.client.settings.LaunchSettings;
import com.rinkynooble.shaderscompanion.platform.Platform;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Properties;
import java.util.stream.Stream;
import org.slf4j.Logger;

/**
 * What is looked at as the game launches: whether there are levels at all, and whether the player had settings before this
 * start. The game, the shader loader and other mods write theirs on the first start already, so the answer has to come
 * before them. Uses no class of Minecraft's.
 */
public final class LevelsLaunch {
    static final String FILE_NAME = "shaderscompanion-levels.json";
    private static final Logger LOGGER = LogUtils.getLogger();

    /** What Oculus 1.8.0 writes into its settings file when there is none (IrisConfig). */
    private static final Map<String, String> LOADER_WRITES = Map.of("shaderPack", "", "enableShaders", "true", "enableDebugOptions", "false",
            "disableUpdateMessage", "false", "maxShadowRenderDistance", "32", "colorSpace", "SRGB");

    private static boolean on;
    private static String earlierSettings = "something that couldn't be looked at";

    private LevelsLaunch() {
    }

    /** Once, from the mixin config plugin. */
    public static void look() {
        if (!Platform.INSTANCE.isClient()) {
            return;
        }
        try {
            if (!Files.isRegularFile(file())) {
                LOGGER.info("Shaders Companion: no shader levels, there is no config/{}", FILE_NAME);
            } else if (LaunchSettings.off("levels")) {
                LOGGER.info("Shaders Companion: no shader levels, levels is off");
            } else {
                earlierSettings = earlierSettings(Platform.INSTANCE.gameDir());
                on = true;
            }
        } catch (IOException | RuntimeException e) {
            LOGGER.error("Shaders Companion: no shader levels, because of this error", e);
        }
    }

    static Path file() {
        return Platform.INSTANCE.configDir().resolve(FILE_NAME);
    }

    /** Whether there is a levels file and the feature isn't switched off. */
    public static boolean on() {
        return on;
    }

    /** The first settings file that was there before this start, or null if this is the first start. */
    static String earlierSettings() {
        return earlierSettings;
    }

    /**
     * Whether this is the shader loader's settings file as it writes it itself. It does so before the game's window opens, so
     * a first start that ends there leaves the file, but no choice of the player's.
     */
    private static boolean untouched(Path file) throws IOException {
        if (!file.toString().endsWith(".properties")) {
            return false;
        }
        Properties properties = new Properties();
        try (InputStream in = Files.newInputStream(file)) {
            properties.load(in);
        }
        return properties.containsKey("shaderPack") && properties.stringPropertyNames().stream().allMatch(name -> properties.getProperty(name).equals(LOADER_WRITES.get(name)));
    }

    static String earlierSettings(Path game) throws IOException {
        for (String file : new String[]{"options.txt", "config/oculus.properties", "config/iris.properties"}) {
            if (Files.exists(game.resolve(file)) && !untouched(game.resolve(file))) {
                return file;
            }
        }
        Path shaderpacks = game.resolve("shaderpacks");
        if (Files.isDirectory(shaderpacks)) {
            try (Stream<Path> files = Files.list(shaderpacks)) {
                return files.map(file -> file.getFileName().toString()).filter(name -> name.endsWith(".txt")).sorted().findFirst()
                        .map(name -> "shaderpacks/" + name).orElse(null);
            }
        }
        return null;
    }
}
