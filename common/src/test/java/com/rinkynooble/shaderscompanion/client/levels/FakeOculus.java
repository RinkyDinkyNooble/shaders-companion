package com.rinkynooble.shaderscompanion.client.levels;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * Behaves as Oculus 1.8.0 does (read in its code): a pack's options file is read on top of the pack's defaults, and
 * written again without the options that have their default.
 */
final class FakeOculus implements PackLoader {
    /** A shader pack: its options with their defaults, and its presets. */
    static final class Pack {
        final Map<String, String> defaults = new HashMap<>();
        final Map<String, Map<String, String>> profiles = new HashMap<>();
        boolean broken;

        Pack option(String name, String value) {
            defaults.put(name, value);
            return this;
        }

        Pack profile(String name, Map<String, String> options) {
            profiles.put(name, options);
            return this;
        }
    }

    /** The game was killed, or ran out of memory. */
    static final class GameEnded extends Error {
    }

    final Map<String, Pack> packs = new HashMap<>();
    private final Path folder;
    private final PackOptionFiles files;

    boolean on = true;
    String chosen;
    int loads;
    boolean loadingFails;
    /** The game ends at this load, once the options file is written. */
    int endsAt = -1;
    private Map<String, String> loaded;

    FakeOculus(Path folder) {
        this.folder = folder;
        this.files = new PackOptionFiles(folder);
    }

    Pack install(String name) throws IOException {
        Files.createDirectories(folder);
        Files.writeString(folder.resolve(name), "a shader pack");
        Pack pack = new Pack();
        packs.put(name, pack);
        return pack;
    }

    /** A start of the game: the settings are kept, the pack is read again. */
    void restart() throws IOException {
        load(Map.of());
    }

    /** The player in the shader menu. */
    void playerSets(String option, String value) throws IOException {
        load(Map.of(option, value));
    }

    void playerPicks(String pack) throws IOException {
        chosen = pack;
        load(Map.of());
    }

    private void load(Map<String, String> queue) throws IOException {
        loads++;
        loaded = null;
        Pack pack = packs.get(chosen);
        if (!on || pack == null || pack.broken || loadingFails) {
            return;
        }
        Map<String, String> options = new TreeMap<>(pack.defaults);
        Map<String, String> saved = files.read(chosen);
        if (saved != null) {
            options.putAll(saved);
        }
        options.putAll(queue);
        options.keySet().retainAll(pack.defaults.keySet());
        Map<String, String> changed = new TreeMap<>(options);
        changed.entrySet().removeIf(option -> pack.defaults.get(option.getKey()).equals(option.getValue()));
        files.write(chosen, changed.isEmpty() ? null : changed);
        if (loads == endsAt) {
            throw new GameEnded();
        }
        loaded = options;
    }

    @Override
    public String missing() {
        return null;
    }

    @Override
    public boolean shadersOn() {
        return on;
    }

    @Override
    public String pack() {
        return chosen;
    }

    @Override
    public Map<String, String> packOptions() {
        return loaded;
    }

    @Override
    public Map<String, String> profile(String name) {
        return packs.get(chosen).profiles.get(name);
    }

    @Override
    public void select(boolean shaders, String pack) throws IOException {
        on = shaders;
        chosen = pack;
        load(Map.of());
    }

    @Override
    public void setOptions(Map<String, String> options) throws IOException {
        load(options);
    }
}
