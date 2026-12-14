package com.rinkynooble.shaderscompanion.client.fog;

import com.rinkynooble.shaderscompanion.client.game.ClientCalls;
import com.rinkynooble.shaderscompanion.client.world.WorldClock;
import com.rinkynooble.shaderscompanion.compat.LevelCalls;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/** What the fog makes of the hour and the rain: how much of a layer there is now, and how much of the rain falls at the camera. */
final class FogWeather {
    /** Seconds in which the ground gets wet in rain, and dries after it. */
    private static final double WETTING = 40.0;
    private static final double DRYING = 150.0;
    /** Seconds in which the rain at the camera follows the map, and how far the camera may move in a frame before it is taken over. */
    private static final double RAIN_EASE = 0.5;
    private static final double RAIN_JUMP = 32.0;
    /** The time of day where it never changes: shortly after sunrise. */
    private static final float FIXED_TIME = 0.77F;

    private float rain;
    private float thunder;
    private float time;
    /** How wet the ground is from rain, 0 to 1 (NaN: take the rain's as it is). */
    private double wetness = Double.NaN;
    private double lastSeconds;
    /** The share of the rain that falls at the camera (NaN: not known), and where the camera was then. */
    private float rainHere = Float.NaN;
    private double rainX;
    private double rainZ;

    /** Each frame, after the ground map's. */
    void update(ClientLevel level, Vec3 camera, float partialTick) {
        double seconds = WorldClock.seconds();
        double elapsed = Math.max(0.0, Math.min(1.0, seconds - this.lastSeconds));
        this.lastSeconds = seconds;
        this.rain = level.getRainLevel(partialTick);
        this.thunder = level.getThunderLevel(partialTick);
        this.time = level.dimensionType().hasFixedTime() ? FIXED_TIME : ClientCalls.timeOfDay(level, partialTick);
        if (Double.isNaN(this.wetness)) {
            this.wetness = this.rain;
        }
        this.wetness += (this.rain - this.wetness) * (1.0 - Math.exp(-elapsed / (this.rain > this.wetness ? WETTING : DRYING)));
        // The map changes in steps as land becomes known: worked off, unless the camera was moved elsewhere. NaN while it
        // doesn't hold the land there yet
        float there = FogGround.rainAt(camera.x, camera.z);
        boolean jumped = Math.hypot(camera.x - this.rainX, camera.z - this.rainZ) > RAIN_JUMP;
        this.rainHere = Float.isNaN(this.rainHere) || jumped ? there : this.rainHere + (there - this.rainHere) * (float) (1.0 - Math.exp(-elapsed / RAIN_EASE));
        this.rainX = camera.x;
        this.rainZ = camera.z;
    }

    float rain() {
        return this.rain;
    }

    float thunder() {
        return this.thunder;
    }

    float wetness() {
        return Double.isNaN(this.wetness) ? 0.0F : (float) this.wetness;
    }

    /** The share of the rain that falls at the camera, 0 to 1; NaN while the map doesn't know. */
    float rainHere() {
        return this.rainHere;
    }

    /**
     * How much of its fog a place or a layer has now where rain or snow falls, 0 to 1: the hour's share, at least the rain's,
     * and what wet ground gives off after it.
     */
    float amount(FogConfig.Hours hours) {
        return Math.max(this.amountInDry(hours), Math.max(hours.rain() * this.rain, hours.afterRain() * this.wetness() * (1.0F - this.rain)));
    }

    /** The same where rain never falls: the hour's share alone. */
    float amountInDry(FogConfig.Hours hours) {
        return atHour(hours, this.time);
    }

    /**
     * The share of an hour; {@code time} from 0 to 1 as {@link LevelCalls#timeOfDay}. Fog gathers through the night, is
     * thickest just after sunrise and burns off within about two hours (of 24) of sun.
     */
    static float atHour(FogConfig.Hours hours, float time) {
        float t = time - (float) Math.floor(time);
        if (t < 0.17F) {
            return hours.noon();
        }
        if (t < 0.25F) {
            return between((t - 0.17F) / 0.08F, hours.noon(), hours.dusk());
        }
        if (t < 0.4F) {
            return between((t - 0.25F) / 0.15F, hours.dusk(), hours.night());
        }
        if (t < 0.66F) {
            return hours.night();
        }
        if (t < 0.755F) {
            return between((t - 0.66F) / 0.095F, hours.night(), hours.dawn());
        }
        if (t < 0.785F) {
            return hours.dawn();
        }
        return t < 0.88F ? between((t - 0.785F) / 0.095F, hours.dawn(), hours.noon()) : hours.noon();
    }

    private static float between(float part, float from, float to) {
        return Mth.lerp(part * part * (3.0F - 2.0F * part), from, to);
    }
}
