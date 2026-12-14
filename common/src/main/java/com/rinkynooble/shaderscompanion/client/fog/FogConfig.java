package com.rinkynooble.shaderscompanion.client.fog;

import com.rinkynooble.shaderscompanion.client.settings.BiomeMatch;
import com.rinkynooble.shaderscompanion.client.settings.DimensionSettings;
import com.rinkynooble.shaderscompanion.compat.LevelCalls;
import com.rinkynooble.shaderscompanion.config.JsonEntry;
import com.rinkynooble.shaderscompanion.config.JsonSettings;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.core.Holder;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;

/**
 * The fog's settings ({@link JsonSettings}, {@code config/shaderscompanion-fog.json}).
 * <p>
 * A <i>style</i> is a stack of up to {@link #MAX_LAYERS} layers (height, thickness, density, colour, shape, hours). A
 * dimension has a style, and its biomes may take others ({@link #MAX_STYLES} in a dimension); where biomes meet, their
 * styles blend. Dimensions without settings keep the pack's own fog.
 *
 * @param dimensions the settings per dimension
 * @param cabins which vehicles keep the fog out
 */
record FogConfig(DimensionSettings<FogConfig.Profile> dimensions, List<FogConfig.Cabin> cabins) {
    static final JsonSettings<FogConfig> FILE = new JsonSettings<>("fog", 3, FogConfig::read);
    static final int MAX_STYLES = 8;
    static final int MAX_LAYERS = 6;
    /** Where a layer's height is counted from: the ground below it, the world's Y 0, or the hollows and water that collect mist. */
    static final int FROM_LAND = 0;
    static final int FROM_ALTITUDE = 1;
    static final int FROM_HOLLOWS = 2;
    private static final List<String> FROM = List.of("land", "altitude", "hollows");
    /** The most fog a biome's rule may ask for, times its style's: what the pack's copy of the map holds (API.md, "fog_map"). */
    static final float MOST_DENSITY = 4.0F;
    private static final float[] WHITE = {1.0F, 1.0F, 1.0F};
    /** No fog. */
    static final Style NONE = new Style("none", List.of());

    /** How much of its fog a place or a layer has by the hour, and the least while it rains and just after. */
    record Hours(float dawn, float noon, float dusk, float night, float rain, float afterRain) {
        /** A layer's that says only some of its hours: the rest of the day in full, nothing from the rain. */
        static final Hours ALL_DAY = new Hours(1.0F, 1.0F, 1.0F, 1.0F, 0.0F, 0.0F);

        private static Hours read(JsonEntry entry, Hours otherwise) {
            JsonEntry times = entry.group("times");
            return new Hours(times.number("dawn", otherwise.dawn, 0, 1), times.number("noon", otherwise.noon, 0, 1), times.number("dusk", otherwise.dusk, 0, 1),
                    times.number("night", otherwise.night, 0, 1), entry.number("rain", otherwise.rain, 0, 1), entry.number("afterRain", otherwise.afterRain, 0, 1));
        }
    }

    /** One layer of a style. Heights and sizes in blocks, {@code turn} in degrees off the dimension's wind; {@code hours} null for the dimension's. */
    record Layer(int from, float height, float thickness, float density, float[] color, float patches, float swell, float size, float soft, float gathers,
                 float wind, float turn, Hours hours) {
        private static Layer read(JsonEntry entry) {
            int from = FROM.indexOf(entry.text("from", "land").toLowerCase(Locale.ROOT));
            if (from < 0) {
                entry.problem("from must be one of " + String.join(", ", FROM) + " (land used)");
                from = FROM_LAND;
            }
            boolean ownHours = entry.has("times") | entry.has("rain") | entry.has("afterRain");
            return new Layer(from, entry.number("height", 6.0F, -512, 2048), entry.number("thickness", 12.0F, 1, 512), entry.number("density", 1.0F, 0, 16),
                    entry.color("color", WHITE), entry.number("patches", 0.3F, 0, 1), entry.number("swell", 4.0F, 0, 128), entry.number("size", 32.0F, 4, 256),
                    entry.number("soft", 0.6F, 0.05F, 1), entry.number("gathers", from == FROM_HOLLOWS ? 1.0F : 0.0F, 0, 1), entry.number("wind", 1.0F, 0, 8),
                    entry.number("turn", 0.0F, -180, 180), ownHours ? Hours.read(entry, Hours.ALL_DAY) : null);
        }
    }

    record Style(String name, List<Layer> layers) {
        /** {@code builtIn}: the mod's own style of that name, or null. */
        private static Style read(String name, JsonEntry entry, Style builtIn) {
            List<Layer> layers = entry.list("layers", "layer", builtIn == null ? List.of() : builtIn.layers, Layer::read);
            if (layers.size() > MAX_LAYERS) {
                entry.problem("a style has at most " + MAX_LAYERS + " layers; the others are left out");
                layers = layers.subList(0, MAX_LAYERS);
            } else if (layers.isEmpty()) {
                entry.problem("has no layers, so no fog");
            }
            return new Style(name, layers);
        }
    }

    /** A biome rule: what the biomes it matches have of their own; null and NaN leave it to the dimension. */
    record Rule(BiomeMatch match, Style style, float density, float[] color, float moisture) {
    }

    /** What a biome is to the fog: its style and how much of it, a tint over it and how much mist its hollows collect. */
    record BiomeFog(Style style, float density, float[] color, float moisture) {
    }

    /** Which vehicles keep the fog out around their riders, and how far from a rider's eyes (blocks to each side). */
    record Cabin(List<String> ids, List<String> namespaces, float width, float height, float length) {
        private static Cabin read(JsonEntry entry) {
            List<String> ids = new ArrayList<>();
            List<String> namespaces = new ArrayList<>();
            List<String> targets = entry.texts("match");
            for (String target : targets == null ? List.<String>of() : targets) {
                String id = LevelCalls.fullId(target);
                if (target.endsWith(":*") && target.indexOf(':') == target.length() - 2) {
                    namespaces.add(target.substring(0, target.length() - 2));
                } else if (id != null) {
                    ids.add(id);
                } else {
                    entry.problem(target + " isn't an entity's id or namespace:*");
                }
            }
            float[] clear = entry.numbers("clear", new float[]{1.5F, 1.5F, 2.5F}, 0, 32);
            if (ids.isEmpty() && namespaces.isEmpty()) {
                entry.problem("needs a match list of entity ids and namespace:*; left out");
                return null;
            }
            return new Cabin(List.copyOf(ids), List.copyOf(namespaces), clear[0], clear[1], clear[2]);
        }
    }

    /** One dimension's fog. Immutable once read. */
    static final class Profile implements Cloneable {
        float density;
        float height;
        /** For the layers without hours of their own. */
        Hours hours = Hours.ALL_DAY;
        float windHeading;
        float windSpeed;
        /** Linear scatter tint. */
        float[] color = WHITE;
        float lampGlow;
        /** Where no rule says otherwise; {@link #NONE} for no fog. */
        Style style = NONE;
        /** How moist places without a known biome count. */
        float moisture;
        List<Rule> rules = List.of();

        /** This one with an entry's settings over it. */
        private Profile with(JsonEntry entry, Map<String, Style> styles) {
            Profile p = this.copy();
            p.density = entry.number("density", this.density, 0, 8);
            p.height = entry.number("height", this.height, 0.1F, 8);
            p.hours = Hours.read(entry, this.hours);
            JsonEntry wind = entry.group("wind");
            p.windHeading = wind.number("heading", this.windHeading, -360, 360);
            p.windSpeed = wind.number("speed", this.windSpeed, 0, 50);
            p.color = entry.color("color", this.color);
            p.lampGlow = entry.number("lampGlow", this.lampGlow, 0, 8);
            p.moisture = entry.number("moisture", this.moisture, 0, 1);
            p.style = style(entry, styles, this.style);
            p.rules = entry.list("biomes", "biome rule", this.rules, rule -> {
                BiomeMatch match = BiomeMatch.of(rule);
                Rule read = new Rule(match, style(rule, styles, null), rule.number("density", Float.NaN, 0, MOST_DENSITY), rule.color("color", null),
                        rule.number("moisture", Float.NaN, 0, 1));
                return match == null ? null : read;
            });
            List<Style> used = p.styles();
            if (used.size() > MAX_STYLES) {
                entry.problem("a dimension uses at most " + MAX_STYLES + " styles; no fog where it would be " + String.join(", ", used.stream().skip(MAX_STYLES).map(Style::name).toList()));
            }
            return p;
        }

        private static Style style(JsonEntry entry, Map<String, Style> styles, Style otherwise) {
            String name = entry.text("style", null);
            if (name != null && !styles.containsKey(name)) {
                entry.problem("there is no style " + name + " (there are " + String.join(", ", styles.keySet()) + "); no fog there");
                return NONE;
            }
            return name == null ? otherwise : styles.get(name);
        }

        private Profile withoutRules() {
            Profile p = this.copy();
            p.rules = List.of();
            return p;
        }

        private Profile copy() {
            try {
                return (Profile) this.clone();
            } catch (CloneNotSupportedException e) {
                throw new AssertionError(e);
            }
        }

        /** The styles this dimension uses, its own first, then its rules'. */
        List<Style> styles() {
            List<Style> used = new ArrayList<>();
            used.add(this.style);
            this.rules.forEach(rule -> used.add(rule.style));
            return used.stream().filter(style -> style != null && style != NONE).distinct().toList();
        }

        /** The wind in blocks a second, {x, z}, for a layer that drifts {@code times} as fast and {@code turn} degrees off it. */
        double[] wind(double times, double turn) {
            double heading = Math.toRadians(this.windHeading + turn);
            return new double[]{Math.sin(heading) * this.windSpeed * times, -Math.cos(heading) * this.windSpeed * times};
        }

        /** A biome's fog: the first rule's that matches it, the dimension's for what that leaves out; null stands for a biome the game doesn't know. */
        BiomeFog of(Holder<Biome> biome) {
            if (biome == null) {
                return new BiomeFog(this.style, 1.0F, WHITE, this.moisture);
            }
            Rule rule = this.rules.stream().filter(each -> each.match.matches(biome)).findFirst().orElse(null);
            float rainfall = biome.value().hasPrecipitation() ? Math.max(0.0F, Math.min(1.0F, LevelCalls.downfall(biome.value()))) : 0.0F;
            if (rule == null) {
                return new BiomeFog(this.style, 1.0F, WHITE, rainfall);
            }
            return new BiomeFog(rule.style == null ? this.style : rule.style, Float.isNaN(rule.density) ? 1.0F : rule.density, rule.color == null ? WHITE : rule.color,
                    Float.isNaN(rule.moisture) ? rainfall : rule.moisture);
        }
    }

    static FogConfig read(JsonEntry builtIn, JsonEntry own) {
        Map<String, Style> styles = new LinkedHashMap<>();
        builtIn.group("styles").groups(false, (name, entry) -> styles.put(name, Style.read(name, entry, null)));
        JsonEntry changed = own.group("styles");
        changed.groups(false, (name, entry) -> {
            if (name.equals(NONE.name)) {
                changed.problem("a style can't be called " + name + " (it stands for no fog); left out");
            } else {
                styles.put(name, Style.read(name, entry, styles.get(name)));
            }
        });
        styles.put(NONE.name, NONE);
        DimensionSettings<Profile> dimensions = DimensionSettings.read(builtIn, own, (below, entry) -> (below == null ? new Profile() : below).with(entry, styles),
                Profile::withoutRules);
        List<Cabin> cabins = own.list("vehicles", "vehicle rule", builtIn.list("vehicles", "vehicle rule", List.of(), Cabin::read), Cabin::read);
        return new FogConfig(dimensions, cabins);
    }

    /** What the settings name that a world doesn't have. */
    List<String> notHere(Level level) {
        return this.dimensions.notHere(level, this.dimensions.byDimension().values().stream().flatMap(profile -> profile.rules.stream()).map(Rule::match).toList());
    }

    /** How far a vehicle keeps the fog from its riders, or null for an open one. */
    Cabin cabin(Entity vehicle) {
        String id = EntityType.getKey(vehicle.getType()).toString();
        for (Cabin cabin : this.cabins) {
            if (cabin.ids.contains(id) || cabin.namespaces.contains(id.substring(0, id.indexOf(':')))) {
                return Math.min(cabin.width, Math.min(cabin.height, cabin.length)) <= 0.0F ? null : cabin;
            }
        }
        return null;
    }
}
