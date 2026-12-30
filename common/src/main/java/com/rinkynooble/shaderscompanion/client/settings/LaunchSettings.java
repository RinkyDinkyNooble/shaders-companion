package com.rinkynooble.shaderscompanion.client.settings;

import com.rinkynooble.shaderscompanion.platform.Platform;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;

/**
 * Switches of the client's settings file that are needed as the game launches, before the settings are loaded
 * ({@link Config}): read straight from the file, or from the modpack's default one while there is none yet. Uses no class
 * of Minecraft's.
 */
public final class LaunchSettings {
    private static final String FILE = "shaderscompanion-client.toml";

    private LaunchSettings() {
    }

    /** Whether the settings file turns this switch off. */
    public static boolean off(String name) throws IOException {
        return off(name, Platform.INSTANCE.configDir().resolve(FILE), Platform.INSTANCE.defaultConfigDir().resolve(FILE));
    }

    static boolean off(String name, Path config, Path defaults) throws IOException {
        Path file = Files.isRegularFile(config) ? config : defaults;
        return Files.isRegularFile(file) && Pattern.compile("(?mi)^\\s*" + name + "\\s*=\\s*\"?false\\b").matcher(Files.readString(file, StandardCharsets.UTF_8)).find();
    }
}
