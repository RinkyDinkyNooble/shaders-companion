package com.rinkynooble.shaderscompanion.platform;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Optional;
import java.util.ServiceLoader;

/**
 * What the shared code needs from the mod loader on both sides (a dedicated server included): paths and which mods are
 * installed. Each loader's jar provides one implementation (META-INF/services), found when this interface is first used,
 * which can be as early as the mixin config plugin at launch. Events, ticks and commands are wired the other way round:
 * each loader's entry point calls the shared code's handlers. The far terrain channel's transport is the loader's too
 * ({@code Network} on the lines with Minecraft's custom payloads, FarNet's own channel on Forge 1.20.1).
 */
public interface Platform {
    Platform INSTANCE = load(Platform.class);

    /** "Forge", "NeoForge" or "Fabric", for log lines. */
    String loaderName();

    /** The game's folder (the instance's, with config, mods, saves and shaderpacks in it). */
    Path gameDir();

    Path configDir();

    /**
     * The folder a missing config file is first copied from, as the loader's own config system does (defaultconfigs in
     * the game's folder, where modpacks put their settings).
     */
    default Path defaultConfigDir() {
        return gameDir().resolve("defaultconfigs");
    }

    /** Whether this is a game with a client (singleplayer and multiplayer), not a dedicated server. */
    boolean isClient();

    /** Whether a mod is installed. Works from launch on (before mods are constructed), as the mixin config plugin needs. */
    boolean isModLoaded(String modId);

    /** An installed mod's version as its metadata gives it; null when it isn't installed. Works from launch on. */
    String modVersion(String modId);

    /**
     * Whether an installed mod's jar holds a class (by its binary name, read as a file: nothing is loaded); false when the
     * mod isn't installed. Works from launch on.
     */
    boolean modHasClass(String modId, String className);

    /**
     * The loader's implementation of a service: by ServiceLoader, else (a class loader that doesn't offer this jar's
     * providers to it) the first class named in the jar's META-INF/services file, through the same class loader.
     */
    static <T> T load(Class<T> service) {
        Optional<T> found = ServiceLoader.load(service, service.getClassLoader()).findFirst();
        if (found.isPresent()) {
            return found.get();
        }
        ClassLoader loader = service.getClassLoader();
        try (InputStream in = loader.getResourceAsStream("META-INF/services/" + service.getName())) {
            if (in != null) {
                for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
                    String name = line.replaceFirst("#.*", "").trim();
                    if (!name.isEmpty()) {
                        return service.cast(Class.forName(name, true, loader).getDeclaredConstructor().newInstance());
                    }
                }
            }
        } catch (IOException | ReflectiveOperationException e) {
            throw new IllegalStateException("Shaders Companion: no " + service.getSimpleName() + " for this mod loader", e);
        }
        throw new IllegalStateException("Shaders Companion: no " + service.getSimpleName() + " for this mod loader");
    }
}
