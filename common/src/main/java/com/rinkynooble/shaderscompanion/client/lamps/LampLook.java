package com.rinkynooble.shaderscompanion.client.lamps;

import com.rinkynooble.shaderscompanion.config.JsonEntry;
import java.util.List;
import java.util.Locale;

/**
 * How a lamp shines.
 *
 * @param cone     whether it shines one way; else all round, which isn't drawn yet
 * @param angle    degrees from the beam's middle to its edge
 * @param core     degrees from the middle to where it begins to fade
 * @param reach    blocks
 * @param color    linear red, green and blue
 * @param strength 1 is a normal lamp
 */
public record LampLook(boolean cone, float angle, float core, float reach, float[] color, float strength) {
    public static final float MOST_ANGLE = 75.0F;
    public static final float MOST_REACH = 256.0F;
    private static final float MOST_STRENGTH = 100.0F;
    private static final List<String> SHAPES = List.of("cone", "point");
    /** What a light in the file has where it says nothing. */
    static final LampLook PLAIN = new LampLook(true, 25.0F, 12.0F, 32.0F, new float[]{1.0F, 1.0F, 1.0F}, 1.0F);

    /** A light of the lights file; what it leaves out is as in {@code otherwise}. */
    static LampLook read(JsonEntry entry, LampLook otherwise) {
        String shape = entry.text("shape", otherwise.cone ? "cone" : "point").toLowerCase(Locale.ROOT);
        if (!SHAPES.contains(shape)) {
            entry.problem("shape must be one of " + String.join(", ", SHAPES) + " (cone used)");
            shape = "cone";
        } else if (shape.equals("point")) {
            entry.problem("lights of the shape point aren't drawn yet");
        }
        float angle = entry.number("angle", otherwise.angle, 1.0F, MOST_ANGLE);
        // An angle given without its core keeps the soft edge's share of the beam
        float core = entry.number("core", entry.has("angle") ? otherwise.core * angle / otherwise.angle : otherwise.core, 0.0F, MOST_ANGLE);
        if (core > angle) {
            entry.problem("core " + core + " is wider than angle " + angle + " (" + angle + " used)");
            core = angle;
        }
        return new LampLook(shape.equals("cone"), angle, core, entry.number("reach", otherwise.reach, 1.0F, MOST_REACH), entry.color("color", otherwise.color),
                entry.number("strength", otherwise.strength, 0.0F, MOST_STRENGTH));
    }

    /** From numbers another mod gives: put into their ranges; null for a light that can't shine. */
    static LampLook of(boolean cone, float angle, float core, float reach, int color, float strength) {
        if (!Float.isFinite(angle) || !Float.isFinite(core) || !Float.isFinite(reach) || !(strength > 0.0F) || !(reach > 0.0F)) {
            return null;
        }
        float edge = Math.max(1.0F, Math.min(MOST_ANGLE, angle));
        return new LampLook(cone, edge, Math.max(0.0F, Math.min(edge, core)), Math.max(1.0F, Math.min(MOST_REACH, reach)),
                new float[]{linear(color >> 16 & 255), linear(color >> 8 & 255), linear(color & 255)}, Math.min(MOST_STRENGTH, strength));
    }

    private static float linear(int srgb) {
        float value = srgb / 255.0F;
        return value <= 0.04045F ? value / 12.92F : (float) Math.pow((value + 0.055F) / 1.055F, 2.4F);
    }
}
