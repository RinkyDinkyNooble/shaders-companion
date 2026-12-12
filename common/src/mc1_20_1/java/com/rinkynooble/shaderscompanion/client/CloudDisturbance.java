package com.rinkynooble.shaderscompanion.client;

import java.nio.ShortBuffer;
import java.util.ArrayDeque;
import java.util.Arrays;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL44C;
import org.lwjgl.system.MemoryUtil;

/**
 * What entities carved out of the clouds (API.md, "Clouds", {@code clouds_disturb}): an RG16F volume of 2-block texels
 * in cloud space (world minus the wind's offset), 128 x 64 x 128 texels around the camera. A texel is its cloud-space
 * position / 2 modulo the size, so the window follows the camera (and the wind) without moving data. R is how much was
 * carved (0..1), G the clock (seconds modulo 4096) when it was carved: the pack fades the carving out over the profile's
 * heal time by itself, and the wake drifts with the cloud it cut, so a texel is written only when it is carved again.
 * <p>
 * Each client tick, every entity whose box reaches into the layer (base - 8 to top + 8) carves a capsule from where it
 * was last tick to where it is (both in the cloud space of their moment), radius {@code max(width, height) * 0.75 + 1}
 * blocks plus 0.05 times its speed in blocks a second: fully inside half the radius, fading to nothing at the radius. A
 * texel keeps the stronger of what is left of its old carving and the new one. The uncarved texels just outside a capsule
 * take its time too (with nothing carved), since the pack reads both channels filtered: a time of 0 there would age the
 * wake's edge by thousands of seconds and cut it off hard. Times are rounded down, never ahead of the clock. Slabs entering the window are cleared
 * (those nothing carved since they were last cleared are zero already and left alone); a 16-texel brick nothing carved
 * for longer than the heal time is cleared too (the clock wraps after 4096 seconds, which would bring an old wake
 * back); everything on a wind wrap, a new dimension, a config reload and a time jump. Changed boxes are uploaded on the
 * next frame.
 */
final class CloudDisturbance {
    static final int SX = 128;
    static final int SY = 64;
    static final int SZ = 128;
    static final float TEXEL = 2.0F;
    static final float CLOCK_PERIOD = 4096.0F;
    private static final int BRICK = 16;
    private static final int BX = SX / BRICK;
    private static final int BY = SY / BRICK;
    private static final int BZ = SZ / BRICK;
    /** A move longer than this in one tick is a teleport: only the end is carved. */
    private static final double TELEPORT = 16.0;
    private static final int BOXES_PER_FRAME = 96;
    /** Uncarved texels this far past a capsule's edge (blocks) take its time: every texel the filter reads beside a carved one. */
    private static final double RIM = TEXEL * 1.75;

    /** R, G per texel as half floats, x fastest, then y, then z (as the texture). */
    private static final short[] data = new short[SX * SY * SZ * 2];
    private static final double[] brickLatest = new double[BX * BY * BZ];
    private static final boolean[] brickUsed = new boolean[BX * BY * BZ];
    /** Per slot of each axis: whether a texel in that slab may be carved (false: all zero, nothing to clear). */
    private static final boolean[][] slabUsed = {new boolean[SX], new boolean[SY], new boolean[SZ]};
    /** Boxes to upload: slot x, y, z, sizes, and 1 for a box that is all zero (cleared on the GPU, no data sent). */
    private static final ArrayDeque<int[]> dirty = new ArrayDeque<>();
    private static boolean clearTexture = true;
    private static boolean placed;
    private static int centreX;
    private static int centreY;
    private static int centreZ;
    private static double lastTime = Double.NaN;
    private static ShortBuffer upload;
    /** Zeros for clearing boxes (the largest zero box is a slab across x and z). */
    private static ShortBuffer zeros;

    // For the status line
    static int stampsLastTick;
    static int entitiesLastTick;
    static long tickNanos;
    static int boxesLastFrame;
    static long stampsTotal;

    private CloudDisturbance() {
    }

    /** Everything uncarved (a new dimension, a reload, a wind wrap, a time jump). */
    static void clear() {
        Arrays.fill(data, (short) 0);
        Arrays.fill(brickUsed, false);
        for (boolean[] used : slabUsed) {
            Arrays.fill(used, false);
        }
        dirty.clear();
        clearTexture = true;
        placed = false;
    }

    /** The window's centre in cloud space, in blocks (texel corners). */
    static float centreX() {
        return centreX * TEXEL;
    }

    static float centreY() {
        return centreY * TEXEL;
    }

    static float centreZ() {
        return centreZ * TEXEL;
    }

    /**
     * Moves the window to the camera (in cloud space; height kept inside the layer as far as the window allows),
     * clearing the slabs that enter it (render thread).
     */
    static void place(double cloudX, double y, double cloudZ, float base, float top) {
        int x = (int) Math.floor(cloudX / TEXEL + 0.5);
        int z = (int) Math.floor(cloudZ / TEXEL + 0.5);
        int low = (int) Math.ceil((base - 8.0F) / TEXEL) + SY / 2;
        int high = (int) Math.floor((top + 8.0F) / TEXEL) - SY / 2;
        int yc = low > high ? (low + high) / 2 : Math.max(low, Math.min(high, (int) Math.floor(y / TEXEL + 0.5)));
        if (!placed || Math.abs(x - centreX) >= SX || Math.abs(yc - centreY) >= SY || Math.abs(z - centreZ) >= SZ) {
            if (placed) {
                clear();
            }
            placed = true;
            centreX = x;
            centreY = yc;
            centreZ = z;
            return;
        }
        // Texels entering along each axis: their slab of slots is cleared
        for (int t = Math.min(centreX, x) + SX / 2; t < Math.max(centreX, x) + SX / 2; t++) {
            clearSlab(0, Math.floorMod(t, SX));
        }
        centreX = x;
        for (int t = Math.min(centreY, yc) + SY / 2; t < Math.max(centreY, yc) + SY / 2; t++) {
            clearSlab(1, Math.floorMod(t, SY));
        }
        centreY = yc;
        for (int t = Math.min(centreZ, z) + SZ / 2; t < Math.max(centreZ, z) + SZ / 2; t++) {
            clearSlab(2, Math.floorMod(t, SZ));
        }
        centreZ = z;
    }

    private static void clearSlab(int axis, int slot) {
        if (!slabUsed[axis][slot]) {
            // Nothing was carved in it: it is all zero already (most slabs, as wakes are sparse)
            return;
        }
        slabUsed[axis][slot] = false;
        int[] box = axis == 0 ? new int[]{slot, 0, 0, 1, SY, SZ, 1} : axis == 1 ? new int[]{0, slot, 0, SX, 1, SZ, 1} : new int[]{0, 0, slot, SX, SY, 1, 1};
        for (int z = box[2]; z < box[2] + box[5]; z++) {
            for (int y = box[1]; y < box[1] + box[4]; y++) {
                int row = ((z * SY + y) * SX + box[0]) * 2;
                Arrays.fill(data, row, row + box[3] * 2, (short) 0);
            }
        }
        dirty.add(box);
    }

    /**
     * The client tick: every entity in the layer carves its way since the last tick. {@code offsetBefore} and
     * {@code offsetNow} are the wind's offsets at the last tick and now, {@code clock} the clock now (seconds modulo
     * 4096), {@code seconds} the game time in seconds.
     */
    static void tick(ClientLevel level, CloudConfig.Profile profile, double beforeX, double beforeZ, double nowX, double nowZ, float clock, double seconds) {
        long start = System.nanoTime();
        stampsLastTick = 0;
        entitiesLastTick = 0;
        if (!placed) {
            tickNanos = 0;
            return;
        }
        if (!Double.isNaN(lastTime) && (seconds < lastTime - 1.0 || seconds > lastTime + 600.0)) {
            clear();
            lastTime = seconds;
            tickNanos = System.nanoTime() - start;
            return;
        }
        lastTime = seconds;
        expire(seconds, profile.heal);
        if (profile.interact) {
            float lowest = profile.base - 8.0F;
            float highest = profile.top + 8.0F;
            for (Entity entity : level.entitiesForRendering()) {
                if (entity.isSpectator()) {
                    continue;
                }
                AABB box = entity.getBoundingBox();
                if (box.maxY < lowest || box.minY > highest) {
                    continue;
                }
                double half = entity.getBbHeight() * 0.5;
                double ax = entity.xo;
                double ay = entity.yo + half;
                double az = entity.zo;
                double bx = entity.getX();
                double by = entity.getY() + half;
                double bz = entity.getZ();
                double move = Math.sqrt((bx - ax) * (bx - ax) + (by - ay) * (by - ay) + (bz - az) * (bz - az));
                ax -= beforeX;
                az -= beforeZ;
                bx -= nowX;
                bz -= nowZ;
                if (move > TELEPORT) {
                    ax = bx;
                    ay = by;
                    az = bz;
                    move = 0.0;
                }
                // 0.05 x the speed in blocks a second: the move this tick (blocks a tick) x 20 x 0.05
                double radius = Math.max(entity.getBbWidth(), entity.getBbHeight()) * 0.75 + 1.0 + move;
                int carved = stamp(ax, ay, az, bx, by, bz, radius, clock, profile.heal, seconds);
                if (carved > 0) {
                    entitiesLastTick++;
                    stampsLastTick += carved;
                }
            }
        }
        stampsTotal += stampsLastTick;
        tickNanos = System.nanoTime() - start;
    }

    /** Carves a capsule; returns the texels written. */
    static int stamp(double ax, double ay, double az, double bx, double by, double bz, double radius, float clock, float heal, double seconds) {
        double rim = radius + RIM;
        int x0 = Math.max(centreX - SX / 2, (int) Math.floor((Math.min(ax, bx) - rim) / TEXEL));
        int x1 = Math.min(centreX + SX / 2 - 1, (int) Math.floor((Math.max(ax, bx) + rim) / TEXEL));
        int y0 = Math.max(centreY - SY / 2, (int) Math.floor((Math.min(ay, by) - rim) / TEXEL));
        int y1 = Math.min(centreY + SY / 2 - 1, (int) Math.floor((Math.max(ay, by) + rim) / TEXEL));
        int z0 = Math.max(centreZ - SZ / 2, (int) Math.floor((Math.min(az, bz) - rim) / TEXEL));
        int z1 = Math.min(centreZ + SZ / 2 - 1, (int) Math.floor((Math.max(az, bz) + rim) / TEXEL));
        if (x0 > x1 || y0 > y1 || z0 > z1) {
            return 0;
        }
        double dx = bx - ax;
        double dy = by - ay;
        double dz = bz - az;
        double length2 = dx * dx + dy * dy + dz * dz;
        double inner = radius * 0.5;
        short now = toHalfDown(clock);
        float stored = fromHalf(now);
        int written = 0;
        for (int tz = z0; tz <= z1; tz++) {
            int sz = Math.floorMod(tz, SZ);
            double pz = (tz + 0.5) * TEXEL - az;
            for (int ty = y0; ty <= y1; ty++) {
                int sy = Math.floorMod(ty, SY);
                double py = (ty + 0.5) * TEXEL - ay;
                for (int tx = x0; tx <= x1; tx++) {
                    double px = (tx + 0.5) * TEXEL - ax;
                    double t = length2 > 0.0 ? Math.max(0.0, Math.min(1.0, (px * dx + py * dy + pz * dz) / length2)) : 0.0;
                    double ex = px - dx * t;
                    double ey = py - dy * t;
                    double ez = pz - dz * t;
                    double distance = Math.sqrt(ex * ex + ey * ey + ez * ez);
                    if (distance >= rim) {
                        continue;
                    }
                    float strength = distance <= inner ? 1.0F : distance >= radius ? 0.0F : (float) (1.0 - smooth((distance - inner) / (radius - inner)));
                    int sx = Math.floorMod(tx, SX);
                    int i = ((sz * SY + sy) * SX + sx) * 2;
                    float carved = fromHalf(data[i]);
                    float age = Math.floorMod((int) Math.floor(stored - fromHalf(data[i + 1])), (int) CLOCK_PERIOD);
                    float left = carved * Math.max(0.0F, 1.0F - age / heal);
                    if (strength <= left + 1.0F / 512.0F && (left > 0.0F || data[i + 1] == now)) {
                        continue;
                    }
                    data[i] = toHalf(strength);
                    data[i + 1] = now;
                    int brick = ((sz / BRICK) * BY + sy / BRICK) * BX + sx / BRICK;
                    brickLatest[brick] = seconds;
                    brickUsed[brick] = true;
                    slabUsed[0][sx] = true;
                    slabUsed[1][sy] = true;
                    slabUsed[2][sz] = true;
                    written++;
                }
            }
        }
        if (written > 0) {
            addBox(x0, y0, z0, x1, y1, z1);
        }
        return written;
    }

    private static double smooth(double t) {
        return t * t * (3.0 - 2.0 * t);
    }

    /** Clears bricks nothing carved for longer than the heal time (and a little). */
    private static void expire(double seconds, float heal) {
        for (int b = 0; b < brickUsed.length; b++) {
            if (!brickUsed[b] || seconds - brickLatest[b] <= heal + 2.0) {
                continue;
            }
            brickUsed[b] = false;
            int bx = b % BX * BRICK;
            int by = b / BX % BY * BRICK;
            int bz = b / (BX * BY) * BRICK;
            for (int z = bz; z < bz + BRICK; z++) {
                for (int y = by; y < by + BRICK; y++) {
                    int row = ((z * SY + y) * SX + bx) * 2;
                    Arrays.fill(data, row, row + BRICK * 2, (short) 0);
                }
            }
            dirty.add(new int[]{bx, by, bz, BRICK, BRICK, BRICK, 1});
        }
    }

    /** A box in window texels (inclusive), split where it wraps, to upload. */
    private static void addBox(int x0, int y0, int z0, int x1, int y1, int z1) {
        int[] xs = pieces(x0, x1, SX);
        int[] ys = pieces(y0, y1, SY);
        int[] zs = pieces(z0, z1, SZ);
        for (int a = 0; a < xs.length; a += 2) {
            for (int b = 0; b < ys.length; b += 2) {
                for (int c = 0; c < zs.length; c += 2) {
                    dirty.add(new int[]{xs[a], ys[b], zs[c], xs[a + 1], ys[b + 1], zs[c + 1], 0});
                }
            }
        }
    }

    /** Start and length of the one or two runs of slots a run of texels covers. */
    private static int[] pieces(int first, int last, int size) {
        int start = Math.floorMod(first, size);
        int length = last - first + 1;
        if (start + length <= size) {
            return new int[]{start, length};
        }
        return new int[]{start, size - start, 0, start + length - size};
    }

    /** Whether anything waits to be uploaded. */
    static boolean pending() {
        return clearTexture || !dirty.isEmpty();
    }

    /** Uploads the changed boxes (render thread; the caller restores the 3D binding). */
    static void upload(int texture) {
        boxesLastFrame = 0;
        GL11C.glBindTexture(GL12C.GL_TEXTURE_3D, texture);
        if (clearTexture) {
            clearTexture = false;
            dirty.clear();
            if (Gl.hasClearTexImage()) {
                GL44C.glClearTexImage(texture, 0, GL30C.GL_RG, GL30C.GL_HALF_FLOAT, (ShortBuffer) null);
            } else {
                ShortBuffer zeros = MemoryUtil.memCallocShort(SX * SY * 2);
                try {
                    for (int z = 0; z < SZ; z++) {
                        GL12C.glTexSubImage3D(GL12C.GL_TEXTURE_3D, 0, 0, 0, z, SX, SY, 1, GL30C.GL_RG, GL30C.GL_HALF_FLOAT, zeros);
                    }
                } finally {
                    MemoryUtil.memFree(zeros);
                }
            }
            boxesLastFrame++;
        }
        for (int[] box; boxesLastFrame < BOXES_PER_FRAME && (box = dirty.poll()) != null; ) {
            if (box[6] == 1) {
                clearBox(box);
                boxesLastFrame++;
                continue;
            }
            int count = box[3] * box[4] * box[5] * 2;
            if (upload == null || upload.capacity() < count) {
                if (upload != null) {
                    MemoryUtil.memFree(upload);
                }
                upload = MemoryUtil.memAllocShort(Math.max(count, SX * SZ * 2));
            }
            upload.clear();
            for (int z = box[2]; z < box[2] + box[5]; z++) {
                for (int y = box[1]; y < box[1] + box[4]; y++) {
                    upload.put(data, ((z * SY + y) * SX + box[0]) * 2, box[3] * 2);
                }
            }
            upload.flip();
            GL12C.glTexSubImage3D(GL12C.GL_TEXTURE_3D, 0, box[0], box[1], box[2], box[3], box[4], box[5], GL30C.GL_RG, GL30C.GL_HALF_FLOAT, upload);
            boxesLastFrame++;
        }
    }

    /**
     * Zeroes a box of the texture from a buffer of zeros (texture bound). glClearTexSubImage cost 2 to 3 ms of the render
     * thread a call on the dev machine's driver after the stamps' uploads; this costs a few microseconds.
     */
    private static void clearBox(int[] box) {
        if (zeros == null) {
            zeros = MemoryUtil.memCallocShort(SX * SZ * 2);
        }
        zeros.clear().limit(box[3] * box[4] * box[5] * 2);
        GL12C.glTexSubImage3D(GL12C.GL_TEXTURE_3D, 0, box[0], box[1], box[2], box[3], box[4], box[5], GL30C.GL_RG, GL30C.GL_HALF_FLOAT, zeros);
    }

    /**
     * The slice at a cloud-space height for a picture: 2 x 128 by 128, left what was carved, right what is left of it now
     * (ABGR ints, the window's lowest corner at the top left).
     */
    static int[] picture(double y, float clock, float heal) {
        int ty = Math.floorMod((int) Math.floor(y / TEXEL), SY);
        int[] pixels = new int[SX * 2 * SZ];
        float stored = fromHalf(toHalfDown(clock));
        for (int z = 0; z < SZ; z++) {
            int sz = Math.floorMod(centreZ - SZ / 2 + z, SZ);
            for (int x = 0; x < SX; x++) {
                int sx = Math.floorMod(centreX - SX / 2 + x, SX);
                int i = ((sz * SY + ty) * SX + sx) * 2;
                float carved = fromHalf(data[i]);
                float age = Math.floorMod((int) Math.floor(stored - fromHalf(data[i + 1])), (int) CLOCK_PERIOD);
                float left = carved * Math.max(0.0F, 1.0F - age / heal);
                int a = Math.round(Math.min(1.0F, carved) * 255.0F);
                int b = Math.round(Math.min(1.0F, left) * 255.0F);
                pixels[z * SX * 2 + x] = 0xFF000000 | a << 16 | a << 8 | a;
                pixels[z * SX * 2 + SX + x] = 0xFF000000 | b << 16 | b << 8 | b;
            }
        }
        return pixels;
    }

    /** Texels carved now (R above zero), for the checks. */
    static int carvedTexels() {
        int count = 0;
        for (int i = 0; i < data.length; i += 2) {
            if (data[i] != 0) {
                count++;
            }
        }
        return count;
    }

    // Half floats (values from 0 to 65504; Java 17 has no conversion of its own)

    static short toHalf(float value) {
        if (!(value > 0.0F)) {
            return 0;
        }
        if (value >= 65504.0F) {
            return (short) 0x7BFF;
        }
        if (value < 6.103515625e-5F) {
            return (short) Math.round(value / 5.9604645e-8F);
        }
        int bits = Float.floatToIntBits(value);
        int exponent = ((bits >>> 23) & 0xFF) - 127 + 15;
        int mantissa = bits & 0x7FFFFF;
        int half = exponent << 10 | mantissa >>> 13;
        // Round to nearest (a carry into the exponent is right)
        half += (mantissa >>> 12) & 1;
        return (short) Math.min(half, 0x7BFF);
    }

    /** The largest half float not above a value of at least 0. */
    static short toHalfDown(float value) {
        short half = toHalf(value);
        return half > 0 && fromHalf(half) > value ? (short) (half - 1) : half;
    }

    static float fromHalf(short half) {
        int bits = half & 0xFFFF;
        int exponent = bits >>> 10 & 0x1F;
        int mantissa = bits & 0x3FF;
        float magnitude = exponent == 0 ? mantissa * 5.9604645e-8F : (float) Math.scalb(1.0 + mantissa / 1024.0, exponent - 15);
        return (bits & 0x8000) != 0 ? -magnitude : magnitude;
    }
}
