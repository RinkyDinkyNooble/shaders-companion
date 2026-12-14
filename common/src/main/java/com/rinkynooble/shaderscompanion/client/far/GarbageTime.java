package com.rinkynooble.shaderscompanion.client.far;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.util.List;

/** How long the garbage collector has stopped the game so far, to tell its pauses from slow work. Any thread. */
public final class GarbageTime {
    /** Those that stop the game: ZGC, Shenandoah and G1 also count what they do beside it. */
    private static final List<GarbageCollectorMXBean> COLLECTORS = ManagementFactory.getGarbageCollectorMXBeans().stream()
            .filter(collector -> !collector.getName().endsWith("Cycles") && !collector.getName().contains("Concurrent")).toList();

    private GarbageTime() {
    }

    public static long millis() {
        long millis = 0;
        for (GarbageCollectorMXBean collector : COLLECTORS) {
            millis += Math.max(0, collector.getCollectionTime());
        }
        return millis;
    }
}
