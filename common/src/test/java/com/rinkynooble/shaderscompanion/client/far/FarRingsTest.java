package com.rinkynooble.shaderscompanion.client.far;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.unimi.dsi.fastutil.longs.Long2BooleanOpenHashMap;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** Which levels are drawn where: every place once, and only from nodes that are resident, also in fast flight. */
class FarRingsTest {
    private static final int MIN_Y = -64;
    private static final int MAX_Y = 320;

    private static FarCamera camera(Random random, double x, double y, double z) {
        int[] heights = {480, 1080, 1440, 2160};
        return new FarCamera(x, y, z, FarCamera.k(heights[random.nextInt(4)], 30 + random.nextInt(81), 1 + random.nextInt(4)), 512 + random.nextInt(3600),
                4 + random.nextInt(20), random.nextInt(4) == 0, 0, 0);
    }

    /** Whether the far terrain covers a place: within the far range and not in the chunk terrain. */
    private static int drawnAt(FarCamera c, double x, double y, double z) {
        int times = 0;
        for (int level = 0; level < Node.LEVELS; level++) {
            int size = Node.SIZE << level;
            times += FarRings.drawn(c, level, (int) Math.floor(x / size), (int) Math.floor(y / size), (int) Math.floor(z / size)) ? 1 : 0;
        }
        return times;
    }

    @Test
    void everyPlaceIsDrawnOnce() {
        Random random = new Random(40);
        for (int round = 0; round < 200; round++) {
            FarCamera c = camera(random, random.nextDouble() * 1e5 - 5e4, random.nextDouble() * 400 - 70, random.nextDouble() * 1e5 - 5e4);
            for (int i = 0; i < 300; i++) {
                double angle = random.nextDouble() * 2 * Math.PI;
                double out = random.nextDouble() * c.farRange();
                double x = c.x() + Math.cos(angle) * out;
                double z = c.z() + Math.sin(angle) * out;
                double y = MIN_Y + random.nextDouble() * (MAX_Y - MIN_Y);
                int times = drawnAt(c, x, y, z);
                assertTrue(times <= 1, "drawn " + times + " times");
                double distance = FarCamera.distance(x - c.x(), y - c.y(), z - c.z());
                boolean inChunks = out < c.chunkRadius() && Math.abs(y - c.y()) < c.chunkRadius();
                if (times == 1) {
                    int level = FarRings.levelAt(c, x, y, z);
                    int size = Node.SIZE << level;
                    assertTrue(FarRings.drawn(c, level, (int) Math.floor(x / size), (int) Math.floor(y / size), (int) Math.floor(z / size)), "not drawn at level " + level);
                }
                if (distance < c.farRange() && !inChunks) {
                    assertEquals(1, times, "nothing drawn " + distance + " blocks away, far range " + c.farRange() + ", K " + c.k());
                }
            }
        }
    }

    /** What is drawn from any place a camera stands for is resident for it. */
    @Test
    void whatIsDrawnIsResident() {
        Random random = new Random(41);
        for (int round = 0; round < 60; round++) {
            FarCamera at = camera(random, random.nextDouble() * 2000 - 1000, random.nextDouble() * 400 - 70, random.nextDouble() * 2000 - 1000);
            double slack = random.nextInt(3) * 40;
            FarCamera posted = new FarCamera(at.x(), at.y(), at.z(), at.k(), at.farRange(), at.renderDistance(), at.keepInside(), slack, 0);
            Long2BooleanOpenHashMap resident = new Long2BooleanOpenHashMap();
            FarRings.visit(posted, MIN_Y, MAX_Y, (key, level, distance, enters, caves) -> {
                assertEquals(FarRings.distance(posted, level, Node.keyX(key), Node.keyY(key), Node.keyZ(key)), distance, 1e-6);
                resident.put(key, enters);
            });
            for (int move = 0; move < 20; move++) {
                // As far as a camera gets before the next one is posted: the slack, and 8 blocks
                double reach = (slack + FarRings.LEAST_MARGIN - 1) * random.nextDouble();
                double angle = random.nextDouble() * 2 * Math.PI;
                FarCamera c = new FarCamera(at.x() + Math.cos(angle) * reach, at.y(), at.z() + Math.sin(angle) * reach, at.k(), at.farRange(), at.renderDistance(),
                        at.keepInside(), 0, 0);
                for (int i = 0; i < 400; i++) {
                    int level = random.nextInt(c.topLevel() + 1);
                    int size = Node.SIZE << level;
                    int x = (int) Math.floor((c.x() + (random.nextDouble() * 2 - 1) * c.farRange()) / size);
                    int z = (int) Math.floor((c.z() + (random.nextDouble() * 2 - 1) * c.farRange()) / size);
                    int y = Math.floorDiv(MIN_Y + random.nextInt(MAX_Y - MIN_Y), size);
                    if (FarRings.drawn(c, level, x, y, z)) {
                        assertTrue(resident.get(Node.key(level, x, y, z)), "level " + level + " drawn without a mesh, " + reach + " blocks on, slack " + slack);
                    }
                }
            }
        }
    }

    /** Flying straight at 100 blocks a second, what comes into view was asked for at least half a second before. */
    @Test
    void aFastFlightIsMeshedAhead() {
        for (double speed : new double[]{10, 60, 150}) {
            CameraLead lead = new CameraLead();
            FarCamera posted = null;
            long start = 1_000_000_000L;
            java.util.Map<Long, Double> askedAt = new java.util.HashMap<>();
            for (int frame = 0; frame < 300; frame++) {
                double time = frame / 60.0;
                FarCamera now = new FarCamera(time * speed, 90, 0, 250, 1500, 12, false, 0, 0);
                lead.moved(now.x(), now.y(), now.z(), start + (long) (time * 1e9));
                FarCamera ahead = lead.ahead(now);
                if (posted == null || ahead.distance(posted) + Math.abs(ahead.slack() - posted.slack()) >= 8) {
                    posted = ahead;
                    java.util.Set<Long> there = new java.util.HashSet<>();
                    FarRings.visit(ahead, MIN_Y, MAX_Y, (key, level, distance, enters, caves) -> {
                        if (enters) {
                            there.add(key);
                            askedAt.putIfAbsent(key, time);
                        }
                    });
                    askedAt.keySet().retainAll(there);
                }
                if (time < 2 || frame % 15 != 0) {
                    continue;
                }
                int top = now.topLevel();
                for (int level = 0; level <= top; level++) {
                    int size = Node.SIZE << level;
                    int reach = 1500 / size + 1;
                    int cx = (int) Math.floor(now.x() / size);
                    for (int x = cx - reach; x <= cx + reach; x++) {
                        for (int z = -reach; z <= reach; z++) {
                            if (FarRings.drawn(now, level, x, 0, z)) {
                                Double asked = askedAt.get(Node.key(level, x, 0, z));
                                assertTrue(asked != null && time - asked >= 0.5, "level " + level + " at " + speed + " blocks a second: asked for "
                                        + (asked == null ? "never" : time - asked + " s before"));
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    void aJumpIsNoFlight() {
        CameraLead lead = new CameraLead();
        FarCamera here = new FarCamera(0, 90, 0, 250, 1500, 12, false, 0, 0);
        FarCamera there = new FarCamera(5000, 90, 0, 250, 1500, 12, false, 0, 0);
        lead.moved(0, 90, 0, 1);
        lead.moved(5000, 90, 0, 500_000_001L);
        assertEquals(there, lead.ahead(there));
        lead.moved(5000, 90, 0, 1_000_000_001L);
        assertEquals(here, lead.ahead(here));
    }
}
