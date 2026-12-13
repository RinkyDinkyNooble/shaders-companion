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
import java.util.Locale;
import java.util.Map;
import net.minecraft.ResourceLocationException;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.biome.Biome;

/**
 * The clouds' settings per dimension, from {@code config/shaderscompanion-clouds.json} (research/clouds/DESIGN.md,
 * "Configuration"): written with the defaults when it is missing, read again by {@code /shaderscompanion clouds reload}
 * and when the file changes. Each bad entry is reported and skipped (a bad value keeps its default, a bad biome rule or
 * dimension is left out), so one mistake never loses the whole file; a file that can't be parsed at all keeps the
 * profiles read before. Dimensions without a profile are left to the shader pack.
 */
final class CloudConfig {
    static final String FILE = "shaderscompanion-clouds.json";
    static final int FORMAT = 1;

    /** A climate: coverage 0..1, type 0 (stratus) .. 1 (cumulonimbus), density multiplier 0..2, storm darkness 0..1. */
    record Climate(float coverage, float type, float density, float storm) {
    }

    /**
     * A biome rule: the biomes it matches (ids, {@code #tags} and {@code namespace:*}) and what it sets; NaN (or a null
     * colour) leaves that value to the biome's own climate.
     */
    record Rule(List<ResourceLocation> ids, List<String> namespaces, List<TagKey<Biome>> tags, float coverage, float type, float density, float storm,
                float[] color) {
        boolean matches(Holder<Biome> biome) {
            ResourceLocation id = biome.unwrapKey().map(ResourceKey::location).orElse(null);
            if (id != null) {
                if (this.ids.contains(id) || this.namespaces.contains(id.getNamespace())) {
                    return true;
                }
            }
            for (TagKey<Biome> tag : this.tags) {
                if (biome.is(tag)) {
                    return true;
                }
            }
            return false;
        }
    }

    /** One dimension's clouds. Immutable once read. */
    static final class Profile {
        String dimension;
        float base = 200.0F;
        float top = 520.0F;
        float coverage = 0.0F;
        float density = 1.0F;
        float size = 2.0F;
        float detail = 1.0F;
        float windHeading = 60.0F;
        float windSpeed = 4.0F;
        /** Linear scatter tint. */
        float[] color = {1.0F, 1.0F, 1.0F};
        float ambient = 1.0F;
        float phaseForward = 0.8F;
        float phaseBack = -0.3F;
        float phaseBlend = 0.5F;
        float powder = 1.0F;
        float blend = 384.0F;
        float heal = 40.0F;
        boolean interact = true;
        /** The climate of columns without biome information (multiplayer away from loaded chunks). */
        Climate fallback = new Climate(0.35F, 0.5F, 1.0F, 0.0F);
        List<Rule> rules = List.of();

        /** Wind velocity toward the heading (0 north (-Z), 90 east (+X)), blocks a second. */
        double windX() {
            return Math.sin(Math.toRadians(this.windHeading)) * this.windSpeed;
        }

        double windZ() {
            return -Math.cos(Math.toRadians(this.windHeading)) * this.windSpeed;
        }

        String describe() {
            return String.format(Locale.ROOT, "%s (layer %.0f to %.0f, wind %.1f blocks a second toward %.0f, %d biome rules)", this.dimension, this.base, this.top,
                    this.windSpeed, this.windHeading, this.rules.size());
        }
    }

    private static Map<String, Profile> profiles = Map.of();
    private static List<String> problems = List.of();
    private static long loadedModified = Long.MIN_VALUE;
    /** Goes up with every read, so the map and the wakes start over. */
    private static int version;

    private CloudConfig() {
    }

    static Path path() {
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

    /** True when the file changed since it was read (checked now and then from the client tick). */
    static boolean changedOnDisk() {
        try {
            Path file = path();
            long modified = Files.isRegularFile(file) ? Files.getLastModifiedTime(file).toMillis() : Long.MIN_VALUE;
            return modified != loadedModified;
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
                ShadersCompanion.LOGGER.info("Shaders Companion clouds: wrote {} with the defaults", file);
            }
            loadedModified = Files.getLastModifiedTime(file).toMillis();
            JsonElement rootElement;
            try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                rootElement = JsonParser.parseReader(reader);
            }
            if (!rootElement.isJsonObject()) {
                // An empty file is one (an editor saving it, say): as one that can't be parsed
                throw new JsonParseException("it isn't a JSON object");
            } else {
                JsonObject root = rootElement.getAsJsonObject();
                JsonElement format = root.get("format");
                if (format != null && (!format.isJsonPrimitive() || !format.getAsJsonPrimitive().isNumber() || format.getAsInt() != FORMAT)) {
                    found.add(FILE + ": format " + format + " isn't " + FORMAT + "; read as format " + FORMAT);
                }
                JsonElement dimensions = root.get("dimensions");
                if (dimensions == null || !dimensions.isJsonObject()) {
                    found.add(FILE + ": no \"dimensions\" object: no dimension has companion clouds");
                } else {
                    for (Map.Entry<String, JsonElement> entry : dimensions.getAsJsonObject().entrySet()) {
                        String name = entry.getKey();
                        if (name.startsWith("_")) {
                            continue;
                        }
                        try {
                            new ResourceLocation(name);
                        } catch (ResourceLocationException e) {
                            found.add(FILE + ": " + name + " isn't a dimension id; left out");
                            continue;
                        }
                        if (!entry.getValue().isJsonObject()) {
                            found.add(FILE + ": " + name + " isn't an object; left out");
                            continue;
                        }
                        try {
                            read.put(name, profile(name, entry.getValue().getAsJsonObject(), found));
                        } catch (RuntimeException e) {
                            found.add(FILE + ": " + name + " can't be read (" + e.getMessage() + "); left out");
                        }
                    }
                }
            }
        } catch (Exception e) {
            if (!profiles.isEmpty()) {
                // A half-saved edit, say: the profiles read before stay until the file reads again
                found.add(FILE + " can't be read: " + e.getMessage() + " (the profiles read before are kept until it can)");
                read.putAll(profiles);
            } else {
                found.add(FILE + " can't be read: " + e.getMessage() + " (no dimension has companion clouds until it can)");
            }
        }
        profiles = Collections.unmodifiableMap(read);
        problems = List.copyOf(found);
        version++;
        for (String problem : found) {
            ShadersCompanion.LOGGER.warn("Shaders Companion clouds: {}", problem);
        }
        String line = String.format("Clouds: read %s: %d dimension profiles (%s)%s", FILE, read.size(), String.join(", ", read.keySet()),
                found.isEmpty() ? "" : ", " + found.size() + " problems (see the log)");
        ShadersCompanion.LOGGER.info("Shaders Companion {}", line);
        return line;
    }

    /** Says in the log which biome ids, tags and namespaces of a profile's rules this world doesn't have (a typo, a mod not installed). */
    static void reportUnknownBiomes(Profile profile, RegistryAccess registries) {
        Registry<Biome> biomes = registries.registryOrThrow(Registries.BIOME);
        List<String> unknown = new ArrayList<>();
        for (Rule rule : profile.rules) {
            rule.ids().stream().filter(id -> !biomes.containsKey(id)).forEach(id -> unknown.add(id.toString()));
            rule.tags().stream().filter(tag -> biomes.getTag(tag).isEmpty()).forEach(tag -> unknown.add("#" + tag.location()));
            rule.namespaces().stream().filter(name -> biomes.keySet().stream().noneMatch(id -> id.getNamespace().equals(name))).forEach(name -> unknown.add(name + ":*"));
        }
        if (!unknown.isEmpty()) {
            ShadersCompanion.LOGGER.info("Shaders Companion clouds: {} in the biome rules of {} match nothing in this world: {}{}", unknown.size(), profile.dimension,
                    String.join(", ", unknown.subList(0, Math.min(unknown.size(), 20))), unknown.size() > 20 ? " and more" : "");
        }
    }

    private static Profile profile(String dimension, JsonObject json, List<String> found) {
        Profile p = new Profile();
        p.dimension = dimension;
        String where = FILE + ": " + dimension;
        p.base = number(json, "base", p.base, -2048, 4096, where, found);
        p.top = number(json, "top", p.top, -2048, 4096, where, found);
        if (p.top <= p.base) {
            found.add(where + ": top (" + p.top + ") must be above base (" + p.base + "); top set to base + 64");
            p.top = p.base + 64.0F;
        }
        p.coverage = number(json, "coverage", p.coverage, -1, 1, where, found);
        p.density = number(json, "density", p.density, 0, 8, where, found);
        p.size = number(json, "size", p.size, 0.125F, 8, where, found);
        p.detail = number(json, "detail", p.detail, 0, 4, where, found);
        JsonObject wind = object(json, "wind", where, found);
        if (wind != null) {
            p.windHeading = number(wind, "heading", p.windHeading, -360, 360, where + " wind", found);
            p.windSpeed = number(wind, "speed", p.windSpeed, 0, 200, where + " wind", found);
        }
        if (json.has("color")) {
            float[] color = color(json.get("color"), where + " color", found);
            if (color != null) {
                p.color = color;
            }
        }
        p.ambient = number(json, "ambient", p.ambient, 0, 4, where, found);
        JsonObject phase = object(json, "phase", where, found);
        if (phase != null) {
            p.phaseForward = number(phase, "forward", p.phaseForward, -0.99F, 0.99F, where + " phase", found);
            p.phaseBack = number(phase, "back", p.phaseBack, -0.99F, 0.99F, where + " phase", found);
            p.phaseBlend = number(phase, "blend", p.phaseBlend, 0, 1, where + " phase", found);
        }
        p.powder = number(json, "powder", p.powder, 0, 4, where, found);
        p.blend = number(json, "blend", p.blend, 0, 2048, where, found);
        p.heal = number(json, "heal", p.heal, 1, 3600, where, found);
        if (json.has("interact")) {
            JsonElement interact = json.get("interact");
            if (interact.isJsonPrimitive() && interact.getAsJsonPrimitive().isBoolean()) {
                p.interact = interact.getAsBoolean();
            } else {
                found.add(where + ": interact must be true or false");
            }
        }
        JsonObject fallback = object(json, "default", where, found);
        if (fallback != null) {
            String at = where + " default";
            p.fallback = new Climate(number(fallback, "coverage", p.fallback.coverage(), 0, 1, at, found), number(fallback, "type", p.fallback.type(), 0, 1, at, found),
                    number(fallback, "density", p.fallback.density(), 0, 2, at, found), number(fallback, "storm", p.fallback.storm(), 0, 1, at, found));
        }
        List<Rule> rules = new ArrayList<>();
        if (json.has("biomes")) {
            if (!json.get("biomes").isJsonArray()) {
                found.add(where + ": biomes must be a list of rules");
            } else {
                int index = 0;
                for (JsonElement element : json.getAsJsonArray("biomes")) {
                    index++;
                    String at = where + " biome rule " + index;
                    if (!element.isJsonObject()) {
                        found.add(at + " isn't an object; left out");
                        continue;
                    }
                    Rule rule = rule(element.getAsJsonObject(), at, found);
                    if (rule != null) {
                        rules.add(rule);
                    }
                }
            }
        }
        p.rules = List.copyOf(rules);
        for (String key : json.keySet()) {
            if (!key.startsWith("_") && !KNOWN.contains(key)) {
                found.add(where + ": unknown key " + key + " (ignored)");
            }
        }
        return p;
    }

    private static final List<String> KNOWN = List.of("base", "top", "coverage", "density", "size", "detail", "wind", "color", "ambient", "phase", "powder", "blend",
            "heal", "interact", "default", "biomes");

    /** A rule's match list (biome ids, #tags and namespace:*) as a rule that sets nothing; null (reported) when it has none. */
    static Rule match(JsonObject json, String where, List<String> found) {
        JsonElement match = json.get("match");
        List<String> targets = new ArrayList<>();
        if (match == null) {
            found.add(where + ": no \"match\" list; left out");
            return null;
        }
        if (match.isJsonPrimitive()) {
            targets.add(match.getAsString());
        } else if (match.isJsonArray()) {
            for (JsonElement target : match.getAsJsonArray()) {
                if (target.isJsonPrimitive()) {
                    targets.add(target.getAsString());
                } else {
                    found.add(where + ": " + target + " in match isn't a string");
                }
            }
        } else {
            found.add(where + ": match must be a list of biome ids, #tags and namespace:*; left out");
            return null;
        }
        List<ResourceLocation> ids = new ArrayList<>();
        List<String> namespaces = new ArrayList<>();
        List<TagKey<Biome>> tags = new ArrayList<>();
        for (String target : targets) {
            String text = target.trim();
            try {
                if (text.startsWith("#")) {
                    tags.add(TagKey.create(Registries.BIOME, new ResourceLocation(text.substring(1))));
                } else if (text.endsWith(":*") && text.indexOf(':') == text.length() - 2) {
                    namespaces.add(text.substring(0, text.length() - 2));
                } else {
                    ids.add(new ResourceLocation(text));
                }
            } catch (ResourceLocationException e) {
                found.add(where + ": " + text + " isn't a biome id, #tag or namespace:*");
            }
        }
        if (ids.isEmpty() && namespaces.isEmpty() && tags.isEmpty()) {
            found.add(where + ": matches nothing; left out");
            return null;
        }
        return new Rule(List.copyOf(ids), List.copyOf(namespaces), List.copyOf(tags), Float.NaN, Float.NaN, Float.NaN, Float.NaN, null);
    }

    private static Rule rule(JsonObject json, String where, List<String> found) {
        Rule match = match(json, where, found);
        if (match == null) {
            return null;
        }
        float coverage = json.has("coverage") ? number(json, "coverage", Float.NaN, 0, 1, where, found) : Float.NaN;
        float type = json.has("type") ? number(json, "type", Float.NaN, 0, 1, where, found) : Float.NaN;
        float density = json.has("density") ? number(json, "density", Float.NaN, 0, 2, where, found) : Float.NaN;
        float storm = json.has("storm") ? number(json, "storm", Float.NaN, 0, 1, where, found) : Float.NaN;
        float[] color = json.has("color") ? color(json.get("color"), where + " color", found) : null;
        for (String key : json.keySet()) {
            if (!key.startsWith("_") && !List.of("match", "coverage", "type", "density", "storm", "color").contains(key)) {
                found.add(where + ": unknown key " + key + " (ignored)");
            }
        }
        return new Rule(match.ids(), match.namespaces(), match.tags(), coverage, type, density, storm, color);
    }

    static JsonObject object(JsonObject json, String key, String where, List<String> found) {
        if (!json.has(key)) {
            return null;
        }
        if (!json.get(key).isJsonObject()) {
            found.add(where + ": " + key + " must be an object");
            return null;
        }
        return json.getAsJsonObject(key);
    }

    /** A number in range; a missing key keeps the default, a bad one too (reported), one out of range is clamped (reported). */
    static float number(JsonObject json, String key, float fallback, float min, float max, String where, List<String> found) {
        JsonElement element = json.get(key);
        if (element == null) {
            return fallback;
        }
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) {
            found.add(where + ": " + key + " must be a number (kept " + fallback + ")");
            return fallback;
        }
        float value = element.getAsFloat();
        if (!Float.isFinite(value)) {
            found.add(where + ": " + key + " isn't a finite number (kept " + fallback + ")");
            return fallback;
        }
        if (value < min || value > max) {
            float clamped = Math.max(min, Math.min(max, value));
            found.add(where + ": " + key + " " + value + " is outside " + min + " to " + max + " (" + clamped + " used)");
            return clamped;
        }
        return value;
    }

    /** "#RRGGBB" (sRGB) as a linear colour; null (reported) when it isn't one. */
    static float[] color(JsonElement element, String where, List<String> found) {
        String text = element.isJsonPrimitive() ? element.getAsString().trim() : "";
        if (text.startsWith("#")) {
            text = text.substring(1);
        }
        if (text.length() != 6) {
            found.add(where + ": " + element + " isn't a colour like \"#FFFFFF\"");
            return null;
        }
        try {
            int rgb = Integer.parseInt(text, 16);
            return new float[]{linear((rgb >> 16 & 255) / 255.0F), linear((rgb >> 8 & 255) / 255.0F), linear((rgb & 255) / 255.0F)};
        } catch (NumberFormatException e) {
            found.add(where + ": " + element + " isn't a colour like \"#FFFFFF\"");
            return null;
        }
    }

    private static float linear(float srgb) {
        return srgb <= 0.04045F ? srgb / 12.92F : (float) Math.pow((srgb + 0.055F) / 1.055F, 2.4F);
    }

    /** The file written on first run: the overworld and ABZA's Eden (a little cloudier, as the pack's own clouds are there). */
    static String defaultsText() {
        JsonObject root = new JsonObject();
        root.addProperty("format", FORMAT);
        JsonArray help = new JsonArray();
        for (String line : new String[]{
                "Companion clouds per dimension, for a shader pack that reads them (ABZA Shader's Companion clouds option). /shaderscompanion clouds reload reads this file again (it is also read again when it changes). Dimensions not listed keep the pack's own clouds.",
                "base, top: world Y of the cloud layer. coverage: added everywhere (-1 to 1). density: multiplies the density. size: scales the cloud shapes (2 is twice as big). detail: how much the fine noise erodes the edges.",
                "wind: heading in degrees the clouds move toward (0 north, 90 east, 180 south, 270 west) and speed in blocks a second; clocked by the world's game time, so every player sees the same clouds.",
                "color: the clouds' scatter tint; ambient: the sky light inside them; phase: forward and back scattering (-1 to 1) and their blend; powder: dark edges facing the sun.",
                "blend: blocks over which biomes blend into each other. heal: seconds for a wake an entity cut to close. interact: entities (players, elytra, vehicles, mobs) cut wakes through the clouds.",
                "default: the climate where no biome is known (multiplayer, away from loaded chunks). coverage 0 to 1, type 0 flat (stratus) to 0.5 heaped (cumulus) to 1 towering (cumulonimbus), density 0 to 2, storm darkness 0 to 1.",
                "biomes: rules, first match wins: match lists biome ids, #tags and namespace:* (every biome of a mod); a rule sets any of coverage, type, density, storm and color. A biome without a rule takes its climate: wet biomes cloudier, dry ones clearer, biomes without rain or snow half as cloudy; cold ones flat, hot and wet ones towering."}) {
            help.add(line);
        }
        root.add("_help", help);
        JsonObject dimensions = new JsonObject();
        dimensions.add("minecraft:overworld", defaultProfile(0.0F, 60.0F, 4.0F, true));
        dimensions.add("abza:eden", defaultProfile(0.1F, 200.0F, 3.0F, false));
        root.add("dimensions", dimensions);
        Gson gson = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
        return gson.toJson(root) + "\n";
    }

    private static JsonObject defaultProfile(float coverage, float heading, float speed, boolean overworldRules) {
        JsonObject p = new JsonObject();
        p.addProperty("base", 200);
        p.addProperty("top", 520);
        p.addProperty("coverage", coverage);
        p.addProperty("density", 1.0);
        p.addProperty("size", 2.0);
        p.addProperty("detail", 1.0);
        JsonObject wind = new JsonObject();
        wind.addProperty("heading", heading);
        wind.addProperty("speed", speed);
        p.add("wind", wind);
        p.addProperty("color", "#FFFFFF");
        p.addProperty("ambient", 1.0);
        JsonObject phase = new JsonObject();
        phase.addProperty("forward", 0.8);
        phase.addProperty("back", -0.3);
        phase.addProperty("blend", 0.5);
        p.add("phase", phase);
        p.addProperty("powder", 1.0);
        p.addProperty("blend", 384);
        p.addProperty("heal", 40);
        p.addProperty("interact", true);
        JsonObject fallback = new JsonObject();
        fallback.addProperty("coverage", overworldRules ? 0.35 : 0.45);
        fallback.addProperty("type", 0.5);
        fallback.addProperty("density", 1.0);
        fallback.addProperty("storm", 0.0);
        p.add("default", fallback);
        JsonArray biomes = new JsonArray();
        if (overworldRules) {
            biomes.add(rule(new String[]{"#minecraft:is_ocean"}, 0.5F, 0.45F));
            biomes.add(rule(new String[]{"#minecraft:is_jungle"}, 0.7F, 0.9F));
            biomes.add(rule(new String[]{"minecraft:desert", "#minecraft:is_badlands"}, 0.08F, 0.35F));
        }
        p.add("biomes", biomes);
        return p;
    }

    private static JsonObject rule(String[] match, float coverage, float type) {
        JsonObject rule = new JsonObject();
        JsonArray list = new JsonArray();
        for (String target : match) {
            list.add(target);
        }
        rule.add("match", list);
        rule.addProperty("coverage", coverage);
        rule.addProperty("type", type);
        return rule;
    }
}
