package com.rinkynooble.shaderscompanion.config;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * A settings file in TOML, written and read the way Forge's and NeoForge's config files are (the same keys, comments,
 * range lines and sections), so the 1.20.1 build's {@code config/shaderscompanion-client.toml} carries over as it is,
 * with no config library on Fabric. Built like Forge's ConfigSpec ({@code builder.comment(...).define(...)}); a value
 * missing from the file or not valid takes its default and the file is written again, as Forge does. The file is read
 * again when it changes on disk ({@link #reloadIfChanged}, called about once a second).
 */
public final class ConfigSpec {
    private final List<ConfigValue<?>> values;
    /** Section comments by section name (in the order the sections were pushed). */
    private final Map<String, List<String>> sectionComments;
    private Path file;
    private long loadedModified = Long.MIN_VALUE;
    private long lastCheck;

    private ConfigSpec(List<ConfigValue<?>> values, Map<String, List<String>> sectionComments) {
        this.values = List.copyOf(values);
        this.sectionComments = sectionComments;
        for (ConfigValue<?> value : this.values) {
            value.spec = this;
        }
    }

    /** Reads the file (written with the defaults when it is missing; corrected when a value is missing or not valid). */
    public synchronized void load(Path path) {
        file = path;
        read(true);
    }

    /** Reads the file again when it changed on disk since it was last read or written (at most once a second). */
    public void reloadIfChanged() {
        long now = System.currentTimeMillis();
        if (file == null || now - lastCheck < 1000L) {
            return;
        }
        lastCheck = now;
        synchronized (this) {
            try {
                if (Files.isRegularFile(file) && Files.getLastModifiedTime(file).toMillis() != loadedModified) {
                    ShadersCompanion.LOGGER.info("Shaders Companion: {} changed, reading it again", file.getFileName());
                    read(true);
                }
            } catch (IOException e) {
                // Read again at the next check
            }
        }
    }

    /** Writes every value to the file. */
    public synchronized void save() {
        if (file == null) {
            return;
        }
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
            Path temp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(temp, write(), StandardCharsets.UTF_8);
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            loadedModified = Files.getLastModifiedTime(file).toMillis();
        } catch (IOException e) {
            ShadersCompanion.LOGGER.error("Shaders Companion: writing {} failed", file, e);
        }
    }

    private void read(boolean correct) {
        Map<String, Object> parsed = Map.of();
        boolean exists = Files.isRegularFile(file);
        if (exists) {
            try {
                parsed = Toml.parse(Files.readString(file, StandardCharsets.UTF_8));
            } catch (IOException | RuntimeException e) {
                ShadersCompanion.LOGGER.warn("Shaders Companion: {} can't be read ({}); its settings are back to their defaults", file.getFileName(), e.toString());
                try {
                    Files.copy(file, file.resolveSibling(file.getFileName() + ".bak"), StandardCopyOption.REPLACE_EXISTING);
                } catch (IOException ignored) {
                    // Overwritten below anyway
                }
                parsed = Map.of();
            }
        }
        boolean corrected = !exists;
        java.util.Set<String> known = new java.util.HashSet<>();
        for (ConfigValue<?> value : values) {
            known.add(value.path);
            Object raw = parsed.get(value.path);
            if (raw == null || !value.accept(raw)) {
                if (exists) {
                    ShadersCompanion.LOGGER.warn("Shaders Companion: {} in {} was {}; it is now {}", value.path, file.getFileName(),
                            raw == null ? "missing" : "not valid (" + raw + ")", Toml.value(value.defaultValue));
                }
                value.reset();
                corrected = true;
            }
        }
        for (String key : parsed.keySet()) {
            if (!known.contains(key)) {
                corrected = true;
            }
        }
        if (corrected && correct) {
            save();
        } else {
            try {
                loadedModified = Files.getLastModifiedTime(file).toMillis();
            } catch (IOException e) {
                loadedModified = Long.MIN_VALUE;
            }
        }
    }

    private String write() {
        StringBuilder out = new StringBuilder();
        String section = "";
        for (ConfigValue<?> value : values) {
            int dot = value.path.lastIndexOf('.');
            String valueSection = dot < 0 ? "" : value.path.substring(0, dot);
            if (!valueSection.equals(section)) {
                section = valueSection;
                if (!out.isEmpty()) {
                    out.append('\n');
                }
                for (String line : sectionComments.getOrDefault(section, List.of())) {
                    out.append('#').append(line).append('\n');
                }
                out.append('[').append(section).append("]\n");
            }
            String indent = section.isEmpty() ? "" : "\t";
            for (String line : value.comment) {
                out.append(indent).append('#').append(line).append('\n');
            }
            String key = dot < 0 ? value.path : value.path.substring(dot + 1);
            out.append(indent).append(key).append(" = ").append(Toml.value(value.get())).append('\n');
        }
        return out.toString();
    }

    public static final class Builder {
        private final List<ConfigValue<?>> values = new ArrayList<>();
        private final Map<String, List<String>> sectionComments = new LinkedHashMap<>();
        private final List<String> path = new ArrayList<>();
        private List<String> comment = List.of();

        public Builder comment(String... lines) {
            List<String> split = new ArrayList<>();
            for (String line : lines) {
                split.addAll(List.of(line.split("\n")));
            }
            comment = split;
            return this;
        }

        public Builder push(String section) {
            path.add(section);
            sectionComments.put(String.join(".", path), comment);
            comment = List.of();
            return this;
        }

        public Builder pop() {
            path.remove(path.size() - 1);
            return this;
        }

        private String key(String name) {
            return path.isEmpty() ? name : String.join(".", path) + "." + name;
        }

        private <V extends ConfigValue<?>> V add(V value, String... extraComment) {
            List<String> lines = new ArrayList<>(comment);
            lines.addAll(List.of(extraComment));
            value.comment = lines;
            comment = List.of();
            values.add(value);
            return value;
        }

        public BooleanValue define(String name, boolean defaultValue) {
            return add(new BooleanValue(key(name), defaultValue));
        }

        public ConfigValue<String> define(String name, String defaultValue) {
            return add(new ConfigValue<>(key(name), defaultValue, raw -> raw instanceof String, raw -> (String) raw));
        }

        public IntValue defineInRange(String name, int defaultValue, int min, int max) {
            return add(new IntValue(key(name), defaultValue, min, max), "Range: " + min + " ~ " + max);
        }

        public <T> ConfigValue<T> defineInList(String name, T defaultValue, Collection<? extends T> allowed) {
            List<String> names = new ArrayList<>();
            for (T t : allowed) {
                names.add(String.valueOf(t));
            }
            if (defaultValue instanceof Integer) {
                @SuppressWarnings("unchecked")
                ConfigValue<T> value = (ConfigValue<T>) new ConfigValue<>(key(name), (Integer) defaultValue,
                        raw -> raw instanceof Long l && allowed.contains(Math.toIntExact(l)), raw -> Math.toIntExact((Long) raw));
                return add(value, "Allowed Values: " + String.join(", ", names));
            }
            @SuppressWarnings("unchecked")
            ConfigValue<T> value = new ConfigValue<>(key(name), defaultValue, raw -> allowed.contains(raw), raw -> (T) raw);
            return add(value, "Allowed Values: " + String.join(", ", names));
        }

        public <T> ConfigValue<List<? extends T>> defineListAllowEmpty(List<String> names, Supplier<List<? extends T>> defaultValue, Predicate<Object> elementValidator) {
            @SuppressWarnings("unchecked")
            ConfigValue<List<? extends T>> value = new ConfigValue<>(key(String.join(".", names)), List.copyOf(defaultValue.get()),
                    raw -> raw instanceof List<?> list && list.stream().allMatch(elementValidator), raw -> List.copyOf((List<? extends T>) raw));
            return add(value);
        }

        public ConfigSpec build() {
            return new ConfigSpec(values, sectionComments);
        }
    }

    /** One setting: its key (with its section, dotted), default and comment lines. */
    public static class ConfigValue<T> {
        final String path;
        final T defaultValue;
        private final Predicate<Object> validator;
        private final java.util.function.Function<Object, T> converter;
        List<String> comment = List.of();
        ConfigSpec spec;
        private volatile T value;

        ConfigValue(String path, T defaultValue, Predicate<Object> validator, java.util.function.Function<Object, T> converter) {
            this.path = path;
            this.defaultValue = defaultValue;
            this.validator = validator;
            this.converter = converter;
            this.value = defaultValue;
        }

        boolean accept(Object raw) {
            try {
                if (!validator.test(raw)) {
                    return false;
                }
                value = converter.apply(raw);
                return true;
            } catch (RuntimeException e) {
                return false;
            }
        }

        void reset() {
            value = defaultValue;
        }

        public T get() {
            return value;
        }

        public T getDefault() {
            return defaultValue;
        }

        /** Sets the value in memory; {@link #save()} writes the file. */
        public void set(T newValue) {
            value = Objects.requireNonNull(newValue);
        }

        /** Writes the whole file with this value and every other. */
        public void save() {
            if (spec != null) {
                spec.save();
            }
        }

        /** The key, as in the file (without its section). */
        public String name() {
            int dot = path.lastIndexOf('.');
            return dot < 0 ? path : path.substring(dot + 1);
        }
    }

    public static final class BooleanValue extends ConfigValue<Boolean> {
        BooleanValue(String path, boolean defaultValue) {
            super(path, defaultValue, raw -> raw instanceof Boolean, raw -> (Boolean) raw);
        }

        public boolean getAsBoolean() {
            return get();
        }
    }

    public static final class IntValue extends ConfigValue<Integer> {
        public final int min;
        public final int max;

        IntValue(String path, int defaultValue, int min, int max) {
            super(path, defaultValue, raw -> raw instanceof Long l && l >= min && l <= max, raw -> Math.toIntExact((Long) raw));
            this.min = min;
            this.max = max;
        }

        public int getAsInt() {
            return get();
        }
    }
}
