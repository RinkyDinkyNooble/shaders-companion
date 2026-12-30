package com.rinkynooble.shaderscompanion.client.settings;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LaunchSettingsTest {
    @TempDir
    Path game;

    @Test
    void aSwitchIsReadFromTheDefaultsWhileThereIsNoFile() throws IOException {
        Path config = game.resolve("client.toml");
        Path defaults = game.resolve("defaults.toml");
        assertFalse(LaunchSettings.off("installBundledPack", config, defaults));
        Files.writeString(defaults, "enabled = true\n  installBundledPack = false\n");
        assertTrue(LaunchSettings.off("installBundledPack", config, defaults));
        assertFalse(LaunchSettings.off("levels", config, defaults));
        Files.writeString(config, "#installBundledPack = false\ninstallBundledPack = true\nlevels = false\n");
        assertFalse(LaunchSettings.off("installBundledPack", config, defaults));
        assertTrue(LaunchSettings.off("levels", config, defaults));
    }

    @Test
    void everySwitchThatIsReadThisWayIsASetting() {
        assertTrue(Config.INSTALL_BUNDLED_PACK.name().equals("installBundledPack") && Config.LEVELS.name().equals("levels"));
    }
}
