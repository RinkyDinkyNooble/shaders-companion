package com.rinkynooble.shaderscompanion.config;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.platform.FileSwap;
import com.rinkynooble.shaderscompanion.platform.Platform;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * A settings file in JSON, {@code config/shaderscompanion-<name>.json}, that holds only what the player changed. The
 * built-in settings are in the jar ({@code settings/<name>.json}) and the file's go over them, so a setting nobody
 * touched follows the mod from version to version. The file may have comments. It is written with help and no settings
 * when it is missing; what the built-in settings are and do is written to
 * {@code config/shaderscompanion/<name>-defaults.json} at every start.
 * <p>
 * The file is read again when it changes ({@link #reloadIfChanged}). One that can't be read changes nothing: what was
 * read before stays, at the start the built-in settings. A wrong entry is left out or put right and the rest counts.
 * Either is told once in the chat ({@link #news}).
 * <p>
 * Test builds wrote files of an older format that hold every setting: {@link OldSettings}.
 *
 * @param <T> what is made of it
 */
public final class JsonSettings<T> {
    /** Makes the settings out of the built-in ones and the file's; what is wrong with them is reported to the entries. */
    @FunctionalInterface
    public interface Reader<T> {
        T read(JsonEntry builtIn, JsonEntry own);
    }

    private static final long NO_FILE = Long.MIN_VALUE;
    /** A changed file is read once it is this old, in milliseconds: an editor may still be writing it. */
    private static final long SETTLED_MILLIS = 500L;
    private static final Pattern PLACE = Pattern.compile("^(.*?) at line (\\d+) column (\\d+)", Pattern.DOTALL);
    /** The JSON reader's words for what players get wrong most. */
    private static final Map<String, String> PLAIN = Map.of(
            "Expected name", "a name in quotes is expected here (or there is a comma too many before it)",
            "Expected value", "a value is expected here",
            "Expected ':'", "a : is expected here, between a name and its value",
            "Unterminated object", "a comma or } is expected here",
            "Unterminated array", "a comma or ] is expected here",
            "Unterminated string", "the quotes around this text aren't closed",
            "End of input", "the file ends too early: a } or ] is missing");

    private final String name;
    private final String fileName;
    private final int format;
    private final Reader<T> reader;
    private Path file;
    private T settings;
    private int version;
    /** The file's own settings as they were last read. */
    private JsonObject own;
    private boolean everRead;
    private long readAt = NO_FILE;
    private long lastCheck;
    private boolean missing;
    private String broken;
    private List<String> problems = List.of();
    private List<String> notHere = List.of();
    /** The file was read while playing, not at the start. */
    private boolean edited;
    private String news;

    /** @param format the format this version reads and writes; files of an older one are {@link OldSettings} */
    public JsonSettings(String name, int format, Reader<T> reader) {
        this.name = name;
        this.fileName = "shaderscompanion-" + name + ".json";
        this.format = format;
        this.reader = reader;
    }

    public String fileName() {
        return this.fileName;
    }

    /** The settings as they are now; another object after each change of theirs. */
    public T get() {
        return this.settings;
    }

    /** Goes up when the settings change. */
    public int version() {
        return this.version;
    }

    /** What is wrong with the file, the worst first. */
    public List<String> problems() {
        List<String> all = new ArrayList<>();
        if (this.broken != null) {
            all.add(this.broken);
        }
        all.addAll(this.problems);
        all.addAll(this.notHere);
        return all;
    }

    /** At the start: reads the file, or writes one, and writes the built-in settings for reference. */
    public void load() {
        this.load(Platform.INSTANCE.configDir());
    }

    /** As {@link #load()}, with another config folder. */
    public void load(Path folder) {
        this.file = folder.resolve(this.fileName);
        Path reference = folder.resolve("shaderscompanion").resolve(this.name + "-defaults.json");
        try {
            byte[] builtIn = this.resource("").getBytes(StandardCharsets.UTF_8);
            if (!Files.isRegularFile(reference) || !Arrays.equals(Files.readAllBytes(reference), builtIn)) {
                FileSwap.replace(reference, builtIn);
            }
        } catch (IOException e) {
            ShadersCompanion.LOGGER.warn("Shaders Companion: {} can't be written ({})", reference, e.toString());
        }
        this.read();
    }

    /** Reads the file now, whether it changed or not; returns what to say. */
    public String reload() {
        this.edited = true;
        this.read();
        String said = this.news();
        return said != null ? said : this.fileName + " read: " + this.changes();
    }

    /** Reads the file again when it changed on disk (looked at once a second at most). */
    public void reloadIfChanged() {
        long now = System.currentTimeMillis();
        if (now - this.lastCheck >= 1000L) {
            this.lastCheck = now;
            this.reloadIfChanged(now);
        }
    }

    /** As {@link #reloadIfChanged()}, at once; whether it was read. */
    boolean reloadIfChanged(long now) {
        long modified = this.modified();
        // Some editors replace a file by deleting it first: only one gone for two looks is gone
        boolean gone = modified == NO_FILE;
        boolean settled = gone ? this.missing : now < modified || now - modified >= SETTLED_MILLIS;
        this.missing = gone;
        if (modified == this.readAt || !settled) {
            return false;
        }
        this.edited = true;
        this.read();
        return true;
    }

    /** The file's time on disk. */
    private long modified() {
        try {
            return Files.isRegularFile(this.file) ? Files.getLastModifiedTime(this.file).toMillis() : NO_FILE;
        } catch (IOException e) {
            return NO_FILE;
        }
    }

    private void read() {
        this.readAt = this.modified();
        int was = this.version;
        String upgraded = null;
        try {
            if (this.readAt == NO_FILE) {
                this.writeNew();
            }
            JsonObject read = this.readAt == NO_FILE ? new JsonObject() : parse(Files.readString(this.file, StandardCharsets.UTF_8));
            int had = this.formatOf(read);
            if (had < this.format) {
                read = this.inThisFormat(OldSettings.changes(read, parse(this.resource("-old"))));
                upgraded = this.upgrade(read, had);
            }
            // Comments and spaces aside, is anything else now?
            if (!read.equals(this.own)) {
                this.take(read);
            }
            this.broken = null;
            this.everRead = true;
        } catch (IOException | RuntimeException e) {
            this.broken = this.fileName + " can't be read: " + reason(e);
            ShadersCompanion.LOGGER.warn("Shaders Companion: {}", this.broken);
            if (this.settings == null) {
                this.take(new JsonObject());
            }
        }
        if (this.broken != null) {
            this.news = this.broken + (this.everRead ? ". The settings read before stay until it can." : ". The built-in settings are used until it can.");
        } else if (this.version != was && !this.problems.isEmpty()) {
            this.news = this.wrong(this.problems);
        } else {
            this.news = upgraded;
        }
    }

    /** Makes the settings of what the file changes. */
    private void take(JsonObject changes) {
        List<String> found = new ArrayList<>();
        JsonEntry entry = new JsonEntry(changes, "", found);
        int had = (int) entry.number("format", this.format, 0, Integer.MAX_VALUE);
        if (had > this.format) {
            found.add("format " + had + " is a newer Shaders Companion's; this one knows the settings of format " + this.format + " only");
        }
        this.settings = this.reader.read(new JsonEntry(parse(this.resource("")), "built in", found), entry);
        entry.reportUnknown();
        this.own = changes;
        this.problems = List.copyOf(found);
        this.notHere = List.of();
        this.version++;
        found.forEach(problem -> ShadersCompanion.LOGGER.warn("Shaders Companion: {}: {}", this.fileName, problem));
        ShadersCompanion.LOGGER.info("Shaders Companion: {} read: {}", this.fileName, this.changes());
    }

    private String wrong(List<String> problems) {
        return this.fileName + ": " + problems.get(0) + (problems.size() == 1 ? "" : ". " + (problems.size() - 1) + " more: /shaderscompanion " + this.name + " status");
    }

    /** What the file changes, for the log and the chat. */
    private String changes() {
        List<String> names = new ArrayList<>();
        for (Map.Entry<String, JsonElement> entry : this.own.entrySet()) {
            if (entry.getValue().isJsonObject() && !entry.getKey().startsWith("_")) {
                entry.getValue().getAsJsonObject().keySet().stream().filter(name -> !name.startsWith("_")).forEach(names::add);
            } else if (entry.getValue().isJsonArray()) {
                names.add(entry.getKey());
            }
        }
        return names.isEmpty() ? "it changes nothing, all settings are the built-in ones" : "it changes " + String.join(", ", names);
    }

    /**
     * What to tell the player about the file, once: it can't be read, something in it is wrong, or it was brought up to
     * this version. Null when there is nothing new.
     */
    public String news() {
        String said = this.news;
        this.news = null;
        return said;
    }

    /**
     * The settings were compared with the world the player is in: what they name that it doesn't have (a typo, or a mod
     * that isn't there). Goes into the log and the status, and into the chat if the file was saved in this session.
     */
    public void notHere(List<String> names) {
        if (!names.isEmpty() && !names.equals(this.notHere)) {
            ShadersCompanion.LOGGER.info("Shaders Companion: {}: {}", this.fileName, String.join("; ", names));
            if (this.edited && this.news == null) {
                this.news = this.wrong(names);
            }
        }
        this.notHere = List.copyOf(names);
        this.edited = false;
    }

    // The file

    private int formatOf(JsonObject read) {
        JsonElement format = read.get("format");
        boolean number = format != null && format.isJsonPrimitive() && format.getAsJsonPrimitive().isNumber();
        return number ? format.getAsInt() : this.format;
    }

    private JsonObject inThisFormat(JsonObject changes) {
        JsonObject whole = new JsonObject();
        whole.addProperty("format", this.format);
        changes.entrySet().forEach(entry -> whole.add(entry.getKey(), entry.getValue()));
        return whole;
    }

    /** Writes the file again with what an old one changes, the old one kept beside it; returns what to tell the player. */
    private String upgrade(JsonObject changes, int had) {
        Path kept = this.file.resolveSibling(this.fileName + ".bak");
        try {
            Files.copy(this.file, kept, StandardCopyOption.REPLACE_EXISTING);
            String help = this.resource("-new").lines().takeWhile(line -> line.startsWith("//")).collect(Collectors.joining("\n", "", "\n"));
            this.write(help + OldSettings.text(changes) + "\n");
        } catch (IOException e) {
            ShadersCompanion.LOGGER.warn("Shaders Companion: {} is of format {} and can't be written again in format {} ({}); it is read as it is", this.file, had, this.format,
                    e.toString());
            return null;
        }
        ShadersCompanion.LOGGER.info("Shaders Companion: {} was of format {}, with every setting in it: it is written again with only those that differ from the built-in ones. The old file is {}",
                this.fileName, had, kept);
        return this.fileName + " now holds only the settings you changed; all others follow the mod. The old file is " + kept.getFileName();
    }

    private void writeNew() {
        try {
            this.write(this.resource("-new"));
        } catch (IOException e) {
            ShadersCompanion.LOGGER.warn("Shaders Companion: {} can't be written ({}); the built-in settings are used", this.file, e.toString());
        }
    }

    private void write(String text) throws IOException {
        FileSwap.replace(this.file, text.getBytes(StandardCharsets.UTF_8));
        this.readAt = this.modified();
    }

    /** {@code settings/<name><kind>.json} in the jar: "" the built-in settings, "-new" a new file, "-old" the last older format's. */
    private String resource(String kind) {
        String path = "/assets/shaderscompanion/settings/" + this.name + kind + ".json";
        try (InputStream in = JsonSettings.class.getResourceAsStream(path)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException | NullPointerException e) {
            throw new IllegalStateException(path + " is missing from the mod's jar", e);
        }
    }

    /** A file's content; one that is empty, or has only comments, changes nothing. */
    static JsonObject parse(String text) {
        JsonReader reader = new JsonReader(new StringReader(text));
        reader.setLenient(true);
        JsonElement read = JsonParser.parseReader(reader);
        if (read.isJsonNull()) {
            return new JsonObject();
        }
        try {
            if (!read.isJsonObject() || reader.peek() != JsonToken.END_DOCUMENT) {
                // (The reader's own words for where it is: "JsonReader at line 3 column 2 path $")
                throw new JsonParseException((read.isJsonObject() ? "there is a } too many before this" : "the settings must be in { }") + reader.toString().replaceFirst("^\\S*", ""));
            }
        } catch (IOException e) {
            throw new JsonParseException(e.getMessage(), e);
        }
        return read.getAsJsonObject();
    }

    /** Why a file can't be read, with the line and column when its text is the reason. */
    private static String reason(Exception e) {
        if (e instanceof CharacterCodingException) {
            return "it isn't saved as UTF-8 text";
        }
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            Matcher place = PLACE.matcher(String.valueOf(cause.getMessage()));
            if (place.find() && !place.group(1).contains("Exception: ")) {
                return "line " + place.group(2) + ", column " + place.group(3) + ": " + PLAIN.getOrDefault(place.group(1), place.group(1));
            }
        }
        return e.toString();
    }
}
