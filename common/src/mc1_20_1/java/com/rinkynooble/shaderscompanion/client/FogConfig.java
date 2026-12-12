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
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.ResourceLocationException;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.biome.Biome;

/**
 * The fog's settings, from {@code config/shaderscompanion-fog.json}, beside the clouds' file and read as it is
 * ({@link CloudConfig}): written with the defaults when missing, read again by {@code /shaderscompanion fog reload} and
 * when it changes; a bad entry is reported and keeps its default.
 * <p>
 * A <i>style</i> is a stack of up to {@link #MAX_LAYERS} layers (height, thickness, density, colour, shape, hours). A
 * dimension has a style, and its biomes may take others ({@link #MAX_STYLES} in a dimension); where biomes meet, their
 * styles blend. Dimensions without a profile keep the pack's own fog.
 */
final class FogConfig {
    static final String FILE = "shaderscompanion-fog.json";
    static final int MAX_STYLES = 8;
    static final int MAX_LAYERS = 6;
    /** Where a layer's height is counted from: the ground below it, the world's Y 0, or the hollows and water that collect mist. */
    static final int FROM_LAND = 0;
    static final int FROM_ALTITUDE = 1;
    static final int FROM_HOLLOWS = 2;
    private static final int FORMAT = 2;
    private static final List<String> FROM = List.of("land", "altitude", "hollows");
    private static final String NO_STYLE = "none";
    private static final String DEFAULT_STYLE = "mist";
    private static final List<String> KNOWN = List.of("density", "height", "times", "rain", "afterRain", "wind", "color", "lampGlow", "moisture", "style", "biomes");
    private static final List<String> KNOWN_LAYER = List.of("from", "height", "thickness", "density", "color", "patches", "swell", "size", "soft", "gathers", "wind",
            "turn", "times", "rain", "afterRain");
    private static final List<String> KNOWN_RULE = List.of("match", "moisture", "style", "density", "color");
    private static final float[] WHITE = {1.0F, 1.0F, 1.0F};

    /** How much of its fog a place or a layer has by the hour, and the least while it rains and just after. */
    record Hours(float dawn, float noon, float dusk, float night, float rain, float afterRain) {
    }

    /** One layer of a style. Heights and sizes in blocks, {@code turn} in degrees off the dimension's wind. */
    record Layer(int from, float height, float thickness, float density, float[] color, float patches, float swell, float size, float soft, float gathers,
                 float wind, float turn, Hours hours) {
    }

    record Style(String name, List<Layer> layers) {
    }

    /** A biome rule: what the biomes it matches have of their own; NaN, null and -2 (the style) leave it to the dimension. */
    record Rule(CloudConfig.Rule match, float moisture, int style, float density, float[] color) {
    }

    /** Which vehicles keep the fog out around their riders, and how far from a rider's eyes (blocks to each side). */
    record Cabin(List<ResourceLocation> ids, List<String> namespaces, float width, float height, float length) {
    }

    /** One dimension's fog. Immutable once read. */
    static final class Profile {
        float density = 1.0F;
        float height = 1.0F;
        /** For the layers without hours of their own. */
        Hours hours = new Hours(1.0F, 0.08F, 0.35F, 0.6F, 0.55F, 0.6F);
        float windHeading = 60.0F;
        float windSpeed = 0.8F;
        /** Linear scatter tint. */
        float[] color = WHITE;
        float lampGlow = 1.0F;
        /** How moist places without a known biome count. */
        float moisture = 0.5F;
        /** The styles this dimension uses; {@link #style} and the rules count in it, -1 is no fog. */
        List<Style> styles = List.of();
        int style = -1;
        List<Rule> rules = List.of();

        /** The wind in blocks a second, {x, z}, for a layer that drifts {@code times} as fast and {@code turn} degrees off it. */
        double[] wind(double times, double turn) {
            double heading = Math.toRadians(this.windHeading + turn);
            return new double[]{Math.sin(heading) * this.windSpeed * times, -Math.cos(heading) * this.windSpeed * times};
        }

        /** The first rule that matches a biome, as its place in {@link #rules} plus 1; 0 without one. */
        int ruleOf(Holder<Biome> biome) {
            for (int i = 0; i < this.rules.size(); i++) {
                if (this.rules.get(i).match.matches(biome)) {
                    return i + 1;
                }
            }
            return 0;
        }

        /** A biome's moisture: its rule's, else its rainfall (none where it never rains or snows). */
        float moistureOf(Holder<Biome> biome, int rule) {
            if (rule > 0 && !Float.isNaN(this.rules.get(rule - 1).moisture)) {
                return this.rules.get(rule - 1).moisture;
            }
            Biome.ClimateSettings climate = biome.value().getModifiedClimateSettings();
            return climate.hasPrecipitation() ? Math.max(0.0F, Math.min(1.0F, climate.downfall())) : 0.0F;
        }

        int styleOf(int rule) {
            return rule > 0 && this.rules.get(rule - 1).style != -2 ? this.rules.get(rule - 1).style : this.style;
        }

        float densityOf(int rule) {
            return rule > 0 && !Float.isNaN(this.rules.get(rule - 1).density) ? this.rules.get(rule - 1).density : 1.0F;
        }

        float[] colorOf(int rule) {
            return rule > 0 && this.rules.get(rule - 1).color != null ? this.rules.get(rule - 1).color : WHITE;
        }
    }

    private static Map<String, Profile> profiles = Map.of();
    private static List<Cabin> cabins = List.of();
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

    /** How far a vehicle keeps the fog from its riders, or null for an open one. */
    static Cabin cabin(Entity vehicle) {
        ResourceLocation id = EntityType.getKey(vehicle.getType());
        for (Cabin cabin : cabins) {
            if (cabin.ids.contains(id) || cabin.namespaces.contains(id.getNamespace())) {
                return cabin.width <= 0.0F ? null : cabin;
            }
        }
        return null;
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
        List<Cabin> readCabins = new ArrayList<>();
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
            parse(root.getAsJsonObject(), read, readCabins, found);
        } catch (Exception e) {
            found.add(FILE + " can't be read: " + e.getMessage() + (profiles.isEmpty() ? "" : " (the profiles read before are kept until it can)"));
            read.clear();
            read.putAll(profiles);
            readCabins.clear();
            readCabins.addAll(cabins);
        }
        profiles = Collections.unmodifiableMap(read);
        cabins = List.copyOf(readCabins);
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

    /** The file's content into profiles and vehicle rules; what is wrong with it into {@code found}. */
    static void parse(JsonObject root, Map<String, Profile> read, List<Cabin> readCabins, List<String> found) {
        Map<String, Style> styles = styles(root, found);
        cabins(root, readCabins, found);
        JsonObject dimensions = CloudConfig.object(root, "dimensions", FILE, found);
        if (dimensions == null) {
            found.add(FILE + ": no \"dimensions\" object: no dimension has world-space fog");
            return;
        }
        for (Map.Entry<String, JsonElement> entry : dimensions.entrySet()) {
            if (entry.getKey().startsWith("_")) {
                continue;
            }
            if (!entry.getValue().isJsonObject()) {
                found.add(FILE + ": " + entry.getKey() + " isn't an object; left out");
                continue;
            }
            read.put(entry.getKey(), profile(FILE + ": " + entry.getKey(), entry.getValue().getAsJsonObject(), styles, found));
        }
    }

    /** The built-in styles, and the file's over them. */
    private static Map<String, Style> styles(JsonObject root, List<String> found) {
        Map<String, Style> styles = new LinkedHashMap<>();
        JsonObject builtIn = builtInStyles();
        for (String name : builtIn.keySet()) {
            styles.put(name, style(name, builtIn.getAsJsonObject(name), "built-in style " + name, found));
        }
        JsonObject own = CloudConfig.object(root, "styles", FILE, found);
        if (own != null) {
            for (String name : own.keySet()) {
                if (name.startsWith("_")) {
                    continue;
                }
                JsonObject json = CloudConfig.object(own, name, FILE + ": styles", found);
                if (name.equals(NO_STYLE)) {
                    found.add(FILE + ": a style can't be called " + NO_STYLE + " (it stands for no fog); left out");
                } else if (json != null) {
                    styles.put(name, style(name, json, FILE + ": style " + name, found));
                }
            }
        }
        return styles;
    }

    private static Style style(String name, JsonObject json, String where, List<String> found) {
        List<Layer> layers = new ArrayList<>();
        if (!json.has("layers") || !json.get("layers").isJsonArray()) {
            found.add(where + ": no \"layers\" list; it has no fog");
            return new Style(name, List.of());
        }
        int index = 0;
        for (JsonElement element : json.getAsJsonArray("layers")) {
            index++;
            String at = where + " layer " + index;
            if (!element.isJsonObject()) {
                found.add(at + " isn't an object; left out");
            } else if (layers.size() == MAX_LAYERS) {
                found.add(at + ": a style has at most " + MAX_LAYERS + " layers; left out");
            } else {
                layers.add(layer(element.getAsJsonObject(), at, found));
            }
        }
        return new Style(name, List.copyOf(layers));
    }

    private static Layer layer(JsonObject json, String where, List<String> found) {
        int from = FROM_LAND;
        if (json.has("from")) {
            from = json.get("from").isJsonPrimitive() ? FROM.indexOf(json.get("from").getAsString().trim().toLowerCase(Locale.ROOT)) : -1;
            if (from < 0) {
                found.add(where + ": from must be one of " + String.join(", ", FROM) + " (land used)");
                from = FROM_LAND;
            }
        }
        float[] color = json.has("color") ? CloudConfig.color(json.get("color"), where + " color", found) : null;
        boolean ownHours = json.has("times") || json.has("rain") || json.has("afterRain");
        Layer layer = new Layer(from,
                CloudConfig.number(json, "height", 6.0F, -512, 2048, where, found),
                CloudConfig.number(json, "thickness", 12.0F, 1, 512, where, found),
                CloudConfig.number(json, "density", 1.0F, 0, 16, where, found),
                color == null ? WHITE : color,
                CloudConfig.number(json, "patches", 0.3F, 0, 1, where, found),
                CloudConfig.number(json, "swell", 4.0F, 0, 128, where, found),
                CloudConfig.number(json, "size", 32.0F, 4, 256, where, found),
                CloudConfig.number(json, "soft", 0.6F, 0.05F, 1, where, found),
                CloudConfig.number(json, "gathers", from == FROM_HOLLOWS ? 1.0F : 0.0F, 0, 1, where, found),
                CloudConfig.number(json, "wind", 1.0F, 0, 8, where, found),
                CloudConfig.number(json, "turn", 0.0F, -180, 180, where, found),
                ownHours ? hours(json, new Hours(1.0F, 1.0F, 1.0F, 1.0F, 0.0F, 0.0F), where, found) : null);
        unknown(json, KNOWN_LAYER, where, found);
        return layer;
    }

    private static Hours hours(JsonObject json, Hours base, String where, List<String> found) {
        JsonObject times = CloudConfig.object(json, "times", where, found);
        JsonObject t = times == null ? new JsonObject() : times;
        return new Hours(CloudConfig.number(t, "dawn", base.dawn, 0, 1, where + " times", found),
                CloudConfig.number(t, "noon", base.noon, 0, 1, where + " times", found),
                CloudConfig.number(t, "dusk", base.dusk, 0, 1, where + " times", found),
                CloudConfig.number(t, "night", base.night, 0, 1, where + " times", found),
                CloudConfig.number(json, "rain", base.rain, 0, 1, where, found),
                CloudConfig.number(json, "afterRain", base.afterRain, 0, 1, where, found));
    }

    private static Profile profile(String where, JsonObject json, Map<String, Style> styles, List<String> found) {
        Profile p = new Profile();
        p.density = CloudConfig.number(json, "density", p.density, 0, 8, where, found);
        p.height = CloudConfig.number(json, "height", p.height, 0.1F, 8, where, found);
        p.hours = hours(json, p.hours, where, found);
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
        List<Style> used = new ArrayList<>();
        p.style = styleIndex(json, styles, used, where, found);
        p.rules = rules(json, styles, used, where, found);
        p.styles = List.copyOf(used);
        unknown(json, KNOWN, where, found);
        return p;
    }

    /** The style an entry names, as its place among those the dimension uses (added when new); -1 for none. */
    private static int styleIndex(JsonObject json, Map<String, Style> styles, List<Style> used, String where, List<String> found) {
        String name = DEFAULT_STYLE;
        if (json.has("style")) {
            if (json.get("style").isJsonPrimitive()) {
                name = json.get("style").getAsString().trim();
            } else {
                found.add(where + ": style must be a style's name");
            }
        }
        if (name.equals(NO_STYLE)) {
            return -1;
        }
        Style style = styles.get(name);
        if (style == null) {
            found.add(where + ": there is no style " + name + " (there are " + String.join(", ", styles.keySet()) + "); no fog there");
            return -1;
        }
        int index = used.indexOf(style);
        if (index >= 0) {
            return index;
        }
        if (used.size() == MAX_STYLES) {
            found.add(where + ": a dimension uses at most " + MAX_STYLES + " styles; no fog for " + name);
            return -1;
        }
        used.add(style);
        return used.size() - 1;
    }

    private static List<Rule> rules(JsonObject json, Map<String, Style> styles, List<Style> used, String where, List<String> found) {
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
            JsonObject rule = element.getAsJsonObject();
            CloudConfig.Rule match = CloudConfig.match(rule, at, found);
            if (match == null) {
                continue;
            }
            rules.add(new Rule(match, CloudConfig.number(rule, "moisture", Float.NaN, 0, 1, at, found),
                    rule.has("style") ? styleIndex(rule, styles, used, at, found) : -2,
                    CloudConfig.number(rule, "density", Float.NaN, 0, 8, at, found),
                    rule.has("color") ? CloudConfig.color(rule.get("color"), at + " color", found) : null));
            unknown(rule, KNOWN_RULE, at, found);
        }
        return List.copyOf(rules);
    }

    private static void cabins(JsonObject root, List<Cabin> cabins, List<String> found) {
        if (!root.has("vehicles")) {
            return;
        }
        if (!root.get("vehicles").isJsonArray()) {
            found.add(FILE + ": vehicles must be a list of rules");
            return;
        }
        int index = 0;
        for (JsonElement element : root.getAsJsonArray("vehicles")) {
            index++;
            String at = FILE + ": vehicle rule " + index;
            if (!element.isJsonObject() || !element.getAsJsonObject().has("match") || !element.getAsJsonObject().get("match").isJsonArray()) {
                found.add(at + " has no match list of entity ids and namespace:*; left out");
                continue;
            }
            JsonObject json = element.getAsJsonObject();
            List<ResourceLocation> ids = new ArrayList<>();
            List<String> namespaces = new ArrayList<>();
            for (JsonElement target : json.getAsJsonArray("match")) {
                String text = target.isJsonPrimitive() ? target.getAsString().trim() : "";
                try {
                    if (text.endsWith(":*") && text.indexOf(':') == text.length() - 2) {
                        namespaces.add(text.substring(0, text.length() - 2));
                    } else {
                        ids.add(new ResourceLocation(text));
                    }
                } catch (ResourceLocationException e) {
                    found.add(at + ": " + text + " isn't an entity id or namespace:*");
                }
            }
            float[] clear = clear(json, at, found);
            cabins.add(new Cabin(List.copyOf(ids), List.copyOf(namespaces), clear[0], clear[1], clear[2]));
            unknown(json, List.of("match", "clear"), at, found);
        }
    }

    /** A vehicle rule's "clear": one number, or [width, height, length]. */
    private static float[] clear(JsonObject json, String where, List<String> found) {
        float[] size = {1.5F, 1.5F, 2.5F};
        JsonElement clear = json.get("clear");
        if (clear == null) {
            return size;
        }
        List<JsonElement> values = clear.isJsonArray() ? clear.getAsJsonArray().asList() : List.of(clear, clear, clear);
        boolean good = values.size() == 3;
        for (int i = 0; i < 3 && good; i++) {
            good = values.get(i).isJsonPrimitive() && values.get(i).getAsJsonPrimitive().isNumber();
            if (good) {
                size[i] = Math.max(0.0F, Math.min(32.0F, values.get(i).getAsFloat()));
            }
        }
        if (!good) {
            found.add(where + ": clear must be a number, or [width, height, length], in blocks to each side");
        }
        return size;
    }

    private static void unknown(JsonObject json, List<String> known, String where, List<String> found) {
        for (String key : json.keySet()) {
            if (!key.startsWith("_") && !known.contains(key)) {
                found.add(where + ": unknown key " + key + " (ignored)");
            }
        }
    }

    // The defaults

    static String defaultsText() {
        JsonObject root = new JsonObject();
        root.addProperty("format", FORMAT);
        JsonArray help = new JsonArray();
        for (String line : new String[]{
                "World-space fog, for a shader pack that reads it (ABZA Shader's World-Space Fog). This file is read again when it changes, and by /shaderscompanion fog reload; /shaderscompanion fog status names its first mistake, the log all of them. Dimensions not listed keep the pack's own fog.",
                "styles: a style is a stack of up to 6 layers. Built in: mist (hollows, lakes and rivers collect it), dust (three dry layers at different heights), haze (two thin, even layers), and none for no fog. A style of the same name here replaces the built-in one.",
                "A layer: from says what its height is counted from: land (the ground below it), altitude (the world's Y, so it lies level and hills stand out of it) or hollows (it fills valleys and lies over water; it has no height, and thickness 12 is normal). height: its middle, thickness: from its underside to its top, both in blocks. density: 1 hides things about 100 blocks away. color: its tint.",
                "A layer's shape: patches 0 is an even sheet, 1 scattered banks. swell: how many blocks it rises and falls over the land. size: how many blocks its billows are across. soft: how gradually it ends at its top and underside, 0.05 to 1. gathers: 0 lies everywhere, 1 only where the land collects fog. wind: times the dimension's wind speed, turn: degrees off its heading (layers that drift apart look deeper). times, rain, afterRain: its own hours, else the dimension's.",
                "dimensions: density multiplies every layer's, height how high the layers on the land and in hollows reach. style: the fog of biomes without a rule. times: how much of its fog a place has at dawn, noon, dusk and night, 0 to 1. rain, afterRain: the least while it rains, and just after it stopped, in the places where rain or snow falls (a desert keeps its hour's).",
                "wind: heading in degrees the fog drifts toward (0 north, 90 east, 180 south, 270 west) and speed in blocks a second; clocked by the world's time, so every player sees the same fog. color: a tint over everything. lampGlow: how strongly lamps light the fog around them.",
                "biomes: rules, first match wins: match lists biome ids, #tags and namespace:* (every biome of a mod); style, density (times the layers'), color (a tint) and moisture (0 to 1, how much mist its hollows collect) are each optional. Biomes blend into each other. A biome without moisture in a rule takes its rainfall; the dimension's moisture is for places without a known biome. A dimension uses at most 8 styles.",
                "vehicles: closed vehicles, which keep the fog out: match lists entity ids and namespace:*, clear is how far from a rider's eyes there is none: one number, or [width, height, length], in blocks to each side. First match wins; 0 is an open one."}) {
            help.add(line);
        }
        root.add("_help", help);
        root.add("styles", builtInStyles());
        JsonObject dimensions = new JsonObject();
        JsonObject overworld = defaults(new Profile(), 60.0F, "mist");
        JsonObject dry = new JsonObject();
        dry.add("match", strings("minecraft:desert", "#minecraft:is_badlands"));
        dry.addProperty("style", "dust");
        overworld.getAsJsonArray("biomes").add(dry);
        dimensions.add("minecraft:overworld", overworld);
        // Eden's mist lies all day
        Profile eden = new Profile();
        eden.density = 1.4F;
        eden.hours = new Hours(1.0F, 0.45F, 0.7F, 0.8F, 0.55F, 0.6F);
        eden.moisture = 0.8F;
        dimensions.add("abza:eden", defaults(eden, 200.0F, "mist"));
        // Planets with a fog of their own in the pack: none from the mod, but the light their caves are fogged by
        for (String planet : new String[]{"abza:interloper", "abza:cinder", "abza:umbra"}) {
            dimensions.add(planet, defaults(new Profile(), 60.0F, NO_STYLE));
        }
        root.add("dimensions", dimensions);
        root.add("vehicles", new JsonArray());
        Gson gson = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
        return gson.toJson(root) + "\n";
    }

    private static JsonArray strings(String... values) {
        JsonArray array = new JsonArray();
        for (String value : values) {
            array.add(value);
        }
        return array;
    }

    /** The styles every file has (and the defaults written into a new one). */
    private static JsonObject builtInStyles() {
        JsonObject styles = new JsonObject();
        styles.add("mist", layers(
                layer("hollows", 0, 12, 1.0, "#FFFFFF", 0.35, 5, 32, 0.8, 1.0, 1.0, 0),
                layer("land", 24, 12, 0.35, "#FFFFFF", 0.7, 9, 48, 0.9, 0.8, 1.8, 12)));
        styles.add("dust", layers(
                layer("land", 3, 12, 0.7, "#E2BC8C", 0.3, 3, 24, 0.7, 0.0, 1.5, 0, 0.7F, 0.6F, 1.0F, 0.6F, 0.1F, 0.0F),
                layer("land", 27, 14, 0.5, "#E8C69C", 0.55, 9, 44, 0.8, 0.0, 2.5, 10, 0.6F, 0.8F, 1.0F, 0.4F, 0.05F, 0.0F),
                layer("land", 62, 22, 0.3, "#EED4B2", 0.65, 14, 80, 0.9, 0.0, 4.0, 22, 0.4F, 0.9F, 1.0F, 0.3F, 0.0F, 0.0F)));
        styles.add("haze", layers(
                layer("land", 8, 28, 0.25, "#FFFFFF", 0.1, 4, 64, 1.0, 0.0, 1.0, 0),
                layer("land", 48, 24, 0.15, "#FFFFFF", 0.4, 10, 96, 1.0, 0.0, 2.0, 15)));
        return styles;
    }

    private static JsonObject layers(JsonObject... layers) {
        JsonArray list = new JsonArray();
        for (JsonObject layer : layers) {
            list.add(layer);
        }
        JsonObject style = new JsonObject();
        style.add("layers", list);
        return style;
    }

    /** {@code hours}: none (the dimension's), or dawn, noon, dusk, night, rain, afterRain. */
    private static JsonObject layer(String from, int height, int thickness, double density, String color, double patches, int swell, int size, double soft,
                                    double gathers, double wind, int turn, float... hours) {
        JsonObject json = new JsonObject();
        json.addProperty("from", from);
        if (!from.equals("hollows")) {
            json.addProperty("height", height);
        }
        json.addProperty("thickness", thickness);
        json.addProperty("density", density);
        json.addProperty("color", color);
        json.addProperty("patches", patches);
        json.addProperty("swell", swell);
        json.addProperty("size", size);
        json.addProperty("soft", soft);
        json.addProperty("gathers", gathers);
        json.addProperty("wind", wind);
        json.addProperty("turn", turn);
        if (hours.length == 6) {
            hours(json, new Hours(hours[0], hours[1], hours[2], hours[3], hours[4], hours[5]));
        }
        return json;
    }

    private static void hours(JsonObject json, Hours hours) {
        JsonObject times = new JsonObject();
        times.addProperty("dawn", hours.dawn);
        times.addProperty("noon", hours.noon);
        times.addProperty("dusk", hours.dusk);
        times.addProperty("night", hours.night);
        json.add("times", times);
        json.addProperty("rain", hours.rain);
        json.addProperty("afterRain", hours.afterRain);
    }

    private static JsonObject defaults(Profile p, float heading, String style) {
        JsonObject json = new JsonObject();
        json.addProperty("style", style);
        json.addProperty("density", p.density);
        json.addProperty("height", p.height);
        hours(json, p.hours);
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
