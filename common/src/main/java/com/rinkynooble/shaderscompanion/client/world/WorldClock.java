package com.rinkynooble.shaderscompanion.client.world;

import java.util.Locale;

/**
 * The world's own time in seconds, for what every player should see alike: the clouds' drift, in the shader pack
 * (uniform {@code scWorldClock}, API.md "World clock") and in the mod's own cloud field. It follows the game time, which
 * the server counts and sends to every client (it never stands still or jumps with the time of day, as {@code worldTime}
 * does when someone sleeps or sets the time), but runs on real time between those updates: the client counts 20 ticks a
 * second whatever the server manages, so on a slow server the game time is set back every second, and clouds following it
 * directly would twitch. Differences are worked off by running up to twice as fast or standing still; a large one (a new
 * world, a long freeze) is taken over at once. Render thread only.
 */
public final class WorldClock {
    /** The uniform starts over here (about 18 hours of world time), while a float still holds it to 1/256 of a second. */
    static final double WRAP = 65536.0;
    /** A difference above this many seconds isn't worked off but taken over. */
    private static final double JUMP = 5.0;
    /** Seconds in which most of a difference is worked off. */
    private static final double EASE = 2.0;

    private static Object world;
    private static double seconds;
    private static double error;
    private static long lastNanos;

    private WorldClock() {
    }

    /** Each frame before the world is drawn; {@code level} null without a world, {@code paused} while the game stands still. */
    public static void frame(Object level, long gameTime, float partialTick, boolean paused) {
        advance(level, (gameTime + (double) partialTick) / 20.0, paused, System.nanoTime());
    }

    /** The client's world unloads: no frame comes until the next one, and the clock mustn't keep it. */
    public static void forgetWorld() {
        world = null;
    }

    static void advance(Object level, double target, boolean paused, long nanos) {
        double elapsed = Math.min(Math.max(nanos - lastNanos, 0L) / 1.0e9, 1.0);
        lastNanos = nanos;
        if (level == null) {
            world = null;
            return;
        }
        error = target - seconds;
        if (level != world || Math.abs(error) > JUMP) {
            world = level;
            seconds = target;
            error = 0.0;
            return;
        }
        if (paused) {
            return;
        }
        double correction = (error - elapsed) * (1.0 - Math.exp(-elapsed / EASE));
        seconds += elapsed + Math.max(-elapsed, Math.min(elapsed, correction));
    }

    /** Seconds of world time, smooth from frame to frame. */
    public static double seconds() {
        return seconds;
    }

    /** The shader pack's uniform: the seconds modulo {@link #WRAP}, above 0 in a world, 0 without one. */
    public static float uniform() {
        return world == null ? 0.0F : (float) Math.max(seconds - WRAP * Math.floor(seconds / WRAP), 1.0e-3);
    }

    /** For the status line. */
    public static String status() {
        return world == null ? "no world loaded" : String.format(Locale.ROOT, "%.1f s of world time, %.2f s from the game's own count", seconds, error);
    }
}
