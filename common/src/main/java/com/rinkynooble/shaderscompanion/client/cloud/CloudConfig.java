package com.rinkynooble.shaderscompanion.client.cloud;

import com.rinkynooble.shaderscompanion.client.settings.BiomeMatch;
import com.rinkynooble.shaderscompanion.client.settings.DimensionSettings;
import com.rinkynooble.shaderscompanion.compat.LevelCalls;
import com.rinkynooble.shaderscompanion.config.JsonEntry;
import com.rinkynooble.shaderscompanion.config.JsonSettings;
import java.util.List;
import java.util.Locale;
import net.minecraft.core.Holder;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;

/**
 * The clouds' settings ({@link JsonSettings}, {@code config/shaderscompanion-clouds.json}). Dimensions without settings
 * are left to the shader pack.
 *
 * @param dimensions the settings per dimension
 */
record CloudConfig(DimensionSettings<CloudConfig.Profile> dimensions) {
    static final JsonSettings<CloudConfig> FILE = new JsonSettings<>("clouds", 2, CloudConfig::read);
    /** Seconds: the wakes' texture keeps the time of a wake to 2 seconds ({@link CloudDisturbance}), which shows in shorter ones. */
    private static final float SHORTEST_HEAL = 10.0F;

    /**
     * Coverage 0 to 1, type 0 (stratus) to 1 (cumulonimbus), density multiplier 0 to 2, storm darkness 0 to 1. In a rule
     * NaN leaves a value to the biome's own climate.
     */
    record Climate(float coverage, float type, float density, float storm) {
        private static final Climate OPEN = new Climate(Float.NaN, Float.NaN, Float.NaN, Float.NaN);

        private static Climate read(JsonEntry entry, Climate otherwise) {
            return new Climate(entry.number("coverage", otherwise.coverage, 0, 1), entry.number("type", otherwise.type, 0, 1),
                    entry.number("density", otherwise.density, 0, 2), entry.number("storm", otherwise.storm, 0, 1));
        }

        private Climate or(Climate other) {
            return new Climate(Float.isNaN(this.coverage) ? other.coverage : this.coverage, Float.isNaN(this.type) ? other.type : this.type,
                    Float.isNaN(this.density) ? other.density : this.density, Float.isNaN(this.storm) ? other.storm : this.storm);
        }
    }

    /** What the biomes it matches have of their own; a null colour is the dimension's. */
    record Rule(BiomeMatch match, Climate climate, float[] color) {
    }

    /** What a biome is to the clouds: its climate, whether rain or snow falls there (storms darken the clouds then) and their tint. */
    record BiomeClouds(Climate climate, boolean rains, float[] color) {
    }

    /** One dimension's clouds. Immutable once read. */
    static final class Profile implements Cloneable {
        float base;
        float top;
        float coverage;
        float density;
        float size;
        float detail;
        float windHeading;
        float windSpeed;
        /** Linear scatter tint. */
        float[] color = {1.0F, 1.0F, 1.0F};
        float ambient;
        float phaseForward;
        float phaseBack;
        float phaseBlend;
        float powder;
        /** Blocks over which biomes blend into each other. */
        float blend;
        /** Seconds for a wake to close. */
        float heal;
        boolean interact;
        /** The climate where no biome is known (multiplayer). */
        Climate fallback = Climate.OPEN;
        List<Rule> rules = List.of();

        /** This one with an entry's settings over it. */
        private Profile with(JsonEntry entry) {
            Profile p = this.copy();
            p.base = entry.number("base", this.base, -2048, 4096);
            p.top = entry.number("top", this.top, -2048, 4096);
            if (p.top <= p.base) {
                entry.problem("top (" + p.top + ") must be above base (" + p.base + "): " + (p.base + 64.0F) + " used");
                p.top = p.base + 64.0F;
            }
            p.coverage = entry.number("coverage", this.coverage, -1, 1);
            p.density = entry.number("density", this.density, 0, 8);
            p.size = entry.number("size", this.size, 0.125F, 8);
            p.detail = entry.number("detail", this.detail, 0, 4);
            JsonEntry wind = entry.group("wind");
            p.windHeading = wind.number("heading", this.windHeading, -360, 360);
            p.windSpeed = wind.number("speed", this.windSpeed, 0, 200);
            p.color = entry.color("color", this.color);
            p.ambient = entry.number("ambient", this.ambient, 0, 4);
            JsonEntry phase = entry.group("phase");
            p.phaseForward = phase.number("forward", this.phaseForward, -0.99F, 0.99F);
            p.phaseBack = phase.number("back", this.phaseBack, -0.99F, 0.99F);
            p.phaseBlend = phase.number("blend", this.phaseBlend, 0, 1);
            p.powder = entry.number("powder", this.powder, 0, 4);
            p.blend = entry.number("blend", this.blend, 0, 2048);
            p.heal = entry.number("heal", this.heal, SHORTEST_HEAL, 3600);
            p.interact = entry.flag("interact", this.interact);
            p.fallback = Climate.read(entry.group("default"), this.fallback);
            p.rules = entry.list("biomes", "biome rule", this.rules, rule -> {
                BiomeMatch match = BiomeMatch.of(rule);
                Rule read = new Rule(match, Climate.read(rule, Climate.OPEN), rule.color("color", null));
                return match == null ? null : read;
            });
            return p;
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

        /** Wind velocity toward the heading (0 north (-Z), 90 east (+X)), blocks a second. */
        double windX() {
            return Math.sin(Math.toRadians(this.windHeading)) * this.windSpeed;
        }

        double windZ() {
            return -Math.cos(Math.toRadians(this.windHeading)) * this.windSpeed;
        }

        /**
         * A biome's clouds: what the first rule that matches it sets, and for the rest its own climate (wet biomes cloudier,
         * those without rain or snow half as cloudy, cold ones flat, hot and wet ones towering). Null stands for a place
         * whose biome isn't known.
         */
        BiomeClouds of(Holder<Biome> biome) {
            if (biome == null) {
                return new BiomeClouds(this.fallback, true, this.color);
            }
            boolean rains = biome.value().hasPrecipitation();
            float downfall = Math.max(0.0F, Math.min(1.0F, LevelCalls.downfall(biome.value())));
            float warmth = Math.max(0.0F, Math.min(1.0F, (biome.value().getBaseTemperature() - 0.15F) / 0.85F));
            Climate own = new Climate(Math.min(1.0F, 0.1F + 0.6F * downfall) * (rains ? 1.0F : 0.5F), 0.15F + 0.45F * warmth + 0.4F * warmth * downfall, 1.0F, 0.0F);
            Rule rule = this.rules.stream().filter(each -> each.match.matches(biome)).findFirst().orElse(null);
            return rule == null ? new BiomeClouds(own, rains, this.color) : new BiomeClouds(rule.climate.or(own), rains, rule.color == null ? this.color : rule.color);
        }

        String describe() {
            return String.format(Locale.ROOT, "layer %.0f to %.0f, wind %.1f blocks a second toward %.0f, %d biome rules", this.base, this.top, this.windSpeed,
                    this.windHeading, this.rules.size());
        }
    }

    static CloudConfig read(JsonEntry builtIn, JsonEntry own) {
        return new CloudConfig(DimensionSettings.read(builtIn, own, (below, entry) -> (below == null ? new Profile() : below).with(entry), Profile::withoutRules));
    }

    /** What the settings name that a world doesn't have. */
    List<String> notHere(Level level) {
        return this.dimensions.notHere(level, this.dimensions.byDimension().values().stream().flatMap(profile -> profile.rules.stream()).map(Rule::match).toList());
    }
}
