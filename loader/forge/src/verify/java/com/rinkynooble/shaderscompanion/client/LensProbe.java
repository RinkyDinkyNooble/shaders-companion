package com.rinkynooble.shaderscompanion.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Dev checks: what each frame's camera movement is to the drops on the lens ({@link LensDrops#frameProbeForChecks}). */
public final class LensProbe {
    private static final List<float[]> frames = new ArrayList<>();

    private LensProbe() {
    }

    public static void start() {
        frames.clear();
        LensDrops.frameProbeForChecks = frames::add;
    }

    /** A fresh set of water drops on the lens. */
    public static void drops() {
        LensDrops.spawn(1.0F, 300.0F, 2.0F, 1.0F, 1.0F);
    }

    /**
     * The frames since the last call: how many, in how many the camera didn't move (most of them when something moves it
     * once a tick), its speed from frame to frame and as measured over time, the air on the drops.
     */
    public static String since() {
        List<float[]> seen = new ArrayList<>(frames);
        frames.clear();
        if (seen.isEmpty()) {
            return "no frame told (no pack reading the fluid table?)";
        }
        int still = 0;
        double seconds = 0.0;
        double blocks = 0.0;
        double fastest = 0.0;
        double measured = 0.0;
        double air = 0.0;
        for (float[] f : seen) {
            still += f[1] < 1.0E-4F ? 1 : 0;
            seconds += f[0];
            blocks += f[1];
            fastest = Math.max(fastest, f[1] / f[0]);
            measured += f[2] / seen.size();
            air += f[3] / seen.size();
        }
        StringBuilder first = new StringBuilder();
        for (int i = 0; i < Math.min(16, seen.size()); i++) {
            first.append(String.format(Locale.ROOT, " %.3f", seen.get(i)[1]));
        }
        return String.format(Locale.ROOT, "%d frames, the camera still in %d; %.1f blocks/s on average, %.1f in the fastest frame; along the view %.1f, air on the drops as at %.1f%s; blocks a frame:%s",
                seen.size(), still, blocks / seconds, fastest, measured, air, LensDrops.status(), first);
    }
}
