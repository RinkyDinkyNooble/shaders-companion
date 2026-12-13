package com.rinkynooble.shaderscompanion.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.util.Collections;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Settings files of 4.1.0's test builds: written with every setting in them and read alone, so a dimension that wasn't
 * listed had none and a setting that was missing had the overworld's value. They are turned into what they change,
 * measured against the file those builds wrote ({@code settings/<name>-old.json}): a value that equals the one written
 * then was never chosen by the player.
 */
final class OldSettings {
    private static final String DIMENSIONS = "dimensions";
    private static final String OVERWORLD = "minecraft:overworld";
    /** Groups no longer than this stay on one line. */
    private static final int LINE = 400;
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    private OldSettings() {
    }

    /** What an old file changes, as the content of a new one (without its format). */
    static JsonObject changes(JsonObject had, JsonObject shipped) {
        JsonObject changes = new JsonObject();
        JsonObject hadDimensions = new JsonObject();
        for (Map.Entry<String, JsonElement> entry : group(had, DIMENSIONS).entrySet()) {
            boolean id = !entry.getKey().startsWith("_") && !entry.getKey().contains(":");
            hadDimensions.add((id ? "minecraft:" : "") + entry.getKey(), entry.getValue());
        }
        JsonObject shippedDimensions = group(shipped, DIMENSIONS);
        JsonObject common = shippedDimensions.getAsJsonObject(OVERWORLD).deepCopy();
        common.add("biomes", new JsonArray());
        JsonObject dimensions = new JsonObject();
        for (String name : hadDimensions.keySet()) {
            JsonElement was = shippedDimensions.get(name);
            if (hadDimensions.get(name).isJsonObject()) {
                JsonObject own = without(over(common, hadDimensions.getAsJsonObject(name)), was == null ? common : over(common, was.getAsJsonObject()));
                if (was == null || own.size() > 0) {
                    dimensions.add(name, own);
                }
            } else {
                dimensions.add(name, hadDimensions.get(name));
            }
        }
        for (String name : shippedDimensions.keySet()) {
            if (!hadDimensions.has(name)) {
                dimensions.addProperty(name, false);
            }
        }
        JsonObject rest = without(had, shipped);
        rest.remove("format");
        rest.remove("_help");
        rest.remove(DIMENSIONS);
        rest.entrySet().forEach(entry -> changes.add(entry.getKey(), entry.getValue()));
        changes.add(DIMENSIONS, dimensions);
        return changes;
    }

    private static JsonObject group(JsonObject json, String name) {
        return json.has(name) && json.get(name).isJsonObject() ? json.getAsJsonObject(name) : new JsonObject();
    }

    /** One group over another: a value in both is the upper one's, groups within them likewise. */
    private static JsonObject over(JsonObject lower, JsonObject upper) {
        JsonObject result = lower.deepCopy();
        for (Map.Entry<String, JsonElement> entry : upper.entrySet()) {
            JsonElement below = result.get(entry.getKey());
            boolean groups = below != null && below.isJsonObject() && entry.getValue().isJsonObject();
            result.add(entry.getKey(), groups ? over(below.getAsJsonObject(), entry.getValue().getAsJsonObject()) : entry.getValue());
        }
        return result;
    }

    /** What of a group isn't the same in another; of a list that holds the other's whole list, "built-in" in its place. */
    private static JsonObject without(JsonObject json, JsonObject same) {
        JsonObject result = new JsonObject();
        for (Map.Entry<String, JsonElement> entry : json.entrySet()) {
            JsonElement value = entry.getValue();
            JsonElement other = same.get(entry.getKey());
            if (value.equals(other)) {
                continue;
            }
            if (value.isJsonObject() && other != null && other.isJsonObject()) {
                value = without(value.getAsJsonObject(), other.getAsJsonObject());
                if (value.getAsJsonObject().size() == 0) {
                    continue;
                }
            } else if (value.isJsonArray() && other != null && other.isJsonArray() && other.getAsJsonArray().size() > 0) {
                int at = Collections.indexOfSubList(value.getAsJsonArray().asList(), other.getAsJsonArray().asList());
                if (at >= 0) {
                    JsonArray list = new JsonArray();
                    for (int i = 0; i < value.getAsJsonArray().size(); i++) {
                        if (i == at) {
                            list.add(new JsonPrimitive(JsonEntry.BUILT_IN));
                        }
                        if (i < at || i >= at + other.getAsJsonArray().size()) {
                            list.add(value.getAsJsonArray().get(i));
                        }
                    }
                    value = list;
                }
            }
            result.add(entry.getKey(), value);
        }
        return result;
    }

    /** JSON for people: short groups and lists on one line, longer ones a line an entry. */
    static String text(JsonElement json) {
        return text(json, "");
    }

    private static String text(JsonElement json, String indent) {
        boolean group = json.isJsonObject();
        if (!group && !json.isJsonArray()) {
            return GSON.toJson(json);
        }
        if ((group ? json.getAsJsonObject().size() : json.getAsJsonArray().size()) == 0) {
            return group ? "{ }" : "[]";
        }
        String inner = indent + "  ";
        String line = group
                ? json.getAsJsonObject().entrySet().stream().map(e -> name(e) + text(e.getValue(), inner)).collect(Collectors.joining(", ", "{ ", " }"))
                : json.getAsJsonArray().asList().stream().map(e -> text(e, inner)).collect(Collectors.joining(", ", "[", "]"));
        if (!indent.isEmpty() && indent.length() + line.length() <= LINE && !line.contains("\n")) {
            return line;
        }
        String between = ",\n" + inner;
        return group
                ? json.getAsJsonObject().entrySet().stream().map(e -> name(e) + text(e.getValue(), inner)).collect(Collectors.joining(between, "{\n" + inner, "\n" + indent + "}"))
                : json.getAsJsonArray().asList().stream().map(e -> text(e, inner)).collect(Collectors.joining(between, "[\n" + inner, "\n" + indent + "]"));
    }

    private static String name(Map.Entry<String, JsonElement> entry) {
        return GSON.toJson(entry.getKey()) + ": ";
    }
}
