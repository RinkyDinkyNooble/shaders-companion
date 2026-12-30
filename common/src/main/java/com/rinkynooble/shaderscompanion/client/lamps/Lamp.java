package com.rinkynooble.shaderscompanion.client.lamps;

import net.minecraft.world.phys.Vec3;

/**
 * A lamp that shines in this frame.
 *
 * @param id   the same from frame to frame
 * @param held whether whom the camera looks through holds it before their own eyes: the pack leaves that hand unlit by it
 * @param own  whether it is the player's own, which comes before all others
 * @param x    where it is in the world
 * @param dx   the way it shines, one long; 0, 0, 0 for one that shines all round
 * @param flash whether it is there for a moment alone, as a gun's muzzle flash: it comes and goes without a fade
 */
public record Lamp(String id, boolean held, boolean own, double x, double y, double z, float dx, float dy, float dz, LampLook look, boolean flash) {
    /** A lamp there. {@code way}: the way it shines, one long, for one that shines one way. */
    static Lamp at(String id, boolean held, boolean own, Vec3 at, Vec3 way, LampLook look) {
        Vec3 to = look.cone() ? way : Vec3.ZERO;
        return new Lamp(id, held, own, at.x, at.y, at.z, (float) to.x, (float) to.y, (float) to.z, look, false);
    }

    /** A flash there: all round, whatever the shape of its light. */
    static Lamp flash(String id, boolean own, Vec3 at, LampLook look) {
        return new Lamp(id, false, own, at.x, at.y, at.z, 0.0F, 0.0F, 0.0F, look.round(), true);
    }

    double distance(double cx, double cy, double cz) {
        double px = this.x - cx;
        double py = this.y - cy;
        double pz = this.z - cz;
        return Math.sqrt(px * px + py * py + pz * pz);
    }
}
