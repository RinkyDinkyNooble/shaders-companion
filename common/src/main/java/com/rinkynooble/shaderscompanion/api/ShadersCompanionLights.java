package com.rinkynooble.shaderscompanion.api;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Lights other mods hand to Shaders Companion, which a shader pack that reads them (ABZA Shader) draws with shadows and in
 * reflections. For the client only.
 * <p>
 * A mod registers a source once. It is asked for its lights each frame before the world is drawn, on the render thread, so
 * they follow what they belong to and nothing has to be taken back: a light that isn't in the list is off.
 * <pre>{@code
 * ShadersCompanionLights.register("mymod:lamps", partialTick -> List.of(
 *         ShadersCompanionLights.cone("mymod:lamps/1", x, y, z, dx, dy, dz, 25, 12, 32, 0xFFF2BF, 1)));
 * }</pre>
 * From KubeJS: {@code Java.loadClass('com.rinkynooble.shaderscompanion.api.ShadersCompanionLights')}.
 */
public final class ShadersCompanionLights {
    /** Who is asked for lights each frame. */
    @FunctionalInterface
    public interface Source {
        /** The lights now, {@code partialTick} (0 to 1) of the way into this tick; an empty list or null for none. */
        List<Light> lights(float partialTick);
    }

    /**
     * One light.
     *
     * @param id       the same from frame to frame, and no other light's
     * @param x        where it is in the world, in blocks
     * @param dirX     the way it shines, of any length; 0, 0, 0 for a light that shines all round
     * @param angle    degrees from the beam's middle to its edge (1 to 75)
     * @param core     degrees from the middle to where it begins to fade
     * @param reach    blocks (1 to 256)
     * @param color    0xRRGGBB
     * @param strength 1 is a normal lamp
     */
    public record Light(String id, double x, double y, double z, double dirX, double dirY, double dirZ, float angle, float core, float reach, int color,
                        float strength) {
    }

    private static final Map<String, Source> SOURCES = new ConcurrentHashMap<>();

    private ShadersCompanionLights() {
    }

    /** Asks {@code source} each frame from now on; one registered under the same id before is replaced. */
    public static void register(String id, Source source) {
        SOURCES.put(Objects.requireNonNull(id, "id"), Objects.requireNonNull(source, "source"));
    }

    public static void unregister(String id) {
        SOURCES.remove(id);
    }

    /** A light that shines one way, with a soft edge between {@code core} and {@code angle}. */
    public static Light cone(String id, double x, double y, double z, double dirX, double dirY, double dirZ, float angle, float core, float reach, int color,
                             float strength) {
        return new Light(id, x, y, z, dirX, dirY, dirZ, angle, core, reach, color, strength);
    }

    /** A light that shines all round. Not drawn yet. */
    public static Light point(String id, double x, double y, double z, float reach, int color, float strength) {
        return new Light(id, x, y, z, 0.0, 0.0, 0.0, 180.0F, 180.0F, reach, color, strength);
    }

    /** Every source by its id, for Shaders Companion. */
    public static Map<String, Source> sources() {
        return SOURCES;
    }
}
