package com.rinkynooble.shaderscompanion.client.world;

/**
 * An entity's places as the server sent them, played back a little late so that there is one on either side of the time
 * shown: a few of the last ones, each with the server tick it holds for. Between two it moves straight; before the first
 * and after the last it stands still.
 */
final class Playback {
    private static final int KEPT = 8;
    /** Moves longer than this many blocks a tick aren't played but jumped. */
    static final double JUMP = 24.0;

    private final double[] ticks = new double[KEPT];
    private final double[][] places = new double[KEPT][3];
    /** Yaw, pitch, head. */
    private final float[][] angles = new float[KEPT][3];
    private float[][] parts = new float[KEPT][0];
    private int count;

    // What was sampled last
    double x;
    double y;
    double z;
    final float[] angle = new float[3];
    float[] part = new float[0];

    /**
     * Adds a place. An entity that stood still wasn't sent, so when the last one is older than the interval, it is taken to
     * have held until an interval ago.
     */
    void add(double tick, int interval, double px, double py, double pz, float yaw, float pitch, float head, float[] turned) {
        if (this.count > 0) {
            double last = this.ticks[this.count - 1];
            if (tick <= last) {
                // The same tick again, or a server that started counting anew
                if (tick < last - 1.0) {
                    this.count = 0;
                } else {
                    this.count--;
                }
            } else if (tick - last > interval * 1.5) {
                int from = this.count - 1;
                this.put(tick - interval, this.places[from][0], this.places[from][1], this.places[from][2], this.angles[from][0], this.angles[from][1], this.angles[from][2],
                        this.parts[from]);
            }
        }
        this.put(tick, px, py, pz, yaw, pitch, head, turned);
    }

    private void put(double tick, double px, double py, double pz, float yaw, float pitch, float head, float[] turned) {
        if (this.count == KEPT) {
            double[] place = this.places[0];
            float[] angle = this.angles[0];
            for (int i = 1; i < KEPT; i++) {
                this.ticks[i - 1] = this.ticks[i];
                this.places[i - 1] = this.places[i];
                this.angles[i - 1] = this.angles[i];
                this.parts[i - 1] = this.parts[i];
            }
            this.places[KEPT - 1] = place;
            this.angles[KEPT - 1] = angle;
            this.count--;
        }
        int at = this.count++;
        this.ticks[at] = tick;
        this.places[at][0] = px;
        this.places[at][1] = py;
        this.places[at][2] = pz;
        this.angles[at][0] = yaw;
        this.angles[at][1] = pitch;
        this.angles[at][2] = head;
        this.parts[at] = turned.clone();
    }

    boolean empty() {
        return this.count == 0;
    }

    /** Works out where it is at a time, in server ticks. */
    void sample(double tick) {
        int after = 0;
        while (after < this.count && this.ticks[after] < tick) {
            after++;
        }
        int to = Math.min(after, this.count - 1);
        int from = Math.max(0, after - 1);
        double share = from == to ? 0.0 : (tick - this.ticks[from]) / (this.ticks[to] - this.ticks[from]);
        double[] a = this.places[from];
        double[] b = this.places[to];
        double dx = b[0] - a[0];
        double dy = b[1] - a[1];
        double dz = b[2] - a[2];
        double most = JUMP * Math.max(1.0, this.ticks[to] - this.ticks[from]);
        double moved = dx * dx + dy * dy + dz * dz > most * most ? Math.round(share) : share;
        this.x = a[0] + dx * moved;
        this.y = a[1] + dy * moved;
        this.z = a[2] + dz * moved;
        for (int i = 0; i < 3; i++) {
            this.angle[i] = turn(this.angles[from][i], this.angles[to][i], (float) share);
        }
        float[] pa = this.parts[from];
        float[] pb = this.parts[to];
        if (this.part.length != pb.length) {
            this.part = new float[pb.length];
        }
        for (int i = 0; i < pb.length; i++) {
            float was = i < pa.length ? pa[i] : pb[i];
            // Degrees that went past half a turn at once went round; an angle that counts up without end goes on
            this.part[i] = Math.abs(pb[i] - was) > 180.0F ? turn(was, pb[i], (float) share) : was + (pb[i] - was) * (float) share;
        }
    }

    /** Between two angles in degrees, the short way round. */
    static float turn(float from, float to, float share) {
        float by = (to - from) % 360.0F;
        by = by > 180.0F ? by - 360.0F : by < -180.0F ? by + 360.0F : by;
        return from + by * share;
    }
}
