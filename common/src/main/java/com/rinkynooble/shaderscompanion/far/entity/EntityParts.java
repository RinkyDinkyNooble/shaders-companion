package com.rinkynooble.shaderscompanion.far.entity;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import net.minecraft.world.entity.Entity;

/**
 * What a mod's entities show that Minecraft's own data doesn't hold: angles of turrets, wheels and rudders that each game
 * works out for itself in the entity's tick. The server reads them, the client puts them into the entity it draws far
 * away, which is never ticked. A reader is added at the start, on both sides, for each mod that needs one.
 */
public interface EntityParts {
    List<EntityParts> ALL = new CopyOnWriteArrayList<>();

    /** The name of the group its entities can be chosen by ({@link Choice}): "superbwarfare_vehicles". */
    String group();

    boolean has(Entity entity);

    /** Whether another mod shows entities of this kind from afar already: they are left to it. */
    boolean shownElsewhere();

    /** The parts of an entity of this kind (server; at most {@link DistantNet#MAX_PARTS}, always as many). */
    float[] read(Entity entity);

    /** Gives an entity its parts as they were a tick ago and as they are now (client). */
    void write(Entity entity, float[] before, float[] now);

    /** Whether a vehicle of this kind keeps this passenger out of sight (server). */
    boolean hides(Entity vehicle, Entity passenger);

    /** A passenger's seat, 0 to 255 (server). */
    int seat(Entity vehicle, Entity passenger);

    /** Tells a vehicle who sits where, without either entity noticing (client). */
    void sit(Entity vehicle, Entity passenger, int seat);

    /** The reader for an entity, or null. */
    static EntityParts of(Entity entity) {
        for (EntityParts parts : ALL) {
            if (parts.has(entity)) {
                return parts;
            }
        }
        return null;
    }
}
