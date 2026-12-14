package com.rinkynooble.shaderscompanion.client.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.rinkynooble.shaderscompanion.config.JsonSettings;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.StringJoiner;
import java.util.function.Consumer;

/** For the tests of the fog's and the clouds' settings: reading a file's text, and settings as text to compare. */
public final class SettingsText {
    private SettingsText() {
    }

    /** Puts a text in the config folder as a settings file and reads it. */
    public static <T> T read(JsonSettings<T> settings, Path folder, String text) throws IOException {
        Files.writeString(folder.resolve(settings.fileName()), text);
        settings.load(folder);
        return settings.get();
    }

    /**
     * Edits the file a test build wrote and reads it twice: written again in this version's format, and as it is (it
     * holds every setting, so this version reads the same out of it). Returns both, the one written again first.
     */
    public static <T> List<T> readOld(JsonSettings<T> settings, Path folder, String name, int format, Consumer<JsonObject> edit) throws IOException {
        JsonObject file = JsonParser.parseString(shipped(name + "-old")).getAsJsonObject();
        edit.accept(file);
        T upgraded = read(settings, folder, file.toString());
        assertEquals(List.of(), settings.problems());
        file.addProperty("format", format);
        return List.of(upgraded, read(settings, folder, file.toString()));
    }

    /** One of the jar's texts: settings/<name>.json. */
    public static String shipped(String name) throws IOException {
        try (InputStream in = SettingsText.class.getResourceAsStream("/assets/shaderscompanion/settings/" + name + ".json")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /** Every field of a value, those of records and lists in it too. */
    public static String of(Object value) {
        if (value == null || value instanceof Number || value instanceof String || value instanceof Boolean) {
            return String.valueOf(value);
        }
        StringJoiner all = new StringJoiner(", ", value.getClass().getSimpleName() + "{", "}");
        if (value instanceof List<?> list) {
            all = new StringJoiner(", ", "[", "]");
            for (Object each : list) {
                all.add(of(each));
            }
            return all.toString();
        }
        if (value.getClass().isArray()) {
            for (int i = 0; i < Array.getLength(value); i++) {
                all.add(of(Array.get(value, i)));
            }
            return all.toString();
        }
        for (Field field : value.getClass().getDeclaredFields()) {
            // (A tag's key says no more than its id)
            if (!Modifier.isStatic(field.getModifiers()) && !field.getName().equals("key")) {
                try {
                    field.setAccessible(true);
                    all.add(field.getName() + "=" + of(field.get(value)));
                } catch (IllegalAccessException e) {
                    throw new AssertionError(e);
                }
            }
        }
        return all.toString();
    }
}
