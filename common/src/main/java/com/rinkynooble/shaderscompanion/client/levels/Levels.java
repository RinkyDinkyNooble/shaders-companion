package com.rinkynooble.shaderscompanion.client.levels;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.platform.Platform;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Supplier;

/** Starts the levels, or leaves everything alone and says why in the log. */
final class Levels {
    private static LevelManager manager;
    private static boolean started;

    private Levels() {
    }

    /** The levels, or null when the feature does nothing. */
    static LevelManager manager() {
        return manager;
    }

    /** Called as the shader loader starts, before it compiles a pack. */
    static void start(PackLoader loader, Supplier<Hardware> hardware, Supplier<Pixels> pixels) {
        if (started || !LevelsLaunch.on()) {
            return;
        }
        started = true;
        try {
            LevelManager fresh = create(loader, hardware, pixels);
            if (fresh != null) {
                fresh.start(LevelsLaunch.earlierSettings(), otherChooser());
                manager = fresh;
            }
        } catch (IOException | RuntimeException | LinkageError e) {
            ShadersCompanion.LOGGER.error("Shaders Companion: no shader levels, because of this error", e);
        }
    }

    private static LevelManager create(PackLoader loader, Supplier<Hardware> hardware, Supplier<Pixels> pixels) throws IOException {
        LevelsReader.Result read = LevelsReader.read(Files.readString(LevelsLaunch.file(), StandardCharsets.UTF_8));
        read.warnings().forEach(warning -> ShadersCompanion.LOGGER.warn("Shaders Companion: {}: {}", LevelsLaunch.FILE_NAME, warning));
        read.errors().forEach(error -> ShadersCompanion.LOGGER.error("Shaders Companion: {}: {}", LevelsLaunch.FILE_NAME, error));
        if (read.file() == null) {
            ShadersCompanion.LOGGER.error("Shaders Companion: no shader levels until config/{} is mended", LevelsLaunch.FILE_NAME);
            return null;
        }
        String missing = loader.missing();
        if (missing != null) {
            ShadersCompanion.LOGGER.warn("Shaders Companion: no shader levels, because this version of the shader loader has no {}", missing);
            return null;
        }
        Path folder = Platform.INSTANCE.configDir().resolve(ShadersCompanion.MOD_ID).resolve("levels");
        Hardware found = hardware.get();
        return new LevelManager(read.file(), Card.of(found, CardSpecs.table(), read.file().cards()), found.gl43(), pixels, loader,
                new PackOptionFiles(Platform.INSTANCE.gameDir().resolve("shaderpacks")), new SettingsCopies(folder), new StateFile(folder.resolve("state.json")));
    }

    /** Another mod that has its say on the first start, or null. */
    private static String otherChooser() {
        if (Platform.INSTANCE.isModLoaded("sodium_config_presets")) {
            return "Sodium Config Presets";
        }
        // The shader loader then reads its pack much later, when Distant Horizons is ready
        return Platform.INSTANCE.isModLoaded("distanthorizons") ? "Distant Horizons" : null;
    }

    /** At the main menu: says why nothing happens if the shader loader never called {@link #start}. */
    static void checkStarted() {
        if (!started && LevelsLaunch.on()) {
            started = true;
            ShadersCompanion.LOGGER.warn("Shaders Companion: no shader levels, because this version of the shader loader starts differently");
        }
    }
}
