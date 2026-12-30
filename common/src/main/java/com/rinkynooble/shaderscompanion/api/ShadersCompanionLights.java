package com.rinkynooble.shaderscompanion.api;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import org.jetbrains.annotations.ApiStatus;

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
 * What lights up for a moment, such as a shot or an explosion, is handed over once with {@link #flash}.
 * <p>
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
     * @param reach    blocks (1 to 256; to 64 for a light that shines all round)
     * @param color    0xRRGGBB
     * @param strength 1 is a normal lamp
     */
    public record Light(String id, double x, double y, double z, double dirX, double dirY, double dirZ, float angle, float core, float reach, int color,
                        float strength) {
    }

    /** A flash that began at {@code nanos} ({@link System#nanoTime}) and is over after {@code seconds}. */
    @ApiStatus.Internal
    public record Flash(Light light, double seconds, long nanos) {
    }

    private static final Map<String, Source> SOURCES = new ConcurrentHashMap<>();
    /** Those since the last frame. Where nobody draws them the newest stay, too old by the time somebody does. */
    private static final BlockingQueue<Flash> FLASHES = new ArrayBlockingQueue<>(64);
    private static final double LONGEST_FLASH = 5.0;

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

    /** A light that shines all round. Its shadows cost up to six times a cone's. */
    public static Light point(String id, double x, double y, double z, float reach, int color, float strength) {
        return new Light(id, x, y, z, 0.0, 0.0, 0.0, 180.0F, 180.0F, reach, color, strength);
    }

    /**
     * Lights up a place once: at full strength at first, then less and less until it is dark after {@code seconds} (5 at most).
     * A gun's shot takes about 0.08. From any thread.
     */
    public static void flash(double x, double y, double z, float reach, int color, float strength, double seconds) {
        if (seconds > 0.0) {
            long now = System.nanoTime();
            Flash flash = new Flash(point("flash", x, y, z, reach, color, strength), Math.min(LONGEST_FLASH, seconds), now);
            if (!FLASHES.offer(flash)) {
                FLASHES.poll();
                FLASHES.offer(flash);
            }
        }
    }

    /** The flashes since the last call, for Shaders Companion. */
    @ApiStatus.Internal
    public static List<Flash> takeFlashes() {
        List<Flash> flashes = new ArrayList<>();
        FLASHES.drainTo(flashes);
        return flashes;
    }

    /** Every source by its id, for Shaders Companion. */
    @ApiStatus.Internal
    public static Map<String, Source> sources() {
        return SOURCES;
    }
}
