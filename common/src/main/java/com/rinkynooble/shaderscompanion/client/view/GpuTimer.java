package com.rinkynooble.shaderscompanion.client.view;

import com.rinkynooble.shaderscompanion.client.gl.GpuReadback;

/** The GPU time of the mod's views per frame, for the status line ({@link GpuReadback}: reading it never waits for the GPU). */
final class GpuTimer {
    private static final GpuReadback frames = new GpuReadback(0, 2);
    /** The latest finished measurement in nanoseconds, -1 before the first. */
    static long nanos = -1;

    private GpuTimer() {
    }

    /** Takes the finished measurements and starts this frame's, unless the last ones aren't in yet. */
    static void begin() {
        frames.poll(frame -> nanos = frame.nanos(0, 1));
        frames.begin(0);
        frames.stamp(0);
    }

    static void end() {
        frames.stamp(1);
        frames.end();
    }
}
