package com.rinkynooble.shaderscompanion.client;

import java.util.Locale;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import org.lwjgl.opengl.GL20C;

/**
 * The explosions that blow the fog's flow apart ({@link FogFlow}): the air rushes out of a ball as wide as they are strong
 * for a third of a second. They are heard of twice, from the server's message and from the game's explosion particles, for
 * mods that send their own message and draw those particles; particles of an explosion already known don't count again.
 * Render thread only.
 */
final class FogBlasts {
    /** Explosions at once (fog_flow.csh has as many), how many steps the air rushes out of one, and how fast at first (blocks a second). */
    private static final int MOST = 4;
    private static final int STEPS = 10;
    private static final float SPEED = 8.0F;
    /** Blocks: the smallest and the largest ball. */
    private static final float SMALLEST = 1.5F;
    private static final float LARGEST = 8.0F;
    /** Steps within which an explosion close by one still blowing is taken for the same; a later one blows anew. */
    private static final int SAME_STEPS = 3;
    /** How strong an explosion of small particles alone is, and one of the large particle alone. */
    private static final float PUFF_POWER = 2.0F;
    private static final float EMITTER_POWER = 4.0F;
    /** Explosions remembered, for how long and how far around: the game draws each with some 48 particles over 8 ticks. */
    private static final int MOST_HEARD = 16;
    private static final long HEARD_NANOS = 1_000_000_000L;
    private static final double HEARD_REACH = 8.0;
    /** The same for the large particle, which comes with its explosion. */
    private static final long EMITTER_NANOS = 100_000_000L;
    private static final double EMITTER_REACH = 1.0;

    /** One still blowing: where in the world, its ball's radius in blocks, and its steps so far. */
    private record Blast(double x, double y, double z, float ball, int steps) {
    }

    private record Heard(double x, double y, double z, long nanos) {
    }

    private final Blast[] blasts = new Blast[MOST];
    private int count;
    private final Heard[] heard = new Heard[MOST_HEARD];
    private int nextHeard;
    /** For this step's uniforms: the middles in the window's cells and the radii, and the air's speed. */
    private final float[] at = new float[MOST * 4];
    private final float[] speed = new float[MOST];
    // For the status line
    private long seen;
    private float lastBall;

    void clear() {
        this.count = 0;
    }

    /** An explosion the client was told of. */
    void explosion(double x, double y, double z, float power, AABB window) {
        this.heard[this.nextHeard] = new Heard(x, y, z, System.nanoTime());
        this.nextHeard = (this.nextHeard + 1) % MOST_HEARD;
        this.add(x, y, z, power, false, window);
    }

    /** One of the game's explosion particles, {@code puff} a small one: an explosion of its own where none is known. */
    void particle(double x, double y, double z, boolean puff, AABB window) {
        long now = System.nanoTime();
        for (Heard known : this.heard) {
            if (known != null && now - known.nanos < (puff ? HEARD_NANOS : EMITTER_NANOS)
                    && apart(known.x, known.y, known.z, x, y, z) < (puff ? HEARD_REACH : EMITTER_REACH)) {
                return;
            }
        }
        if (puff) {
            this.add(x, y, z, PUFF_POWER, true, window);
        } else {
            this.explosion(x, y, z, EMITTER_POWER, window);
        }
    }

    private void add(double x, double y, double z, float power, boolean puff, AABB window) {
        float ball = Mth.clamp(1.1F * power, SMALLEST, LARGEST);
        if (!window.inflate(ball).contains(x, y, z)) {
            return;
        }
        int place = this.count;
        for (int i = 0; i < this.count; i++) {
            Blast blast = this.blasts[i];
            double apart = apart(blast.x, blast.y, blast.z, x, y, z);
            if (apart < blast.ball + 2.0) {
                if (puff || blast.steps <= SAME_STEPS) {
                    // Several at once (a mod's many particles, a cluster): one blast, a little larger
                    float grown = Math.max(blast.ball + (puff && apart > 1.0 ? 0.15F : 0.0F), ball);
                    this.blasts[i] = new Blast(blast.x, blast.y, blast.z, Math.min(LARGEST, grown), blast.steps);
                    return;
                }
                place = i;
                break;
            }
        }
        if (place < MOST) {
            this.blasts[place] = new Blast(x, y, z, ball, 0);
            this.count = Math.max(this.count, place + 1);
            this.seen++;
        }
    }

    private static double apart(double ax, double ay, double az, double bx, double by, double bz) {
        return Math.sqrt(Mth.square(ax - bx) + Mth.square(ay - by) + Mth.square(az - bz));
    }

    /** The next step of those still blowing, in the cells of a window with this lowest block; those that have blown go. */
    void step(int minX, int minY, int minZ) {
        int kept = 0;
        for (int i = 0; i < this.count; i++) {
            Blast blast = this.blasts[i];
            if (blast.steps >= STEPS) {
                continue;
            }
            this.blasts[kept] = new Blast(blast.x, blast.y, blast.z, blast.ball, blast.steps + 1);
            this.at[kept * 4] = (float) (blast.x - minX);
            this.at[kept * 4 + 1] = (float) (blast.y - minY);
            this.at[kept * 4 + 2] = (float) (blast.z - minZ);
            this.at[kept * 4 + 3] = this.lastBall = blast.ball;
            this.speed[kept] = SPEED * (1.0F - blast.steps / (float) STEPS);
            kept++;
        }
        this.count = kept;
    }

    void uniforms(ComputePass.Program program) {
        GL20C.glUniform1i(program.at("u_Blasts"), this.count);
        GL20C.glUniform4fv(program.at("u_BlastAt"), this.at);
        GL20C.glUniform1fv(program.at("u_BlastSpeed"), this.speed);
    }

    /** How many blow now. */
    int count() {
        return this.count;
    }

    String status() {
        return String.format(Locale.ROOT, "%d explosions so far (the last a ball of %.1f blocks)", this.seen, this.lastBall);
    }
}
