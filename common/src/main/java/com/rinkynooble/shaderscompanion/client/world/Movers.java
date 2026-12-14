package com.rinkynooble.shaderscompanion.client.world;

import java.util.Comparator;
import java.util.List;
import java.util.function.ToDoubleFunction;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

/** Which entities count where only so many can: those that move the air or the clouds most, as seen from the camera. */
public final class Movers {
    /** Blocks: nearer ones count as this near. */
    private static final double NEAR = 4.0;

    private Movers() {
    }

    /** At most {@code most} of the entities: what the camera's entity is or rides first, then by how much they move for how far they are. */
    public static List<Entity> strongest(List<Entity> entities, int most, Entity viewer, Vec3 camera) {
        Entity own = viewer == null ? null : viewer.getRootVehicle();
        return strongest(entities, most, entity -> entity == own || entity == viewer ? Double.MAX_VALUE : strength(entity, camera));
    }

    /** At most {@code most} of the sources, by how much air they blow for how far they are. */
    public static List<AirSources.Source> strongest(List<AirSources.Source> sources, int most, Vec3 camera) {
        return strongest(sources, most, source -> source.speed() * source.radius() / Math.max(source.at().distanceTo(camera), NEAR));
    }

    static <T> List<T> strongest(List<T> all, int most, ToDoubleFunction<T> strength) {
        if (all.size() <= most) {
            return all;
        }
        record Weighed<T>(T one, double strength) {
        }
        return all.stream().map(one -> new Weighed<>(one, strength.applyAsDouble(one))).sorted(Comparator.comparingDouble(each -> -each.strength)).limit(most)
                .map(Weighed::one).toList();
    }

    private static double strength(Entity entity, Vec3 camera) {
        double moved = Math.sqrt(square(entity.getX() - entity.xo) + square(entity.getY() - entity.yo) + square(entity.getZ() - entity.zo));
        double away = Math.sqrt(square(entity.getX() - camera.x) + square(entity.getY() - camera.y) + square(entity.getZ() - camera.z));
        // (One that stands still counts as moving a block a second)
        return (moved + 0.05) * (entity.getBbWidth() + entity.getBbHeight()) / Math.max(away, NEAR);
    }

    private static double square(double v) {
        return v * v;
    }
}
