package com.rinkynooble.shaderscompanion.client.world;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * What blows air another way than it moves itself: a helicopter's rotor, which blows downwards whether the helicopter
 * hovers, climbs or sinks. A reader knows such entities of one mod ({@link #add}, at the client's start); it is asked anew
 * for every step of the fog's flow, so a source ends when its reader has no answer. Render thread only.
 */
public final class AirSources {
    /**
     * Air blown out of a level disc.
     *
     * @param at the disc's middle in the world
     * @param way where it blows, of length 1
     * @param speed how fast the air leaves the disc, in blocks a second
     * @param radius the disc's, in blocks
     * @param parts the share of the fog in the disc that goes in a step of the flow, 0 to 1
     */
    public record Source(Vec3 at, Vec3 way, double speed, double radius, double parts) {
    }

    @FunctionalInterface
    public interface Reader {
        /** The air an entity blows where it is drawn at this moment between two ticks, or null for none. */
        @Nullable Source read(Entity entity, float partialTick);
    }

    private static final List<Reader> readers = new ArrayList<>();
    private static boolean on = true;

    private AirSources() {
    }

    public static void add(Reader reader) {
        readers.add(reader);
    }

    /** The air an entity blows, or null. A reader that fails isn't asked again. */
    public static @Nullable Source of(Entity entity, float partialTick) {
        for (int i = 0; on && i < readers.size(); i++) {
            try {
                Source source = readers.get(i).read(entity, partialTick);
                if (source != null) {
                    return source;
                }
            } catch (RuntimeException | LinkageError e) {
                ShadersCompanion.LOGGER.warn("Shaders Companion: {} stopped after an error", readers.get(i).getClass().getSimpleName(), e);
                readers.remove(i--);
            }
        }
        return null;
    }

    /** {@code /shaderscompanion fog rotors}: until the game ends; returns what to say. */
    public static String toggle() {
        on = !on;
        return !on ? "Rotor wind off: helicopters move the fog as other vehicles do"
                : readers.isEmpty() ? "Rotor wind on, but no mod is installed whose helicopters it knows" : "Rotor wind on";
    }
}
