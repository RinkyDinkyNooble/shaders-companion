package com.rinkynooble.shaderscompanion.client.liquid;

import com.rinkynooble.shaderscompanion.client.game.ClientCalls;
import com.rinkynooble.shaderscompanion.client.game.Frame;
import com.rinkynooble.shaderscompanion.client.gl.PixelTransfer;
import java.nio.FloatBuffer;
import java.util.Arrays;
import java.util.Random;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3fc;
import org.lwjgl.system.MemoryUtil;

/**
 * Drops on the camera's lens after it leaves a liquid, for a shader pack's drops on the screen (API.md, "Fluid table",
 * rows 5 to 31): a small simulation on the lens, in screen heights (x from the left edge to the aspect ratio, y up from
 * the bottom edge), stepped every frame on the render thread.
 * <p>
 * Each drop has its own size, its own hold on the lens and its own wander. Forces on it, per unit of mass: gravity
 * along the lens (none looking straight up or down), the air the lens moves through (the view turning, the camera
 * moving across the view, and moving forward spreading drops outward from the centre), and the jolt of the lens
 * speeding up or slowing down (shaking the view). A drop at rest holds on until the force passes its hold, which grows
 * as the drop gets smaller (a contact line against a mass: small drops cling); a moving drop rubs with half that and
 * slows in the liquid's thickness. A jolt past a larger limit tears a drop off the lens: it flies off and fades. Moving
 * drops stretch along their way (keeping their area), lose water into a trail that dries over a few seconds and
 * leave small beads behind; drops that meet merge. Drops dry in a few seconds, thicker liquids' later.
 */
final class LensDrops {
    static final int MAX_DROPS = 256;
    static final int MAX_TRAILS = 512;
    static final int GRID_W = 48;
    static final int GRID_H = 27;
    /** Primitives listed per grid tile (4 texels of 4). */
    static final int PER_TILE = 16;
    /** The table's rows: drops (2), trails (4), the grid (21), from {@link #FIRST_ROW}. */
    static final int FIRST_ROW = 5;
    static final int ROWS = 27;
    private static final int TRAIL_ROW = FIRST_ROW + 2;
    private static final int GRID_ROW = FIRST_ROW + 6;

    /** A drop of this radius (screen heights) has a hold of {@link #HOLD} and a tearing limit of {@link #TEAR}. */
    private static final float UNIT = 0.03F;
    private static final float GRAVITY = 1.0F;
    private static final float HOLD = 0.9F;
    private static final float TEAR = 14.0F;
    /** Air drag: acceleration per (relative air speed)^2, for a drop of {@link #UNIT}. */
    private static final float AIR = 0.08F;
    /** Screen heights a second of air per block a second of camera movement across the view, and outward per forward block a second. */
    private static final float AIR_MOVE = 0.12F;
    private static final float AIR_FORWARD = 0.15F;
    /**
     * Slower movement counts for more than its share: the air pushes with the square of its speed, so without this a boat's
     * 12 blocks a second would do next to nothing against the 60 of a jet. Times {@code 1 + SLOW_GAIN e^-(speed / SLOW)^2}.
     */
    private static final float SLOW_GAIN = 2.2F;
    private static final float SLOW = 30.0F;
    /** The jolt: acceleration per change of the air's speed a second (the lens's own acceleration, scaled to the screen). */
    private static final float JOLT = 0.08F;
    /** How fast the air's speed follows the camera (seconds): a head can't change its speed in a frame. */
    private static final float AIR_SMOOTHING = 0.06F;
    /**
     * Over how many seconds the camera's movement is measured: longer than a tick, since a vehicle can move the camera
     * once a tick, nothing in the frames between.
     */
    private static final float SPEED_SMOOTHING = 0.12F;
    /** A step of the camera counts as a teleport past this many blocks and three times what its speed makes of a tick. */
    private static final double TELEPORT = 2.5;
    /** A second such step this soon after one is a fast vehicle's start, up to this many blocks a second. */
    private static final long START_NANOS = 150_000_000L;
    private static final double FASTEST = 400.0;
    /** The share of its radius a moving drop loses per screen height it slides (into its trail and beads). */
    private static final float LOSS = 0.6F;
    /** The fastest a drop slides, in screen heights a second. */
    private static final float FASTEST_DROP = 6.0F;

    private static final Random random = new Random();

    // Drops
    private static int count;
    private static final float[] x = new float[MAX_DROPS];
    private static final float[] y = new float[MAX_DROPS];
    private static final float[] r = new float[MAX_DROPS];
    private static final float[] vx = new float[MAX_DROPS];
    private static final float[] vy = new float[MAX_DROPS];
    /** The drop's own hold, times the usual (0.6 to 1.5). */
    private static final float[] hold = new float[MAX_DROPS];
    private static final float[] seed = new float[MAX_DROPS];
    private static final boolean[] moving = new boolean[MAX_DROPS];
    /** Distance slid (for the wander), and since the last trail point and bead. */
    private static final float[] path = new float[MAX_DROPS];
    private static final float[] trailX = new float[MAX_DROPS];
    private static final float[] trailY = new float[MAX_DROPS];
    private static final float[] toBead = new float[MAX_DROPS];
    /** Seconds on the lens, and when it has dried. */
    private static final float[] age = new float[MAX_DROPS];
    private static final float[] dryAt = new float[MAX_DROPS];
    /** Seconds since torn off, or -1. */
    private static final float[] torn = new float[MAX_DROPS];

    // Trails: segments of a drop's way, in a ring
    private static int trails;
    private static int trailHead;
    private static final float[] tx0 = new float[MAX_TRAILS];
    private static final float[] ty0 = new float[MAX_TRAILS];
    private static final float[] tx1 = new float[MAX_TRAILS];
    private static final float[] ty1 = new float[MAX_TRAILS];
    private static final float[] tw0 = new float[MAX_TRAILS];
    private static final float[] tw1 = new float[MAX_TRAILS];
    private static final float[] tage = new float[MAX_TRAILS];
    private static final float[] tlife = new float[MAX_TRAILS];
    private static final float[] tseed = new float[MAX_TRAILS];

    // The liquid and the camera
    private static float thick = 1.0F;
    /** A molten liquid's drops cool and flake off instead of drying. */
    private static boolean molten;
    private static float aspect = 16.0F / 9.0F;
    private static float lastYaw = Float.NaN;
    private static float lastPitch;
    private static Vec3 lastPosition;
    /** The level the camera was in last (its identity only: no world is kept alive). */
    private static int lastLevel;
    /** How fast the camera moves through the world (blocks a second), whatever moves it: walking, falling, a vehicle. */
    private static Vec3 speed = Vec3.ZERO;
    private static long lastNanos;
    private static long lastLeap;
    private static float airX;
    private static float airY;
    private static float airForward;
    private static boolean uploadedEmpty = true;
    private static FloatBuffer rows;
    private static final float[] data = new float[Fluids.SLOTS * ROWS * 4];
    private static final int[] perTile = new int[GRID_W * GRID_H];

    private LensDrops() {
    }

    /** The camera left a liquid that leaves drops: a fresh set on the lens. */
    static void spawn(float viscosity, boolean glowing, float stayed, float amount, float size) {
        clear();
        thick = (float) Math.sqrt(Math.max(viscosity, 0.05F));
        molten = glowing;
        float sizeScale = Mth.clamp(0.85F + 0.2F * (float) (Math.log(thick * thick + 1.0) / Math.log(2.0)), 0.6F, 1.6F) * size;
        int wanted = Math.min(MAX_DROPS / 2, Math.round(70.0F * amount * Mth.clamp(stayed / 0.8F, 0.3F, 1.0F)));
        for (int i = 0; i < wanted; i++) {
            float u = random.nextFloat();
            // Many small drops, a few large ones
            float radius = Mth.lerp((float) Math.pow(u, 2.2), 0.006F, 0.042F) * sizeScale;
            int d = add(random.nextFloat() * aspect, random.nextFloat(), radius);
            if (d >= 0) {
                // Water still running off the lens: the larger drops start down already
                vy[d] = -0.25F * u * u * random.nextFloat() / thick;
            }
        }
    }

    /** No drops (in a liquid, no pack drawing them). */
    static void clear() {
        count = 0;
        trails = 0;
        trailHead = 0;
    }

    static int drops() {
        return count;
    }

    static int trails() {
        return trails;
    }

    private static int add(float px, float py, float radius) {
        if (count >= MAX_DROPS) {
            return -1;
        }
        int d = count++;
        x[d] = px;
        y[d] = py;
        r[d] = radius;
        vx[d] = 0.0F;
        vy[d] = 0.0F;
        hold[d] = 0.6F + 0.9F * random.nextFloat();
        seed[d] = random.nextFloat();
        moving[d] = false;
        path[d] = 0.0F;
        trailX[d] = px;
        trailY[d] = py;
        toBead[d] = (4.0F + 3.0F * random.nextFloat()) * radius;
        age[d] = 0.0F;
        // Bigger and thicker drops take longer to dry; molten ones flake off as they cool (the pack's glow, falling to a
        // twentieth by about 3.4 times their thickness in seconds)
        dryAt[d] = molten ? (0.7F + 0.6F * random.nextFloat()) * 3.4F * thick
                : (3.0F + 4.0F * random.nextFloat()) * thick * (0.6F + 0.4F * (float) Math.sqrt(radius / UNIT));
        torn[d] = -1.0F;
        return d;
    }

    private static void remove(int d) {
        int last = --count;
        if (d == last) {
            return;
        }
        x[d] = x[last];
        y[d] = y[last];
        r[d] = r[last];
        vx[d] = vx[last];
        vy[d] = vy[last];
        hold[d] = hold[last];
        seed[d] = seed[last];
        moving[d] = moving[last];
        path[d] = path[last];
        trailX[d] = trailX[last];
        trailY[d] = trailY[last];
        toBead[d] = toBead[last];
        age[d] = age[last];
        dryAt[d] = dryAt[last];
        torn[d] = torn[last];
    }

    private static void addTrail(float x0, float y0, float x1, float y1, float w0, float w1, float trailSeed, float life) {
        int t = trailHead;
        trailHead = (trailHead + 1) % MAX_TRAILS;
        trails = Math.min(trails + 1, MAX_TRAILS);
        tx0[t] = x0;
        ty0[t] = y0;
        tx1[t] = x1;
        ty1[t] = y1;
        tw0[t] = w0;
        tw1[t] = w1;
        tage[t] = 0.0F;
        tlife[t] = life;
        tseed[t] = trailSeed;
    }

    /**
     * One frame: reads the camera's turn and movement since the last frame (skipping pauses, the pause menu, teleports
     * and other worlds) and steps the drops. Render thread.
     */
    static void frame(Camera camera, long now) {
        Minecraft mc = Minecraft.getInstance();
        aspect = mc.getWindow().getHeight() > 0 ? (float) mc.getWindow().getWidth() / mc.getWindow().getHeight() : aspect;
        float yaw = ClientCalls.yaw(camera);
        float pitch = ClientCalls.pitch(camera);
        Vec3 position = ClientCalls.position(camera);
        float seconds = (now - lastNanos) / 1.0e9F;
        int level = System.identityHashCode(mc.level);
        if (level != lastLevel) {
            speed = Vec3.ZERO;
        }
        double moved = lastPosition == null ? 0.0 : position.distanceTo(lastPosition);
        double tick = Math.max(seconds, 0.05F);
        boolean leap = moved > TELEPORT + 3.0 * speed.length() * tick;
        boolean teleported = leap && (now - lastLeap > START_NANOS || moved > FASTEST * tick);
        lastLeap = leap ? now : lastLeap;
        boolean jumped = mc.isPaused() || Float.isNaN(lastYaw) || lastPosition == null || level != lastLevel || seconds <= 0.0F || seconds > 0.25F || teleported;
        Vector3fc left = ClientCalls.left(camera);
        Vector3fc up = ClientCalls.up(camera);
        Vector3fc look = ClientCalls.look(camera);
        // The world's speed across the middle of the screen (screen heights a second), and the air over the lens
        float targetX = 0.0F;
        float targetY = 0.0F;
        float forward = 0.0F;
        if (!jumped) {
            // Radians a second to screen heights a second: half the projection's y scale
            float toScreen = Frame.projection().m11() * 0.5F;
            float turnX = (float) Math.toRadians(Mth.wrapDegrees(yaw - lastYaw)) / seconds;
            float turnY = (float) Math.toRadians(lastPitch - pitch) / seconds;
            speed = speed.lerp(position.subtract(lastPosition).scale(1.0 / seconds), 1.0 - Math.exp(-seconds / SPEED_SMOOTHING));
            float slow = (float) speed.length() / SLOW;
            float gain = 1.0F + SLOW_GAIN * (float) Math.exp(-slow * slow);
            float right = (float) -(speed.x * left.x() + speed.y * left.y() + speed.z * left.z()) * gain;
            float upward = (float) (speed.x * up.x() + speed.y * up.y() + speed.z * up.z()) * gain;
            forward = (float) (speed.x * look.x() + speed.y * look.y() + speed.z * look.z()) * gain;
            targetX = -Mth.clamp(turnX, -40.0F, 40.0F) * toScreen - Mth.clamp(right, -60.0F, 60.0F) * AIR_MOVE;
            targetY = -Mth.clamp(turnY, -40.0F, 40.0F) * toScreen - Mth.clamp(upward, -60.0F, 60.0F) * AIR_MOVE;
        }
        lastYaw = yaw;
        lastPitch = pitch;
        lastPosition = position;
        lastLevel = level;
        lastNanos = now;
        if (jumped || count == 0 && trails == 0) {
            // A pause or a teleport: the drops wait; an empty lens: nothing to step
            airX = targetX;
            airY = targetY;
            airForward = forward;
            return;
        }
        // The air follows the camera over a few hundredths of a second; its change is the jolt
        float follow = 1.0F - (float) Math.exp(-seconds / AIR_SMOOTHING);
        float newX = airX + (targetX - airX) * follow;
        float newY = airY + (targetY - airY) * follow;
        float joltX = (newX - airX) / seconds * JOLT;
        float joltY = (newY - airY) / seconds * JOLT;
        airX = newX;
        airY = newY;
        airForward += (Mth.clamp(forward, -60.0F, 60.0F) - airForward) * follow;
        // Steps of at most a sixtieth of a second
        int steps = Math.min(4, (int) Math.ceil(seconds * 60.0F));
        for (int s = 0; s < steps; s++) {
            step(seconds / steps, airX, airY, airForward, joltX, joltY, up);
        }
    }

    private static void step(float dt, float ax, float ay, float forward, float joltX, float joltY, Vector3fc up) {
        // Gravity along the lens: world down on the screen's up axis (no roll in Minecraft)
        float gravityY = -GRAVITY * up.y();
        for (int d = 0; d < count; d++) {
            age[d] += dt;
            if (age[d] >= dryAt[d] || r[d] < 0.002F || !move(d, dt, ax, ay, forward, joltX, joltY, gravityY)) {
                remove(d--);
            }
        }
        merge();
        dryTrails(dt);
    }

    /** A drop's step: it holds on, slides or is torn off. Whether it is still there. */
    private static boolean move(int d, float dt, float ax, float ay, float forward, float joltX, float joltY, float gravityY) {
        if (torn[d] >= 0.0F) {
            return flyOff(d, dt);
        }
        float size = r[d] / UNIT;
        // The air over this drop: the camera's, and outward from the middle when moving forward
        float airHereX = ax + (x[d] - aspect * 0.5F) * forward * AIR_FORWARD;
        float airHereY = ay + (y[d] - 0.5F) * forward * AIR_FORWARD;
        float relX = airHereX - vx[d];
        float relY = airHereY - vy[d];
        float rel = (float) Math.sqrt(relX * relX + relY * relY);
        float fx = AIR * rel * relX / size + joltX;
        float fy = AIR * rel * relY / size + joltY + gravityY;
        float force = (float) Math.sqrt(fx * fx + fy * fy);
        float holdHere = HOLD * hold[d] * thick / (size * size);
        // A jolt past its limit tears the drop off the lens (larger drops tear off sooner)
        float jolt = (float) Math.sqrt(joltX * joltX + joltY * joltY);
        if (jolt > TEAR * hold[d] * thick / size && size > 0.5F) {
            torn[d] = 0.0F;
            float speed = 1.5F + 1.0F * seed[d];
            vx[d] = joltX / jolt * speed;
            vy[d] = joltY / jolt * speed;
            return true;
        }
        if (!moving[d] && force > holdHere) {
            moving[d] = true;
            trailX[d] = x[d];
            trailY[d] = y[d];
        }
        float speed = moving[d] ? accelerate(d, dt, size, fx, fy, holdHere) : 0.0F;
        if (speed < 0.01F && force <= holdHere) {
            moving[d] = false;
            vx[d] = 0.0F;
            vy[d] = 0.0F;
            return true;
        }
        slide(d, dt, speed);
        boolean offScreen = x[d] < -2.0F * r[d] || x[d] > aspect + 2.0F * r[d] || y[d] < -2.0F * r[d] || y[d] > 1.0F + 2.0F * r[d];
        return !offScreen;
    }

    /** A torn off drop flies on and fades within a few hundredths of a second, streaking. Whether it is still there. */
    private static boolean flyOff(int d, float dt) {
        torn[d] += dt;
        float ox = x[d];
        float oy = y[d];
        x[d] += vx[d] * dt;
        y[d] += vy[d] * dt;
        addTrail(ox, oy, x[d], y[d], r[d] * 0.25F, r[d] * 0.1F, seed[d], 0.5F + 0.3F * seed[d]);
        return torn[d] <= 0.1F;
    }

    /**
     * What the forces on a sliding drop do to its speed, which is returned: it rubs with half its hold against the way it
     * moves, slowed by the liquid, wandering a little from side to side and catching and slipping as it goes.
     */
    private static float accelerate(int d, float dt, float size, float fx, float fy, float holdHere) {
        float speed = (float) Math.sqrt(vx[d] * vx[d] + vy[d] * vy[d]);
        float catchSlip = 0.5F + 0.6F * (0.5F + 0.5F * (float) Math.sin(path[d] / Math.max(r[d], 1e-4F) * 1.7F + seed[d] * 40.0F));
        if (speed > 1e-4F) {
            float rub = 0.5F * holdHere * catchSlip;
            fx -= vx[d] / speed * rub;
            fy -= vy[d] / speed * rub;
            float wander = 1.5F * speed * (float) Math.sin(path[d] / Math.max(r[d], 1e-4F) * 0.9F + seed[d] * 23.0F);
            fx += -vy[d] / speed * wander;
            fy += vx[d] / speed * wander;
        }
        // The liquid's own drag, heavier for small drops (more contact for their water)
        float damping = 2.5F * thick / Math.max(size, 0.3F);
        vx[d] += (fx - vx[d] * damping) * dt;
        vy[d] += (fy - vy[d] * damping) * dt;
        speed = (float) Math.sqrt(vx[d] * vx[d] + vy[d] * vy[d]);
        if (speed > FASTEST_DROP) {
            vx[d] *= FASTEST_DROP / speed;
            vy[d] *= FASTEST_DROP / speed;
            speed = FASTEST_DROP;
        }
        return speed;
    }

    /** A sliding drop's way in a step, and the water it leaves on it: a trail, and now and then a bead. */
    private static void slide(int d, float dt, float speed) {
        float ox = x[d];
        float oy = y[d];
        x[d] += vx[d] * dt;
        y[d] += vy[d] * dt;
        float ds = speed * dt;
        path[d] += ds;
        r[d] = Math.max(0.0F, r[d] * (1.0F - LOSS * ds));
        float across = r[d] / (float) Math.sqrt(stretch(d));
        float tdx = x[d] - trailX[d];
        float tdy = y[d] - trailY[d];
        if (tdx * tdx + tdy * tdy > 0.8F * 0.8F * r[d] * r[d]) {
            addTrail(trailX[d], trailY[d], ox, oy, across * 0.55F, across * 0.55F, seed[d], (2.5F + 1.5F * seed[d]) * (float) Math.sqrt(thick));
            trailX[d] = ox;
            trailY[d] = oy;
        }
        toBead[d] -= ds;
        if (toBead[d] <= 0.0F && r[d] > 0.006F) {
            leaveBead(d, speed);
        }
    }

    /** A bead left behind a sliding drop, its water taken from the drop. */
    private static void leaveBead(int d, float speed) {
        float bead = r[d] * (0.25F + 0.12F * random.nextFloat());
        float behindX = speed > 0 ? -vx[d] / speed : 0.0F;
        float behindY = speed > 0 ? -vy[d] / speed : 1.0F;
        int b = add(x[d] + behindX * r[d] * 1.2F, y[d] + behindY * r[d] * 1.2F, bead);
        if (b >= 0) {
            hold[b] = 1.5F;
            dryAt[b] = Math.min(dryAt[b], dryAt[d] - age[d] + 0.5F);
        }
        r[d] = (float) Math.cbrt(Math.max(0.0, (double) r[d] * r[d] * r[d] - (double) bead * bead * bead));
        toBead[d] = (4.0F + 3.0F * random.nextFloat()) * r[d];
    }

    /** The trails' step: the oldest dry first (each lasts about as long), so they drop off the ring's tail. */
    private static void dryTrails(float dt) {
        for (int i = 0, t = (trailHead - trails + MAX_TRAILS) % MAX_TRAILS; i < trails; i++, t = (t + 1) % MAX_TRAILS) {
            tage[t] += dt;
        }
        while (trails > 0) {
            int oldest = (trailHead - trails + MAX_TRAILS) % MAX_TRAILS;
            if (tage[oldest] < tlife[oldest]) {
                break;
            }
            trails--;
        }
    }

    /** A moving drop's stretch along its way (1 at rest); its area stays the same. */
    static float stretch(int d) {
        float speed = (float) Math.sqrt(vx[d] * vx[d] + vy[d] * vy[d]);
        return 1.0F + Math.min(speed / 1.5F, 1.5F);
    }

    /** Drops that touch run together, one of them moving: the larger takes the other's water and momentum. */
    private static void merge() {
        for (int a = 0; a < count; a++) {
            if (!moving[a] || torn[a] >= 0.0F) {
                continue;
            }
            for (int b = 0; b < count; b++) {
                if (b == a || torn[b] >= 0.0F) {
                    continue;
                }
                float dx = x[b] - x[a];
                float dy = y[b] - y[a];
                float reach = 0.85F * (r[a] + r[b]);
                if (dx * dx + dy * dy >= reach * reach) {
                    continue;
                }
                int big = r[a] >= r[b] ? a : b;
                int small = big == a ? b : a;
                double va = (double) r[big] * r[big] * r[big];
                double vb = (double) r[small] * r[small] * r[small];
                double sum = va + vb;
                x[big] = (float) ((x[big] * va + x[small] * vb) / sum);
                y[big] = (float) ((y[big] * va + y[small] * vb) / sum);
                vx[big] = (float) ((vx[big] * va + vx[small] * vb) / sum);
                vy[big] = (float) ((vy[big] * va + vy[small] * vb) / sum);
                r[big] = (float) Math.cbrt(sum);
                hold[big] = Math.min(hold[big], hold[small]);
                moving[big] = true;
                age[big] = Math.min(age[big], age[small]);
                remove(small);
                if (small <= a) {
                    a--;
                }
                break;
            }
        }
    }

    /**
     * Writes the drops, trails and grid into the table's rows 5 to 31 (their counts are in the camera row, row 0, texel
     * 3). Nothing to write once the lens is empty and that was written.
     */
    static void upload(int textureId) {
        if (count == 0 && trails == 0) {
            if (uploadedEmpty) {
                return;
            }
            uploadedEmpty = true;
        } else {
            uploadedEmpty = false;
        }
        if (rows == null) {
            rows = MemoryUtil.memAllocFloat(Fluids.SLOTS * ROWS * 4);
        }
        Arrays.fill(data, 0.0F);
        Arrays.fill(perTile, 0);
        for (int d = 0; d < count; d++) {
            float speed = (float) Math.sqrt(vx[d] * vx[d] + vy[d] * vy[d]);
            float dirX = speed > 1e-4F ? vx[d] / speed : 0.0F;
            float dirY = speed > 1e-4F ? vy[d] / speed : -1.0F;
            float s = stretch(d);
            // Drying drops shrink, and fade only at the very end
            float dry = age[d] / dryAt[d];
            float cover = (1.0F - smooth(0.85F, 1.0F, dry)) * (torn[d] >= 0.0F ? 1.0F - torn[d] / 0.1F : 1.0F);
            put(0, d, x[d], y[d], r[d] * (1.0F - 0.65F * smooth(0.4F, 1.0F, dry)), seed[d]);
            put(1, d, dirX, dirY, s, cover);
            // Its reach: the tail behind it is longest, the edge wobbles a little
            float reach = r[d] * (float) Math.sqrt(s) * (1.0F + 0.6F * (s - 1.0F)) * 1.15F;
            bin(d + 1, x[d] - reach, y[d] - reach, x[d] + reach, y[d] + reach);
        }
        for (int i = 0, t = (trailHead - trails + MAX_TRAILS) % MAX_TRAILS; i < trails; i++, t = (t + 1) % MAX_TRAILS) {
            float life = tage[t] / tlife[t];
            float fade = 1.0F - smooth(0.3F, 1.0F, life);
            float shrink = 1.0F - 0.4F * life;
            putTrail(i, tx0[t], ty0[t], tx1[t], ty1[t], tw0[t] * shrink, tw1[t] * shrink, fade, tseed[t]);
            float w = Math.max(tw0[t], tw1[t]);
            bin(MAX_DROPS + i + 1, Math.min(tx0[t], tx1[t]) - w, Math.min(ty0[t], ty1[t]) - w,
                    Math.max(tx0[t], tx1[t]) + w, Math.max(ty0[t], ty1[t]) + w);
        }
        rows.clear();
        rows.put(data).flip();
        try (PixelTransfer transfer = PixelTransfer.bind2D(textureId)) {
            org.lwjgl.opengl.GL11C.glTexSubImage2D(org.lwjgl.opengl.GL11C.GL_TEXTURE_2D, 0, 0, FIRST_ROW, Fluids.SLOTS, ROWS, org.lwjgl.opengl.GL11C.GL_RGBA,
                    org.lwjgl.opengl.GL11C.GL_FLOAT, rows);
        }
    }

    private static float smooth(float edge0, float edge1, float value) {
        float t = Mth.clamp((value - edge0) / (edge1 - edge0), 0.0F, 1.0F);
        return t * t * (3.0F - 2.0F * t);
    }

    /** Drop d's texel (row 0 or 1 of the drop rows). */
    private static void put(int row, int d, float a, float b, float c, float e) {
        int at = (row * Fluids.SLOTS + d) * 4;
        data[at] = a;
        data[at + 1] = b;
        data[at + 2] = c;
        data[at + 3] = e;
    }

    /** Trail i's two texels: the table's rows 7 and 9 for the first 256, 8 and 10 for the rest (rows 2 to 5 of {@link #data}). */
    private static void putTrail(int i, float x0, float y0, float x1, float y1, float w0, float w1, float fade, float trailSeed) {
        int column = i % Fluids.SLOTS;
        int row = TRAIL_ROW - FIRST_ROW + i / Fluids.SLOTS;
        int at = (row * Fluids.SLOTS + column) * 4;
        data[at] = x0;
        data[at + 1] = y0;
        data[at + 2] = x1;
        data[at + 3] = y1;
        at = ((row + 2) * Fluids.SLOTS + column) * 4;
        data[at] = w0;
        data[at + 1] = w1;
        data[at + 2] = fade;
        data[at + 3] = trailSeed;
    }

    /** Lists entry (a drop's index + 1, or MAX_DROPS + a trail's + 1) in every grid tile its box touches. */
    private static void bin(int entry, float x0, float y0, float x1, float y1) {
        int ax = Math.max(0, (int) Math.floor(x0 / aspect * GRID_W));
        int bx = Math.min(GRID_W - 1, (int) Math.floor(x1 / aspect * GRID_W));
        int ay = Math.max(0, (int) Math.floor(y0 * GRID_H));
        int by = Math.min(GRID_H - 1, (int) Math.floor(y1 * GRID_H));
        for (int ty = ay; ty <= by; ty++) {
            for (int tx = ax; tx <= bx; tx++) {
                int tile = ty * GRID_W + tx;
                int k = perTile[tile];
                if (k >= PER_TILE) {
                    continue;
                }
                perTile[tile] = k + 1;
                int g = tile * PER_TILE + k;
                data[((GRID_ROW - FIRST_ROW) * Fluids.SLOTS) * 4 + g] = entry;
            }
        }
    }

    static String status() {
        return count == 0 && trails == 0 ? "" : String.format(java.util.Locale.ROOT, "; on the lens %d drops (%d moving), %d trail parts", count, moving(), trails);
    }

    private static int moving() {
        int n = 0;
        for (int d = 0; d < count; d++) {
            n += moving[d] ? 1 : 0;
        }
        return n;
    }
}
