package com.rinkynooble.shaderscompanion.client.lamps;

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
    double distance(double cx, double cy, double cz) {
        double px = this.x - cx;
        double py = this.y - cy;
        double pz = this.z - cz;
        return Math.sqrt(px * px + py * py + pz * pz);
    }
}
