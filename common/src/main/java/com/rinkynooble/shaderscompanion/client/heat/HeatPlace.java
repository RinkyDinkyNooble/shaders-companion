package com.rinkynooble.shaderscompanion.client.heat;

import com.rinkynooble.shaderscompanion.client.game.ClientCalls;
import com.rinkynooble.shaderscompanion.client.material.BlockHeat;
import com.rinkynooble.shaderscompanion.client.material.HeatReader;
import com.rinkynooble.shaderscompanion.compat.LevelCalls;
import java.util.Locale;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.tags.BiomeTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.phys.Vec3;

/**
 * How hot the place itself is, apart from its hot blocks: the ground under the open sky, which the sun heats and rain and
 * night cool, and in worlds under a ceiling with hot biomes (the Nether) the air everywhere. From an installed mod that
 * knows temperatures ({@link HeatReader}), else from the biomes around the camera. Eased, so a biome's border, a shower or
 * nightfall never shows as a step.
 */
final class HeatPlace {
    /** Open air of this many degrees Celsius begins to shimmer over the ground, and does fully from the second on. */
    private static final float WARM = 30.0F;
    private static final float HOT = 45.0F;
    /** From here on a place is hot by night too, and fully from the second on. */
    private static final float ALWAYS = 55.0F;
    private static final float SCORCHED = 90.0F;
    /** The same for a biome's temperature (a jungle has 0.95, a desert 2). */
    private static final float WARM_BIOME = 1.0F;
    private static final float HOT_BIOME = 1.8F;
    /** The sun's height (1 at noon) from which it heats the ground, and from which it does fully. */
    private static final float SUN_LOW = 0.05F;
    private static final float SUN_HIGH = 0.6F;
    /** What a mod's temperature counts without the sun on the ground. */
    private static final float BY_NIGHT = 0.2F;
    private static final double LOOK_SECONDS = 0.5;
    private static final double EASE_SECONDS = 3.0;
    /** Seconds in which rain cools the ground, and the sun dries it again. */
    private static final double WETTING = 8.0;
    private static final double DRYING = 60.0;
    /** Where the biomes are looked at, in blocks from the camera. */
    private static final int[] AROUND = {0, 0, 24, 0, -24, 0, 0, 24, 0, -24, 48, 48, -48, 48, 48, -48, -48, -48};

    private ClientLevel level;
    private double sinceLook;
    private double wet;
    private float biomes;
    /** The share of land around: hot water doesn't shimmer. */
    private float land = 1.0F;
    private float degrees = Float.NaN;
    private String from = "biomes";
    private boolean airless;
    private float ground;
    private float air;

    /** Another world: what is found there counts at once. */
    void forget() {
        this.level = null;
    }

    void update(ClientLevel world, Vec3 at, float rain, float partialTick, double passed) {
        boolean first = this.level != world;
        this.level = world;
        this.sinceLook += passed;
        if (first || this.sinceLook >= LOOK_SECONDS) {
            this.sinceLook = 0.0;
            this.look(world, BlockPos.containing(at));
        }
        this.wet = first ? rain : ease(this.wet, rain, passed, rain > this.wet ? WETTING : DRYING);
        boolean known = !Float.isNaN(this.degrees);
        float hot = this.airless ? 0.0F : known ? step(WARM, HOT, this.degrees) : this.biomes;
        boolean covered = world.dimensionType().hasCeiling();
        float sun = step(SUN_LOW, SUN_HIGH, Mth.cos(ClientCalls.timeOfDay(world, partialTick) * Mth.TWO_PI));
        float night = known ? Mth.lerp(step(ALWAYS, SCORCHED, this.degrees), BY_NIGHT, 1.0F) : 0.0F;
        float groundNow = covered ? 0.0F : hot * this.land * Mth.lerp(sun, night, 1.0F) * (1.0F - (float) this.wet);
        float airNow = covered ? hot : 0.0F;
        this.ground = first ? groundNow : (float) ease(this.ground, groundNow, passed, EASE_SECONDS);
        this.air = first ? airNow : (float) ease(this.air, airNow, passed, EASE_SECONDS);
    }

    private void look(ClientLevel world, BlockPos at) {
        float sum = 0.0F;
        int dry = 0;
        for (int i = 0; i < AROUND.length; i += 2) {
            Holder<Biome> biome = world.getBiome(at.offset(AROUND[i], 0, AROUND[i + 1]));
            dry += LevelCalls.isIn(biome, BiomeTags.IS_OCEAN) || LevelCalls.isIn(biome, BiomeTags.IS_RIVER) ? 0 : 1;
            sum += step(WARM_BIOME, HOT_BIOME, biome.value().getBaseTemperature());
        }
        this.biomes = sum / (AROUND.length / 2);
        this.land = dry / (AROUND.length / 2.0F);
        this.degrees = Float.NaN;
        this.from = "biomes";
        this.airless = false;
        for (HeatReader reader : BlockHeat.readers()) {
            try {
                this.airless |= reader.airless(world);
                float degreesHere = reader.outdoors(world, at);
                // The hottest answer counts: a planet's own temperature, or its biome's
                if (!Float.isNaN(degreesHere) && !(this.degrees >= degreesHere)) {
                    this.degrees = degreesHere;
                    this.from = reader.name();
                }
            } catch (RuntimeException | LinkageError e) {
                BlockHeat.drop(reader, e);
            }
        }
    }

    private static double ease(double value, double target, double passed, double seconds) {
        return value + (target - value) * (1.0 - Math.exp(-passed / seconds));
    }

    /** 0 at the first value, 1 at the second, smooth between. */
    static float step(float from, float to, float value) {
        float t = Mth.clamp((value - from) / (to - from), 0.0F, 1.0F);
        return t * t * (3.0F - 2.0F * t);
    }

    /** How hot the ground under the open sky is, 0 to 1. */
    float ground() {
        return this.ground;
    }

    /** How hot the air is everywhere, 0 to 1. */
    float air() {
        return this.air;
    }

    /** The world has no air: nothing shimmers. */
    boolean isAirless() {
        return this.airless;
    }

    String status() {
        return this.airless ? "no air here" : String.format(Locale.ROOT, "hot ground %.2f, hot air %.2f (%s)", this.ground, this.air,
                Float.isNaN(this.degrees) ? String.format(Locale.ROOT, "from the biomes, %.2f", this.biomes) : String.format(Locale.ROOT, "from %s, %.1f C", this.from, this.degrees));
    }
}
