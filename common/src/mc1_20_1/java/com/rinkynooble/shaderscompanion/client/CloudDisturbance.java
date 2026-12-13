package com.rinkynooble.shaderscompanion.client;

import java.nio.ShortBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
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
 * wake's edge by thousands of seconds and cut it off hard. Times are rounded down, never ahead of the clock. What lies
 * in the slabs that enter the window is cleared; what has healed is too, a brick a tick (the clock wraps after 4096
 * seconds, which would bring an old wake back); everything on a wind wrap, another wind, a new
 * dimension and a time jump. Each {@link #BRICK}-texel brick remembers the box of its texels that changed, which goes up in
 * the next frames: a brick waits once, however often it changes.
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
    private static final int BRICKS = BX * BY * BZ;
    /** A move longer than this in one tick is a teleport: only the end is carved. */
    private static final double TELEPORT = 16.0;
    /** Bricks uploaded a frame at most, the longest waiting first. */
    private static final int BRICKS_PER_FRAME = 64;
    /** Entities that carve in a tick at most. */
    private static final int MOST_ENTITIES = 96;
    /** Uncarved texels this far past a capsule's edge (blocks) take its time: every texel the filter reads beside a carved one. */
    private static final double RIM = TEXEL * 1.75;

    /** R, G per texel as half floats, x fastest, then y, then z (as the texture). */
    static final short[] data = new short[SX * SY * SZ * 2];
    /** Per brick whether anything in it may be carved (false: all zero), and the one whose healed texels were cleared last. */
    private static final boolean[] brickUsed = new boolean[BRICKS];
    private static int healed;
    /** Per brick, its changed texels: the lowest on x, y and z, then the highest, within the brick. */
    private static final int[] changed = new int[BRICKS * 6];
    /** The bricks with changed texels, in the order they changed first. */
    private static final int[] waiting = new int[BRICKS];
    private static final boolean[] isWaiting = new boolean[BRICKS];
    private static int waitingCount;
    private static boolean clearTexture = true;
    private static boolean placed;
    private static int centreX;
    private static int centreY;
    private static int centreZ;
    private static double lastTime = Double.NaN;
    private static ShortBuffer upload;

    // For the status line
    static int stampsLastTick;
    static int entitiesLastTick;
    static long tickNanos;
    static int bricksLastFrame;

    private CloudDisturbance() {
    }

    /** Everything uncarved (a new dimension, another wind, a wind wrap, a time jump). */
    static void clear() {
        Arrays.fill(data, (short) 0);
        Arrays.fill(brickUsed, false);
        Arrays.fill(isWaiting, false);
        waitingCount = 0;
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

    /** A slab of texels that enters the window holds what left it on the other side: uncarved where something was. */
    private static void clearSlab(int axis, int slot) {
        int[] size = {SX, SY, SZ};
        int[] from = new int[3];
        for (from[2] = 0; from[2] < SZ; from[2] += BRICK) {
            for (from[1] = 0; from[1] < SY; from[1] += BRICK) {
                for (from[0] = 0; from[0] < SX; from[0] += BRICK) {
                    if (slot >= from[axis] && slot < from[axis] + BRICK && brickUsed[brick(from[0], from[1], from[2])]) {
                        int[] at = from.clone();
                        int[] to = {at[0] + BRICK - 1, at[1] + BRICK - 1, at[2] + BRICK - 1};
                        at[axis] = slot;
                        to[axis] = slot;
                        zero(at, to);
                    }
                }
            }
        }
    }

    /** Uncarves a box of texels within one brick, both ends in it. */
    private static void zero(int[] at, int[] to) {
        for (int z = at[2]; z <= to[2]; z++) {
            for (int y = at[1]; y <= to[1]; y++) {
                int row = (z * SY + y) * SX;
                Arrays.fill(data, (row + at[0]) * 2, (row + to[0] + 1) * 2, (short) 0);
            }
        }
        change(at[0], at[1], at[2]);
        change(to[0], to[1], to[2]);
    }

    private static int brick(int x, int y, int z) {
        return ((z / BRICK) * BY + y / BRICK) * BX + x / BRICK;
    }

    /** A texel changed: its brick's box takes it in. */
    private static void change(int x, int y, int z) {
        int brick = brick(x, y, z);
        int at = brick * 6;
        if (!isWaiting[brick]) {
            isWaiting[brick] = true;
            waiting[waitingCount++] = brick;
            Arrays.fill(changed, at, at + 3, BRICK);
            Arrays.fill(changed, at + 3, at + 6, -1);
        }
        changed[at] = Math.min(changed[at], x % BRICK);
        changed[at + 1] = Math.min(changed[at + 1], y % BRICK);
        changed[at + 2] = Math.min(changed[at + 2], z % BRICK);
        changed[at + 3] = Math.max(changed[at + 3], x % BRICK);
        changed[at + 4] = Math.max(changed[at + 4], y % BRICK);
        changed[at + 5] = Math.max(changed[at + 5], z % BRICK);
    }

    /**
     * The client tick: every entity in the layer carves its way since the last tick, or in a crowd the {@link #MOST_ENTITIES}
     * that show most from the camera. {@code before} and {@code now} are the wind's offsets {x, z} at the last tick and now,
     * {@code clock} the clock now (seconds modulo 4096), {@code seconds} the game time in seconds.
     */
    static void tick(ClientLevel level, CloudConfig.Profile profile, Entity viewer, Vec3 camera, double[] before, double[] now, float clock, double seconds) {
        long start = System.nanoTime();
        stampsLastTick = 0;
        entitiesLastTick = 0;
        if (placed) {
            if (!Double.isNaN(lastTime) && (seconds < lastTime - 1.0 || seconds > lastTime + 600.0)) {
                clear();
            } else {
                clearHealed(clock, profile.heal);
                if (profile.interact) {
                    carve(level, profile, viewer, camera, before, now, clock);
                }
            }
            lastTime = seconds;
        }
        tickNanos = System.nanoTime() - start;
    }

    private static void carve(ClientLevel level, CloudConfig.Profile profile, Entity viewer, Vec3 camera, double[] before, double[] now, float clock) {
        List<Entity> inLayer = new ArrayList<>();
        for (Entity entity : level.entitiesForRendering()) {
            AABB box = entity.getBoundingBox();
            if (!entity.isSpectator() && box.maxY >= profile.base - 8.0F && box.minY <= profile.top + 8.0F) {
                inLayer.add(entity);
            }
        }
        for (Entity entity : Movers.strongest(inLayer, MOST_ENTITIES, viewer, camera)) {
            double half = entity.getBbHeight() * 0.5;
            Vec3 from = new Vec3(entity.xo, entity.yo + half, entity.zo);
            Vec3 to = new Vec3(entity.getX(), entity.getY() + half, entity.getZ());
            double move = from.distanceTo(to);
            // 0.05 x the speed in blocks a second: the move this tick (blocks a tick) x 20 x 0.05
            double radius = Math.max(entity.getBbWidth(), entity.getBbHeight()) * 0.75 + 1.0 + (move > TELEPORT ? 0.0 : move);
            to = to.subtract(now[0], 0.0, now[1]);
            from = move > TELEPORT ? to : from.subtract(before[0], 0.0, before[1]);
            int carved = stamp(from.x, from.y, from.z, to.x, to.y, to.z, radius, clock, profile.heal);
            entitiesLastTick += carved > 0 ? 1 : 0;
            stampsLastTick += carved;
        }
    }

    /** Carves a capsule; returns the texels written. */
    static int stamp(double ax, double ay, double az, double bx, double by, double bz, double radius, float clock, float heal) {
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
                    float left = left(i, stored, heal);
                    if (strength <= left + 1.0F / 512.0F && (left > 0.0F || data[i + 1] == now)) {
                        continue;
                    }
                    data[i] = toHalf(strength);
                    data[i + 1] = now;
                    brickUsed[brick(sx, sy, sz)] = true;
                    change(sx, sy, sz);
                    written++;
                }
            }
        }
        return written;
    }

    private static double smooth(double t) {
        return t * t * (3.0 - 2.0 * t);
    }

    /** What is left of a texel's carving, by the clock rounded as the stored times are. */
    private static float left(int i, float clock, float heal) {
        return fromHalf(data[i]) * Math.max(0.0F, 1.0F - age(i, clock) / heal);
    }

    /** Whole seconds since a texel was carved. */
    private static float age(int i, float clock) {
        return Math.floorMod((int) Math.floor(clock - fromHalf(data[i + 1])), (int) CLOCK_PERIOD);
    }

    /** Clears what has healed in the next brick in turn that holds anything. */
    static void clearHealed(float clock, float heal) {
        int brick = healed;
        do {
            brick = (brick + 1) % BRICKS;
        } while (!brickUsed[brick] && brick != healed);
        healed = brick;
        if (!brickUsed[brick]) {
            return;
        }
        float stored = fromHalf(toHalfDown(clock));
        boolean used = false;
        int x0 = brick % BX * BRICK;
        int y0 = brick / BX % BY * BRICK;
        int z0 = brick / (BX * BY) * BRICK;
        for (int z = z0; z < z0 + BRICK; z++) {
            for (int y = y0; y < y0 + BRICK; y++) {
                for (int x = x0; x < x0 + BRICK; x++) {
                    int i = ((z * SY + y) * SX + x) * 2;
                    if (data[i] == 0 && data[i + 1] == 0) {
                        continue;
                    }
                    if (age(i, stored) > heal + 2.0F) {
                        data[i] = 0;
                        data[i + 1] = 0;
                        change(x, y, z);
                    } else {
                        used = true;
                    }
                }
            }
        }
        brickUsed[brick] = used;
    }

    /** Whether anything waits to be uploaded. */
    static boolean pending() {
        return clearTexture || waitingCount > 0;
    }

    /** Uploads the changed boxes of the bricks that wait longest (render thread; the caller restores the 3D binding). */
    static void upload(int texture) {
        GL11C.glBindTexture(GL12C.GL_TEXTURE_3D, texture);
        if (clearTexture) {
            clearTexture = false;
            clearTexture(texture);
        }
        if (upload == null) {
            upload = MemoryUtil.memAllocShort(BRICK * BRICK * BRICK * 2);
        }
        bricksLastFrame = takeChanged(BRICKS_PER_FRAME, box -> {
            upload.clear();
            for (int z = box[2]; z < box[2] + box[5]; z++) {
                for (int y = box[1]; y < box[1] + box[4]; y++) {
                    upload.put(data, ((z * SY + y) * SX + box[0]) * 2, box[3] * 2);
                }
            }
            upload.flip();
            GL12C.glTexSubImage3D(GL12C.GL_TEXTURE_3D, 0, box[0], box[1], box[2], box[3], box[4], box[5], GL30C.GL_RG, GL30C.GL_HALF_FLOAT, upload);
        });
    }

    /** Hands over the changed boxes (x, y, z, width, height, depth in texels) of the bricks that wait longest; returns how many. */
    static int takeChanged(int most, Consumer<int[]> taker) {
        int count = Math.min(waitingCount, most);
        for (int k = 0; k < count; k++) {
            int brick = waiting[k];
            isWaiting[brick] = false;
            int at = brick * 6;
            taker.accept(new int[]{brick % BX * BRICK + changed[at], brick / BX % BY * BRICK + changed[at + 1], brick / (BX * BY) * BRICK + changed[at + 2],
                    changed[at + 3] - changed[at] + 1, changed[at + 4] - changed[at + 1] + 1, changed[at + 5] - changed[at + 2] + 1});
        }
        waitingCount -= count;
        System.arraycopy(waiting, count, waiting, 0, waitingCount);
        return count;
    }

    /** The whole texture uncarved (it is bound). */
    private static void clearTexture(int texture) {
        if (Gl.hasClearTexImage()) {
            GL44C.glClearTexImage(texture, 0, GL30C.GL_RG, GL30C.GL_HALF_FLOAT, (ShortBuffer) null);
            return;
        }
        ShortBuffer zeros = MemoryUtil.memCallocShort(SX * SY * 2);
        try {
            for (int z = 0; z < SZ; z++) {
                GL12C.glTexSubImage3D(GL12C.GL_TEXTURE_3D, 0, 0, 0, z, SX, SY, 1, GL30C.GL_RG, GL30C.GL_HALF_FLOAT, zeros);
            }
        } finally {
            MemoryUtil.memFree(zeros);
        }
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
                int a = Math.round(Math.min(1.0F, fromHalf(data[i])) * 255.0F);
                int b = Math.round(Math.min(1.0F, left(i, stored, heal)) * 255.0F);
                pixels[z * SX * 2 + x] = 0xFF000000 | a << 16 | a << 8 | a;
                pixels[z * SX * 2 + SX + x] = 0xFF000000 | b << 16 | b << 8 | b;
            }
        }
        return pixels;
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
