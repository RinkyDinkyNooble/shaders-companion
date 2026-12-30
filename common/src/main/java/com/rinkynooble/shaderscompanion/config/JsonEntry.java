package com.rinkynooble.shaderscompanion.config;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Function;

/**
 * A group of settings out of a JSON file ({@link JsonSettings}) while it is read. Each setting is asked for by its name
 * with what it has when the group doesn't say: a missing one keeps that, a wrong one too and is reported with its place,
 * a number out of its range takes the nearest end of it and is reported. Names nobody asked for are reported by
 * {@link #reportUnknown}; those starting with an underscore are the player's notes.
 * <p>
 * {@link #strict} reads a file that counts whole or not at all: the reports then don't say what is used instead.
 */
public final class JsonEntry {
    /** In a list: the built-in entries go here. */
    static final String BUILT_IN = "built-in";

    private final JsonObject json;
    /** The group's place in the file, "" for the whole file. */
    private final String where;
    private final List<String> problems;
    private final boolean strict;
    private final Set<String> asked = new HashSet<>();
    private final List<JsonEntry> parts = new ArrayList<>();

    JsonEntry(JsonObject json, String where, List<String> problems) {
        this(json, where, problems, false);
    }

    private JsonEntry(JsonObject json, String where, List<String> problems, boolean strict) {
        this.json = json;
        this.where = where;
        this.problems = problems;
        this.strict = strict;
    }

    /** The content of a file whose reader takes it only without a mistake; what is wrong with it is added to the problems. */
    public static JsonEntry strict(String text, List<String> problems) {
        JsonObject json = new JsonObject();
        try {
            json = JsonSettings.parse(text);
        } catch (RuntimeException e) {
            problems.add("it can't be read: " + JsonSettings.reason(e));
        }
        return new JsonEntry(json, "", problems, true);
    }

    /** What a report ends with: what is used in place of something wrong. */
    private String used(String what) {
        return this.strict ? "" : what;
    }

    /** Reports what is wrong with this group. */
    public void problem(String what) {
        this.problems.add(this.where.isEmpty() ? what : this.where + ": " + what);
    }

    /** Whether the group says anything about a setting. */
    public boolean has(String name) {
        return this.ask(name) != null;
    }

    /** Whether a setting is a group of settings. */
    public boolean isGroup(String name) {
        return this.ask(name) instanceof JsonObject;
    }

    /** Every name in this group but the player's notes, for a group whose names aren't the mod's. */
    public List<String> names() {
        return this.json.keySet().stream().filter(name -> !name.startsWith("_")).toList();
    }

    public float number(String name, float otherwise, float min, float max) {
        JsonElement element = this.ask(name);
        if (element == null) {
            return otherwise;
        }
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber() || !Float.isFinite(element.getAsFloat())) {
            this.problem(name + " must be a number" + this.used(keeps(otherwise)));
            return otherwise;
        }
        float value = element.getAsFloat();
        if (value < min || value > max) {
            float nearest = Math.max(min, Math.min(max, value));
            this.problem(name + " " + value + " is outside " + min + " to " + max + this.used(" (" + nearest + " used)"));
            return nearest;
        }
        return value;
    }

    private static String keeps(float value) {
        return Float.isNaN(value) ? "; left out" : " (" + value + " used)";
    }

    public boolean flag(String name, boolean otherwise) {
        JsonElement element = this.ask(name);
        if (element == null) {
            return otherwise;
        }
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isBoolean()) {
            this.problem(name + " must be true or false" + this.used(" (" + otherwise + " used)"));
            return otherwise;
        }
        return element.getAsBoolean();
    }

    public String text(String name, String otherwise) {
        JsonElement element = this.ask(name);
        if (element == null) {
            return otherwise;
        }
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
            this.problem(name + " must be a text in quotes");
            return otherwise;
        }
        return element.getAsString().trim();
    }

    /** A colour written as "#RRGGBB" (sRGB), as linear red, green and blue. */
    public float[] color(String name, float[] otherwise) {
        String text = this.text(name, null);
        if (text == null) {
            return otherwise;
        }
        if (!text.matches("#?[0-9a-fA-F]{6}")) {
            this.problem(name + " " + text + " isn't a colour like \"#FFFFFF\"");
            return otherwise;
        }
        return linear(Integer.parseInt(text.substring(text.length() - 6), 16));
    }

    /** A colour 0xRRGGBB (sRGB) as linear red, green and blue. */
    public static float[] linear(int rgb) {
        return new float[]{linear((rgb >> 16 & 255) / 255.0F), linear((rgb >> 8 & 255) / 255.0F), linear((rgb & 255) / 255.0F)};
    }

    private static float linear(float srgb) {
        return srgb <= 0.04045F ? srgb / 12.92F : (float) Math.pow((srgb + 0.055F) / 1.055F, 2.4F);
    }

    /** A setting that is one text or a list of them; null when it is missing. */
    public List<String> texts(String name) {
        JsonElement element = this.ask(name);
        if (element == null) {
            return null;
        }
        List<String> texts = new ArrayList<>();
        for (JsonElement each : element.isJsonArray() ? element.getAsJsonArray() : List.of(element)) {
            if (each.isJsonPrimitive()) {
                texts.add(each.getAsString().trim());
            } else if (!each.isJsonNull()) {
                this.problem(name + " holds " + each + ", which isn't a text in quotes");
            }
        }
        return texts;
    }

    /** A setting of one number or a list of {@code count} of them, each within the range; a single one counts for all. */
    public float[] numbers(String name, float[] otherwise, float min, float max) {
        JsonElement element = this.ask(name);
        if (element == null) {
            return otherwise;
        }
        int count = otherwise.length;
        float[] values = new float[count];
        boolean good = !element.isJsonArray() || element.getAsJsonArray().size() == count;
        for (int i = 0; i < count && good; i++) {
            JsonElement each = element.isJsonArray() ? element.getAsJsonArray().get(i) : element;
            good = each.isJsonPrimitive() && each.getAsJsonPrimitive().isNumber() && Float.isFinite(each.getAsFloat());
            values[i] = good ? Math.max(min, Math.min(max, each.getAsFloat())) : 0.0F;
        }
        if (!good) {
            this.problem(name + " must be a number or a list of " + count + " numbers");
            return otherwise;
        }
        return values;
    }

    /** A group within this one; an empty one when it is missing. */
    public JsonEntry group(String name) {
        JsonElement element = this.ask(name);
        if (element != null && !element.isJsonObject()) {
            this.problem(name + " must be a group of settings in { }");
        }
        return this.part(element != null && element.isJsonObject() ? element.getAsJsonObject() : new JsonObject(), name);
    }

    /** Every group within this one, by name. A name that has {@code false} is given with null, where that means something. */
    public void groups(boolean orFalse, BiConsumer<String, JsonEntry> each) {
        for (String name : this.json.keySet()) {
            if (name.startsWith("_")) {
                continue;
            }
            JsonElement element = this.ask(name);
            if (element.isJsonObject()) {
                each.accept(name, this.part(element.getAsJsonObject(), name));
            } else if (orFalse && element.isJsonPrimitive() && element.getAsJsonPrimitive().isBoolean() && !element.getAsBoolean()) {
                each.accept(name, null);
            } else {
                this.problem(name + " must be a group of settings in { }" + (orFalse ? ", or false" : "") + "; left out");
            }
        }
    }

    /**
     * A list of groups, each read by {@code reader} (null for one to leave out) and called {@code called} and its place in
     * the list in what is reported. A missing list is the built-in one; in a list, "built-in" stands for the built-in
     * entries.
     */
    public <T> List<T> list(String name, String called, List<T> builtIn, Function<JsonEntry, T> reader) {
        JsonElement element = this.ask(name);
        if (element == null) {
            return builtIn;
        }
        if (!element.isJsonArray()) {
            this.problem(name + " must be a list in [ ]");
            return builtIn;
        }
        List<T> read = new ArrayList<>();
        int place = 0;
        for (JsonElement each : element.getAsJsonArray()) {
            place++;
            if (each.isJsonObject()) {
                T value = reader.apply(this.part(each.getAsJsonObject(), called + " " + place));
                if (value != null) {
                    read.add(value);
                }
            } else if (each.isJsonPrimitive() && each.getAsString().equals(BUILT_IN)) {
                read.addAll(builtIn);
            } else if (!each.isJsonNull()) {
                // (A comma after the last entry reads as a null)
                this.problem(called + " " + place + " must be a group of settings in { }" + this.used("; left out"));
            }
        }
        return List.copyOf(read);
    }

    /** Reports the names in this group and in those read from it that aren't settings. */
    public void reportUnknown() {
        for (String name : this.json.keySet()) {
            if (!name.startsWith("_") && !this.asked.contains(name)) {
                this.problem("there is no setting " + name + " here (ignored)");
            }
        }
        this.parts.forEach(JsonEntry::reportUnknown);
    }

    private JsonElement ask(String name) {
        this.asked.add(name);
        return this.json.get(name);
    }

    private JsonEntry part(JsonObject json, String name) {
        JsonEntry part = new JsonEntry(json, this.where.isEmpty() ? name : this.where + " " + name, this.problems, this.strict);
        this.parts.add(part);
        return part;
    }
}
