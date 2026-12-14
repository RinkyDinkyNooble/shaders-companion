package com.rinkynooble.shaderscompanion.config;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.platform.Platform;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * A settings file in TOML, written, read and corrected the way Forge's (1.20.1) and NeoForge's config files are, so a
 * file either of them wrote carries over as it is, with no config library on Fabric: the same keys, comments, range
 * lines and sections, the values in the file's own order (a key the file lacks goes last in its section), the system's
 * line ends. Built like Forge's ForgeConfigSpec ({@code builder.comment(...).define(...)}).
 * <p>
 * Much as Forge does on loading: a file that is missing is copied from the loader's defaultconfigs folder or written with
 * the defaults; a number out of its range takes the nearest end of it, a list the entries that are valid; a key the spec
 * doesn't know is dropped, and a comment that isn't the spec's is replaced; then the file is written again. The file is
 * read again when it changes on disk ({@link #reloadIfChanged}). Unlike Forge, a mistake in it never changes another
 * setting: what the file lacks, or has in a form that isn't valid, stays as it was (at the start the default; a permission
 * is off then, {@link Builder#definePermission}), and a file that can't be read at all changes nothing, is left as it is,
 * and what is wrong with it is told ({@link #news}).
 */
public final class ConfigSpec {
    private final List<ConfigValue<?>> values;
    /** Section comments by section name (in the order the sections were pushed). */
    private final Map<String, List<String>> sectionComments;
    /** The order the values are written in: the file's order as it was last read, then the values it lacked. */
    private List<ConfigValue<?>> order;
    private final String whileUnread;
    private WatchedFile file;
    private volatile boolean known;
    private boolean writeFailed;
    /** Why the file can't be read, or null when it was. */
    private String broken;
    private String news;

    private ConfigSpec(List<ConfigValue<?>> values, Map<String, List<String>> sectionComments, String whileUnread) {
        this.values = List.copyOf(values);
        this.sectionComments = sectionComments;
        this.whileUnread = whileUnread;
        this.order = this.values;
        for (ConfigValue<?> value : this.values) {
            value.spec = this;
        }
    }

    /** Reads the file of this name in the loader's config folder (copied from its defaultconfigs folder when missing). */
    public void load(String fileName) {
        load(Platform.INSTANCE.configDir().resolve(fileName), Platform.INSTANCE.defaultConfigDir().resolve(fileName));
    }

    /**
     * At the start: reads the file, first copied from defaults (if that exists) when it is missing; written with the
     * defaults when there is neither, and corrected when a value or comment isn't right.
     */
    public synchronized void load(Path path, Path defaults) {
        file = new WatchedFile(path);
        known = false;
        broken = null;
        values.forEach(ConfigValue::reset);
        if (!file.exists() && defaults != null && Files.isRegularFile(defaults)) {
            try {
                Files.createDirectories(path.toAbsolutePath().getParent());
                Files.copy(defaults, path);
                ShadersCompanion.LOGGER.info("Shaders Companion: {} copied from {}", file.name(), defaults);
            } catch (IOException e) {
                ShadersCompanion.LOGGER.warn("Shaders Companion: copying {} to {} failed", defaults, path, e);
            }
        }
        read();
    }

    /** Reads the file again when it changed on disk since it was last read or written, or couldn't be opened then (looks once a second at most). */
    public synchronized void reloadIfChanged() {
        if (file != null && file.changed()) {
            readAgain();
        }
    }

    /** As {@link #reloadIfChanged()}, at once; whether it was read. */
    synchronized boolean reloadIfChanged(long now) {
        return file.changed(now) && readAgain();
    }

    private boolean readAgain() {
        // One that is gone is written again at the next start
        return file.exists() && read();
    }

    /**
     * Whether the values are the ones the file holds (or those it was written with): not while it could never be read
     * since the start, when they are only the defaults.
     */
    public boolean known() {
        return known;
    }

    /** Why the file can't be read, with the line and column when its text is the reason; null when it was read. */
    public synchronized String broken() {
        return broken;
    }

    /** What to tell the player about the file, once; null when there is nothing new. */
    public synchronized String news() {
        String said = news;
        news = null;
        return said;
    }

    /** Writes every value to the file. One that can't be read is left alone: it holds what the player wrote, with a mistake in it. */
    public synchronized void save() {
        if (file == null) {
            return;
        }
        if (broken != null) {
            news = broken + ". What is changed in the game isn't saved until it can.";
            return;
        }
        try {
            file.write(write());
            writeFailed = false;
        } catch (IOException e) {
            // A read-only file, most likely: the settings hold until the game stops, the file keeps what it had
            if (!writeFailed) {
                writeFailed = true;
                ShadersCompanion.LOGGER.warn("Shaders Companion: {} can't be written ({}); changes made in the game last until it is closed", file.path, e.toString());
            }
        }
    }

    /** Reads the file and takes its values; whether it could be read. */
    private boolean read() {
        Toml.Document parsed;
        boolean exists;
        try {
            String text = file.read();
            exists = text != null;
            parsed = exists ? Toml.parse(text) : Toml.Document.EMPTY;
        } catch (IOException | IllegalArgumentException e) {
            cannotRead(file.name() + " can't be read: " + WatchedFile.reason(e));
            return false;
        }
        if (known || broken != null) {
            ShadersCompanion.LOGGER.info("Shaders Companion: {} changed and was read again", file.name());
        }
        broken = null;
        news = null;
        take(parsed, exists);
        known = true;
        return true;
    }

    /** Nothing changes; told once for each time the player saves it, not each time it is tried again. */
    private void cannotRead(String why) {
        if (!file.triedAgain() || !why.equals(broken)) {
            broken = why;
            news = why + ". " + (known ? "The settings read before stay" : whileUnread) + " until it can.";
            ShadersCompanion.LOGGER.warn("Shaders Companion: {}", news);
        }
    }

    /** Takes the values of the file ({@code exists}: there is one), and writes it again when something in it isn't right. */
    private void take(Toml.Document parsed, boolean exists) {
        boolean corrected = !exists;
        Set<String> names = new HashSet<>();
        for (ConfigValue<?> value : values) {
            names.add(value.path);
            Object raw = parsed.values().get(value.path);
            if (raw == null) {
                if (exists) {
                    ShadersCompanion.LOGGER.warn("Shaders Companion: {} in {} was missing; it is now {}", value.path, file.name(), Toml.value(value.get()));
                }
                corrected = true;
            } else if (value.test(raw)) {
                value.read(raw);
            } else {
                value.correct(raw);
                String what = value.path + " in " + file.name() + " was not valid (" + Toml.value(raw) + "); it is now " + Toml.value(value.get());
                ShadersCompanion.LOGGER.warn("Shaders Companion: {}", what);
                if (value.told) {
                    news = what;
                }
                corrected = true;
            }
            if (exists && !value.comment.equals(parsed.comments().get(value.path))) {
                corrected = true;
            }
        }
        for (Map.Entry<String, List<String>> section : sectionComments.entrySet()) {
            List<String> comment = parsed.comments().get("[" + section.getKey());
            if (exists && !section.getValue().equals(comment == null ? List.of() : comment)) {
                corrected = true;
            }
        }
        for (String key : parsed.values().keySet()) {
            if (!names.contains(key)) {
                corrected = true;
            }
        }
        order = fileOrder(parsed);
        if (corrected) {
            save();
        }
    }

    /**
     * The values in the order the file had them, grouped by section (the sections in the file's order too, the keys
     * outside any section first), each group followed by its values the file lacked, in the spec's order; then the
     * sections the file lacked.
     */
    private List<ConfigValue<?>> fileOrder(Toml.Document parsed) {
        Map<String, Integer> position = new HashMap<>();
        int index = 0;
        for (String key : parsed.values().keySet()) {
            position.put(key, index++);
        }
        Map<String, List<ConfigValue<?>>> bySection = new LinkedHashMap<>();
        bySection.put("", new ArrayList<>());
        List<ConfigValue<?>> sorted = new ArrayList<>(values);
        sorted.sort(Comparator.comparingInt(value -> position.getOrDefault(value.path, Integer.MAX_VALUE)));
        for (ConfigValue<?> value : sorted) {
            bySection.computeIfAbsent(value.section(), section -> new ArrayList<>()).add(value);
        }
        List<ConfigValue<?>> ordered = new ArrayList<>(values.size());
        bySection.values().forEach(ordered::addAll);
        return ordered;
    }

    private String write() {
        // As Forge 1.20.1 wrote it: the system's line ends, an empty line before each section and at the end
        String nl = System.lineSeparator();
        StringBuilder out = new StringBuilder();
        String section = "";
        for (ConfigValue<?> value : order) {
            String valueSection = value.section();
            if (!valueSection.equals(section)) {
                section = valueSection;
                out.append(nl);
                for (String line : sectionComments.getOrDefault(section, List.of())) {
                    out.append('#').append(line).append(nl);
                }
                out.append('[').append(section).append(']').append(nl);
            }
            String indent = section.isEmpty() ? "" : "\t";
            for (String line : value.comment) {
                out.append(indent).append('#').append(line).append(nl);
            }
            out.append(indent).append(value.name()).append(" = ").append(Toml.value(value.get())).append(nl);
        }
        return out.append(nl).toString();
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

        /** A permission: a value that is neither true nor false turns it off, and that is told ({@link ConfigSpec#news}). */
        public BooleanValue definePermission(String name, boolean defaultValue) {
            BooleanValue value = new BooleanValue(key(name), defaultValue);
            value.offIfUnclear = true;
            value.told = true;
            return add(value);
        }

        public ConfigValue<String> define(String name, String defaultValue) {
            return add(new ConfigValue<>(key(name), defaultValue, raw -> raw instanceof String, raw -> (String) raw));
        }

        public IntValue defineInRange(String name, int defaultValue, int min, int max) {
            return add(new IntValue(key(name), defaultValue, min, max), "Range: " + min + " ~ " + max);
        }

        public <T> ConfigValue<T> defineInList(String name, T defaultValue, Collection<? extends T> allowed) {
            if (defaultValue instanceof Integer) {
                // TOML's integers are read as Long: one that fits in an int counts as that int (as Forge reads it)
                Function<Object, Object> asInt = raw -> raw instanceof Long l && l == l.intValue() ? (Object) l.intValue() : raw;
                @SuppressWarnings("unchecked")
                ConfigValue<T> value = new ConfigValue<>(key(name), defaultValue, raw -> allowed.contains(asInt.apply(raw)), raw -> (T) asInt.apply(raw));
                return add(value);
            }
            @SuppressWarnings("unchecked")
            ConfigValue<T> value = new ConfigValue<>(key(name), defaultValue, raw -> allowed.contains(raw), raw -> (T) raw);
            return add(value);
        }

        public <T> ConfigValue<List<? extends T>> defineListAllowEmpty(List<String> names, Supplier<List<? extends T>> defaultValue, Predicate<Object> elementValidator) {
            return add(new ListValue<>(key(String.join(".", names)), List.copyOf(defaultValue.get()), elementValidator));
        }

        /** A list of what isn't permitted: a mistake in it is told ({@link ConfigSpec#news}). */
        public <T> ConfigValue<List<? extends T>> defineExclusions(String name, Predicate<Object> elementValidator) {
            ListValue<T> value = new ListValue<>(key(name), List.of(), elementValidator);
            value.told = true;
            return add(value);
        }

        /** {@code whileUnread}: what holds while the file could never be read since the start ("The defaults are used"), for the player. */
        public ConfigSpec build(String whileUnread) {
            return new ConfigSpec(values, sectionComments, whileUnread);
        }
    }

    /** One setting: its key (with its section, dotted), default and comment lines. */
    public static class ConfigValue<T> {
        final String path;
        final T defaultValue;
        private final Predicate<Object> validator;
        private final Function<Object, T> converter;
        List<String> comment = List.of();
        /** Whether a mistake in it is told to the player, not only logged. */
        boolean told;
        ConfigSpec spec;
        private volatile T value;

        ConfigValue(String path, T defaultValue, Predicate<Object> validator, Function<Object, T> converter) {
            this.path = path;
            this.defaultValue = defaultValue;
            this.validator = validator;
            this.converter = converter;
            this.value = defaultValue;
        }

        /** Whether a value read from the file is valid as it is. */
        boolean test(Object raw) {
            try {
                return validator.test(raw);
            } catch (RuntimeException e) {
                return false;
            }
        }

        /** Takes a valid value read from the file. */
        void read(Object raw) {
            value = converter.apply(raw);
        }

        /** Takes what can be made of a value read from the file that isn't valid; by default nothing, and the value stays. */
        void correct(Object raw) {
        }

        void reset() {
            value = defaultValue;
        }

        String section() {
            int dot = path.lastIndexOf('.');
            return dot < 0 ? "" : path.substring(0, dot);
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
        private boolean offIfUnclear;

        BooleanValue(String path, boolean defaultValue) {
            // "true" and "false" as strings count too, as Forge has it
            super(path, defaultValue, raw -> raw instanceof Boolean || raw instanceof String s && (s.equalsIgnoreCase("true") || s.equalsIgnoreCase("false")),
                    raw -> raw instanceof Boolean b ? b : Boolean.valueOf(((String) raw).equalsIgnoreCase("true")));
        }

        @Override
        void correct(Object raw) {
            if (offIfUnclear) {
                set(false);
            }
        }

        public boolean getAsBoolean() {
            return get();
        }
    }

    public static final class IntValue extends ConfigValue<Integer> {
        public final int min;
        public final int max;

        IntValue(String path, int defaultValue, int min, int max) {
            // Any number within the range, read as an int (as Forge has it)
            super(path, defaultValue, raw -> raw instanceof Number n && n.doubleValue() >= min && n.doubleValue() <= max, raw -> ((Number) raw).intValue());
            this.min = min;
            this.max = max;
        }

        /** A number out of the range becomes the nearest end of it. */
        @Override
        void correct(Object raw) {
            if (raw instanceof Number n) {
                set(n.doubleValue() < min ? min : max);
            }
        }

        public int getAsInt() {
            return get();
        }
    }

    /** A list: valid when every entry is; corrected to its valid entries, if it has any. An entry without the brackets is a list of one. */
    public static final class ListValue<T> extends ConfigValue<List<? extends T>> {
        private final Predicate<Object> elementValidator;

        @SuppressWarnings("unchecked")
        ListValue(String path, List<? extends T> defaultValue, Predicate<Object> elementValidator) {
            super(path, defaultValue, raw -> raw instanceof List<?> list && list.stream().allMatch(elementValidator),
                    raw -> List.copyOf((List<? extends T>) raw));
            this.elementValidator = elementValidator;
        }

        @Override
        @SuppressWarnings("unchecked")
        void correct(Object raw) {
            List<Object> valid = new ArrayList<>(raw instanceof List<?> list ? list : List.of(raw));
            valid.removeIf(elementValidator.negate());
            if (!valid.isEmpty()) {
                set((List<? extends T>) List.copyOf(valid));
            }
        }
    }
}
