package com.rinkynooble.shaderscompanion.client.far;

/**
 * Where the camera will be in a moment, so that a fast flight doesn't outrun the meshing: the resident set is worked out
 * for the whole stretch ahead ({@link #ahead}). The speed is measured over short spells; a jump (a teleport, another
 * world) counts as standing still.
 */
final class CameraLead {
    /** How far ahead, in seconds of flight, and at most in blocks. */
    static final double LEAD_SECONDS = 1.0;
    static final double MOST_LEAD = 160;
    /** The speed is taken anew after this long. */
    private static final long SPELL_NANOS = 100_000_000L;
    /** Blocks a second nothing that flies reaches: a jump. */
    private static final double JUMP_SPEED = 400;

    private double x;
    private double y;
    private double z;
    private long at;
    private double speedX;
    private double speedY;
    private double speedZ;

    /** The camera is here now (System.nanoTime). */
    void moved(double nowX, double nowY, double nowZ, long now) {
        if (at == 0) {
            start(nowX, nowY, nowZ, now);
            return;
        }
        if (now - at < SPELL_NANOS) {
            return;
        }
        double seconds = (now - at) / 1.0e9;
        double dx = (nowX - x) / seconds;
        double dy = (nowY - y) / seconds;
        double dz = (nowZ - z) / seconds;
        start(nowX, nowY, nowZ, now);
        if (FarCamera.distance(dx, dy, dz) < JUMP_SPEED) {
            speedX = dx;
            speedY = dy;
            speedZ = dz;
        }
    }

    private void start(double nowX, double nowY, double nowZ, long now) {
        x = nowX;
        y = nowY;
        z = nowZ;
        at = now;
        speedX = speedY = speedZ = 0;
    }

    /** A camera in the middle of the stretch from this one to where it will be, whose slack covers all of the stretch. */
    FarCamera ahead(FarCamera c) {
        double lead = FarCamera.distance(speedX, speedY, speedZ) * LEAD_SECONDS;
        if (lead < 1) {
            return c;
        }
        double half = LEAD_SECONDS / 2 * Math.min(1, MOST_LEAD / lead);
        return new FarCamera(c.x() + speedX * half, c.y() + speedY * half, c.z() + speedZ * half, c.k(), c.farRange(), c.renderDistance(), c.keepInside(),
                Math.min(lead, MOST_LEAD) / 2, c.room());
    }
}
