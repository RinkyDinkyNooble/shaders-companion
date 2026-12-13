package com.rinkynooble.shaderscompanion.client.far;

/**
 * One cascade of the far shadow map as last drawn: an orthographic view along the light around the camera of that time,
 * its centre snapped to the cascade's texel grid in the light's plane, so a cascade drawn again after the camera moved
 * has the same texels and shadows don't swim. Numbers only.
 * <p>
 * The light is three rows of three: the light space's x and y in the map's plane and its z, towards the light, in world
 * space.
 */
final class ShadowCascade {
    /** It is redrawn once the camera has moved this share of its reach (it holds that much more). */
    private static final double MOVE_SHARE = 1.0 / 8.0;
    /** The light's turn between redraws: a shadow of a caster this high above its receiver moves at most half a texel. */
    private static final double CASTER_HEIGHT = 64.0;
    /** The light turning more than this (radians) means the sun and the moon changed places. */
    private static final double FLIP = Math.toRadians(10.0);

    private final double mostReach;
    private final int uploadFrames;

    private boolean valid;
    /** Part of it is missing. */
    private boolean incomplete;
    private final double[] light = new double[9];
    private double cameraX;
    private double cameraY;
    private double cameraZ;
    /** The camera's light-space x and y less the snapped centre. */
    private double offsetX;
    private double offsetY;
    /** Half the cascade's side, and half its depth. */
    private double extent;
    private double depthHalf;
    private long drawnFrame;
    private long uploadsAt;

    /**
     * @param mostReach    how far around the camera it holds at most, in blocks in the light's plane (no more than the far range)
     * @param uploadFrames the frames after which it is redrawn for newly uploaded meshes
     */
    ShadowCascade(double mostReach, int uploadFrames) {
        this.mostReach = mostReach;
        this.uploadFrames = uploadFrames;
    }

    /** Whether it has been drawn and can be read. */
    boolean valid() {
        return valid;
    }

    void forget() {
        valid = false;
    }

    /** Not all of what it was last drawn with got there: it can be read, but is drawn again soon. */
    void incomplete() {
        incomplete = true;
    }

    private double extent(int range) {
        return Math.min(mostReach, range) * (1.0 + MOVE_SHARE);
    }

    /** The angle the light has turned since it was drawn. */
    private double turn(double[] now) {
        double dot = light[6] * now[6] + light[7] * now[7] + light[8] * now[8];
        return Math.acos(Math.max(-1.0, Math.min(1.0, dot)));
    }

    /** Whether it was drawn for the other of the sun and the moon. */
    boolean flipped(double[] now) {
        return valid && turn(now) > FLIP;
    }

    /** Why it should be redrawn, or null. */
    String due(double[] now, double x, double y, double z, int range, int size, long frame, long uploads) {
        if (!valid) {
            return "new";
        }
        if (incomplete) {
            return "incomplete";
        }
        if (FarCamera.distance(x - cameraX, y - cameraY, z - cameraZ) > Math.min(mostReach, range) * MOVE_SHARE) {
            return "moved";
        }
        // The light's elevation sets how far a shadow moves on the ground as it turns
        double texel = 2.0 * extent(range) / size;
        if (turn(now) > 0.5 * texel * Math.max(Math.abs(now[7]), 0.05) / CASTER_HEIGHT) {
            return "light";
        }
        return uploads != uploadsAt && frame - drawnFrame >= uploadFrames ? "meshes" : null;
    }

    /** Frames since it was drawn; the most there are while it never was. */
    long age(long frame) {
        return valid ? frame - drawnFrame : Long.MAX_VALUE;
    }

    /** Places it around the camera for a redraw; it is valid from here on. */
    void place(double[] now, double x, double y, double z, int range, int size, long frame, long uploads) {
        extent = extent(range);
        double texel = 2.0 * extent / size;
        double lightX = now[0] * x + now[1] * y + now[2] * z;
        double lightY = now[3] * x + now[4] * y + now[5] * z;
        offsetX = lightX - Math.rint(lightX / texel) * texel;
        offsetY = lightY - Math.rint(lightY / texel) * texel;
        // Every caster within the far range of the camera, along the light both ways
        depthHalf = range * 1.05 + 384.0;
        System.arraycopy(now, 0, light, 0, 9);
        cameraX = x;
        cameraY = y;
        cameraZ = z;
        drawnFrame = frame;
        uploadsAt = uploads;
        valid = true;
        incomplete = false;
    }

    /** The four planes of its sides for camera-relative positions (inside where dot(xyz, p) + w >= 0). */
    float[] sides() {
        return new float[]{
                (float) light[0], (float) light[1], (float) light[2], (float) (offsetX + extent),
                (float) -light[0], (float) -light[1], (float) -light[2], (float) (extent - offsetX),
                (float) light[3], (float) light[4], (float) light[5], (float) (offsetY + extent),
                (float) -light[3], (float) -light[4], (float) -light[5], (float) (extent - offsetY)};
    }

    /**
     * Camera-relative positions to its clip space, column by column: x and y over the extent from the snapped centre, z
     * along the light over the depth range (towards the light is nearer).
     */
    float[] matrix() {
        double e = extent;
        double h = depthHalf;
        return new float[]{
                (float) (light[0] / e), (float) (light[3] / e), (float) (-light[6] / h), 0.0F,
                (float) (light[1] / e), (float) (light[4] / e), (float) (-light[7] / h), 0.0F,
                (float) (light[2] / e), (float) (light[5] / e), (float) (-light[8] / h), 0.0F,
                (float) (offsetX / e), (float) (offsetY / e), 0.0F, 1.0F};
    }

    /**
     * The face directions (a bit per Minecraft Direction: down, up, north, south, west, east) that look away from the
     * light; faces edge-on to it are left out (they cover no texel).
     */
    int backFaces() {
        double[] facing = {-light[7], light[7], -light[8], light[8], -light[6], light[6]};
        int mask = 0;
        for (int d = 0; d < 6; d++) {
            if (facing[d] < -1e-4) {
                mask |= 1 << d;
            }
        }
        return mask;
    }

    /** How much its depth, 0 to 1, changes a block. */
    double depthPerBlock() {
        return 0.5 / depthHalf;
    }

    /** A texel's size in blocks. */
    double texelBlocks(int size) {
        return 2.0 * extent / size;
    }

    /**
     * Writes three rows that map positions relative to a later camera to its coordinates (u and v from 0 to 1 within it)
     * and its depth (0 at the light's end).
     */
    void writeRows(float[] out, int at, double x, double y, double z) {
        double dx = x - cameraX;
        double dy = y - cameraY;
        double dz = z - cameraZ;
        double[] scale = {0.5 / extent, 0.5 / extent, -0.5 / depthHalf};
        double[] offset = {offsetX, offsetY, 0.0};
        for (int row = 0; row < 3; row++) {
            double along = light[row * 3] * dx + light[row * 3 + 1] * dy + light[row * 3 + 2] * dz;
            for (int i = 0; i < 3; i++) {
                out[at + row * 4 + i] = (float) (light[row * 3 + i] * scale[row]);
            }
            out[at + row * 4 + 3] = (float) (0.5 + scale[row] * (along + offset[row]));
        }
    }
}
