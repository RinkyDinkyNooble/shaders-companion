package com.rinkynooble.shaderscompanion.client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.platform.Platform;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;

/**
 * The fog's settings per dimension, from {@code config/shaderscompanion-fog.json}, beside the clouds' file and read as it
 * is ({@link CloudConfig}): written with the defaults when missing, read again by {@code /shaderscompanion fog reload} and
 * when it changes; a bad entry is reported and keeps its default. Dimensions without a profile keep the pack's own fog.
 */
final class FogConfig {
    static final String FILE = "shaderscompanion-fog.json";
    private static final int FORMAT = 1;
    private static final List<String> KNOWN = List.of("density", "height", "times", "rain", "afterRain", "wind", "color", "lampGlow", "moisture", "biomes");

    /** A biome rule: which biomes ({@link CloudConfig.Rule#matches}) and how moist they count, 0 to 1. */
    record Rule(CloudConfig.Rule match, float moisture) {
    }

    /** One dimension's fog. Immutable once read. */
    static final class Profile {
        float density = 1.0F;
        float height = 1.0F;
        /** How much of its fog a place has by the time of day. */
        float dawn = 1.0F;
        float noon = 0.08F;
        float dusk = 0.35F;
        float night = 0.6F;
        /** The least while it rains, and just after. */
        float rain = 0.55F;
        float afterRain = 0.6F;
        float windHeading = 60.0F;
        float windSpeed = 0.8F;
        /** Linear scatter tint. */
        float[] color = {1.0F, 1.0F, 1.0F};
        float lampGlow = 1.0F;
        /** How moist places without a known biome count. */
        float moisture = 0.5F;
        List<Rule> rules = List.of();

        double windX() {
            return Math.sin(Math.toRadians(this.windHeading)) * this.windSpeed;
        }

        double windZ() {
            return -Math.cos(Math.toRadians(this.windHeading)) * this.windSpeed;
        }

        /** A biome's moisture: the first rule that matches it, else its rainfall (none where it never rains or snows). */
        float moistureOf(Holder<Biome> biome) {
            for (Rule rule : this.rules) {
                if (rule.match.matches(biome)) {
                    return rule.moisture;
                }
            }
            Biome.ClimateSettings climate = biome.value().getModifiedClimateSettings();
            return climate.hasPrecipitation() ? Math.max(0.0F, Math.min(1.0F, climate.downfall())) : 0.0F;
        }
    }

    private static Map<String, Profile> profiles = Map.of();
    private static List<String> problems = List.of();
    private static long loadedModified = Long.MIN_VALUE;
    private static int version;

    private FogConfig() {
    }

    private static Path path() {
        return Platform.INSTANCE.configDir().resolve(FILE);
    }

    static Profile profile(String dimension) {
        return profiles.get(dimension);
    }

    static Map<String, Profile> profiles() {
        return profiles;
    }

    static List<String> problems() {
        return problems;
    }

    static int version() {
        return version;
    }

    static boolean changedOnDisk() {
        try {
            Path file = path();
            return (Files.isRegularFile(file) ? Files.getLastModifiedTime(file).toMillis() : Long.MIN_VALUE) != loadedModified;
        } catch (IOException e) {
            return false;
        }
    }

    /** Reads the file (writing the defaults first when there is none); returns a line for the chat and the log. */
    static String load() {
        List<String> found = new ArrayList<>();
        Map<String, Profile> read = new LinkedHashMap<>();
        Path file = path();
        try {
            if (!Files.isRegularFile(file)) {
                Files.createDirectories(file.getParent());
                Files.writeString(file, defaultsText(), StandardCharsets.UTF_8);
                ShadersCompanion.LOGGER.info("Shaders Companion fog: wrote {} with the defaults", file);
            }
            loadedModified = Files.getLastModifiedTime(file).toMillis();
            JsonElement root;
            try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                root = JsonParser.parseReader(reader);
            }
            if (!root.isJsonObject()) {
                throw new JsonParseException("it isn't a JSON object");
            }
            JsonObject dimensions = CloudConfig.object(root.getAsJsonObject(), "dimensions", FILE, found);
            if (dimensions == null) {
                found.add(FILE + ": no \"dimensions\" object: no dimension has world-space fog");
            } else {
                for (Map.Entry<String, JsonElement> entry : dimensions.entrySet()) {
                    if (entry.getKey().startsWith("_")) {
                        continue;
                    }
                    if (!entry.getValue().isJsonObject()) {
                        found.add(FILE + ": " + entry.getKey() + " isn't an object; left out");
                        continue;
                    }
                    read.put(entry.getKey(), profile(FILE + ": " + entry.getKey(), entry.getValue().getAsJsonObject(), found));
                }
            }
        } catch (Exception e) {
            found.add(FILE + " can't be read: " + e.getMessage() + (profiles.isEmpty() ? "" : " (the profiles read before are kept until it can)"));
            read.putAll(profiles);
        }
        profiles = Collections.unmodifiableMap(read);
        problems = List.copyOf(found);
        version++;
        for (String problem : found) {
            ShadersCompanion.LOGGER.warn("Shaders Companion fog: {}", problem);
        }
        String line = String.format("Fog: read %s: %d dimension profiles (%s)%s", FILE, read.size(), String.join(", ", read.keySet()),
                found.isEmpty() ? "" : ", " + found.size() + " problems (see the log)");
        ShadersCompanion.LOGGER.info("Shaders Companion {}", line);
        return line;
    }

    private static Profile profile(String where, JsonObject json, List<String> found) {
        Profile p = new Profile();
        p.density = CloudConfig.number(json, "density", p.density, 0, 8, where, found);
        p.height = CloudConfig.number(json, "height", p.height, 0.1F, 8, where, found);
        JsonObject times = CloudConfig.object(json, "times", where, found);
        if (times != null) {
            p.dawn = CloudConfig.number(times, "dawn", p.dawn, 0, 1, where + " times", found);
            p.noon = CloudConfig.number(times, "noon", p.noon, 0, 1, where + " times", found);
            p.dusk = CloudConfig.number(times, "dusk", p.dusk, 0, 1, where + " times", found);
            p.night = CloudConfig.number(times, "night", p.night, 0, 1, where + " times", found);
        }
        p.rain = CloudConfig.number(json, "rain", p.rain, 0, 1, where, found);
        p.afterRain = CloudConfig.number(json, "afterRain", p.afterRain, 0, 1, where, found);
        JsonObject wind = CloudConfig.object(json, "wind", where, found);
        if (wind != null) {
            p.windHeading = CloudConfig.number(wind, "heading", p.windHeading, -360, 360, where + " wind", found);
            p.windSpeed = CloudConfig.number(wind, "speed", p.windSpeed, 0, 50, where + " wind", found);
        }
        if (json.has("color")) {
            float[] color = CloudConfig.color(json.get("color"), where + " color", found);
            p.color = color == null ? p.color : color;
        }
        p.lampGlow = CloudConfig.number(json, "lampGlow", p.lampGlow, 0, 8, where, found);
        p.moisture = CloudConfig.number(json, "moisture", p.moisture, 0, 1, where, found);
        p.rules = rules(json, where, found);
        for (String key : json.keySet()) {
            if (!key.startsWith("_") && !KNOWN.contains(key)) {
                found.add(where + ": unknown key " + key + " (ignored)");
            }
        }
        return p;
    }

    private static List<Rule> rules(JsonObject json, String where, List<String> found) {
        if (!json.has("biomes")) {
            return List.of();
        }
        if (!json.get("biomes").isJsonArray()) {
            found.add(where + ": biomes must be a list of rules");
            return List.of();
        }
        List<Rule> rules = new ArrayList<>();
        int index = 0;
        for (JsonElement element : json.getAsJsonArray("biomes")) {
            index++;
            String at = where + " biome rule " + index;
            if (!element.isJsonObject()) {
                found.add(at + " isn't an object; left out");
                continue;
            }
            CloudConfig.Rule match = CloudConfig.match(element.getAsJsonObject(), at, found);
            float moisture = CloudConfig.number(element.getAsJsonObject(), "moisture", Float.NaN, 0, 1, at, found);
            if (Float.isNaN(moisture)) {
                found.add(at + ": no moisture; left out");
            } else if (match != null) {
                rules.add(new Rule(match, moisture));
            }
        }
        return List.copyOf(rules);
    }

    private static String defaultsText() {
        JsonObject root = new JsonObject();
        root.addProperty("format", FORMAT);
        JsonArray help = new JsonArray();
        for (String line : new String[]{
                "World-space fog per dimension, for a shader pack that reads it (ABZA Shader's World-Space Fog Engine). /shaderscompanion fog reload reads this file again (it is also read again when it changes). Dimensions not listed keep the pack's own fog.",
                "density: multiplies how thick the fog is (0: none from the mod; the pack's own planet fog still takes its light from where it lies). height: how high it reaches above the ground it lies on (2 is twice as high). Valleys, lakes and rivers collect fog, ridges stand out of it, dry biomes have none; rooms and deep caves stay clear.",
                "times: how much of its fog a place has at dawn, noon, dusk and night, 0 to 1, with smooth changes in between. rain, afterRain: the least while it rains, and just after it stopped (thinning out over a few minutes).",
                "wind: heading in degrees the fog drifts toward (0 north, 90 east, 180 south, 270 west) and speed in blocks a second; clocked by the world's time, so every player sees the same fog.",
                "color: the fog's tint. lampGlow: how strongly lamps light the fog around them.",
                "moisture: how moist places without a known biome count, 0 to 1. biomes: rules, first match wins: match lists biome ids, #tags and namespace:* (every biome of a mod), moisture sets how foggy they get. A biome without a rule takes its rainfall."}) {
            help.add(line);
        }
        root.add("_help", help);
        JsonObject dimensions = new JsonObject();
        dimensions.add("minecraft:overworld", defaults(new Profile(), 60.0F));
        // Eden's mist lies all day
        Profile eden = new Profile();
        eden.density = 1.4F;
        eden.noon = 0.45F;
        eden.dusk = 0.7F;
        eden.night = 0.8F;
        eden.moisture = 0.8F;
        dimensions.add("abza:eden", defaults(eden, 200.0F));
        // Planets with a fog of their own in the pack: none from the mod, but the light their caves are fogged by
        for (String planet : new String[]{"abza:interloper", "abza:cinder", "abza:umbra"}) {
            Profile own = new Profile();
            own.density = 0.0F;
            dimensions.add(planet, defaults(own, 60.0F));
        }
        root.add("dimensions", dimensions);
        Gson gson = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
        return gson.toJson(root) + "\n";
    }

    private static JsonObject defaults(Profile p, float heading) {
        JsonObject json = new JsonObject();
        json.addProperty("density", p.density);
        json.addProperty("height", p.height);
        JsonObject times = new JsonObject();
        times.addProperty("dawn", p.dawn);
        times.addProperty("noon", p.noon);
        times.addProperty("dusk", p.dusk);
        times.addProperty("night", p.night);
        json.add("times", times);
        json.addProperty("rain", p.rain);
        json.addProperty("afterRain", p.afterRain);
        JsonObject wind = new JsonObject();
        wind.addProperty("heading", heading);
        wind.addProperty("speed", p.windSpeed);
        json.add("wind", wind);
        json.addProperty("color", "#FFFFFF");
        json.addProperty("lampGlow", p.lampGlow);
        json.addProperty("moisture", p.moisture);
        json.add("biomes", new JsonArray());
        return json;
    }
}
