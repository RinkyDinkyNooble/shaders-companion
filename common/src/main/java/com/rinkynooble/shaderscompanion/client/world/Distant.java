package com.rinkynooble.shaderscompanion.client.world;

import java.util.List;
import java.util.function.Supplier;
import net.minecraft.world.entity.Entity;

/**
 * The entities to draw into the far terrain's picture: ones the server tells of from beyond what the game shows. Filled in
 * on the Minecraft versions that have it; elsewhere there are none.
 */
public final class Distant {
    /**
     * One of them, a stand-in that is in no level or the game's own entity.
     *
     * @param light  as entity renderers take it: block and sky light
     * @param ground the height it stands at when it, or what it rides, is on the ground; else NaN
     */
    public record Stand(Entity entity, int light, double ground) {
    }

    /** This frame's (render thread). */
    public static Supplier<List<Stand>> stands = List::of;
    /** What the server shows, for the status command; null where the Minecraft version has none. */
    public static Supplier<String> status = () -> null;

    private Distant() {
    }
}
