package com.rinkynooble.shaderscompanion.client.world;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** A distant entity's places, played back behind the server. */
class PlaybackTest {
    private final Playback playback = new Playback();

    private void add(int tick, int interval, double x) {
        playback.add(tick, interval, x, 64.0, 0.0, 0.0F, 0.0F, 0.0F, new float[0]);
    }

    private double at(double tick) {
        playback.sample(tick);
        return playback.x;
    }

    @Test
    void itMovesStraightBetweenTwoPlaces() {
        add(100, 4, 0.0);
        add(104, 4, 8.0);
        assertEquals(0.0, at(98));
        assertEquals(4.0, at(102));
        assertEquals(8.0, at(104));
        assertEquals(8.0, at(110), "nothing newer: it waits there");
    }

    @Test
    void whatStoodStillStartsWhenItStarted() {
        add(100, 4, 0.0);
        // Nothing was sent for 10 seconds, for it stood
        add(300, 4, 1.0);
        assertEquals(0.0, at(296));
        assertEquals(0.5, at(298));
    }

    @Test
    void aLongFlightKeepsOnlyTheLastPlaces() {
        for (int i = 0; i <= 50; i++) {
            add(i * 2, 2, i);
        }
        for (double tick = 90; tick <= 100; tick += 0.5) {
            assertEquals(tick / 2.0, at(tick), 1e-9);
        }
    }

    @Test
    void aTeleportIsNoFlight() {
        add(100, 4, 0.0);
        add(104, 4, 2000.0);
        for (double tick = 100; tick <= 104; tick += 0.25) {
            double x = at(tick);
            assertTrue(x == 0.0 || x == 2000.0, "at " + x);
        }
    }

    @Test
    void aServerThatStartsCountingAnewIsFollowed() {
        add(100_000, 4, 5.0);
        add(20, 4, 6.0);
        add(24, 4, 8.0);
        assertEquals(7.0, at(22));
    }

    @Test
    void anglesTurnTheShortWay() {
        playback.add(0, 4, 0, 0, 0, 170.0F, 10.0F, -170.0F, new float[]{175.0F, 300.0F, 1000.0F});
        playback.add(4, 4, 0, 0, 0, -170.0F, 20.0F, 170.0F, new float[]{-175.0F, 330.0F, 1100.0F});
        playback.sample(2);
        assertEquals(180.0F, playback.angle[0], 1e-3F);
        assertEquals(15.0F, playback.angle[1], 1e-3F);
        assertEquals(-180.0F, playback.angle[2], 1e-3F);
        assertEquals(180.0F, playback.part[0], 1e-3F);
        assertEquals(315.0F, playback.part[1], 1e-3F);
        assertEquals(1050.0F, playback.part[2], 1e-3F, "a wheel's angle counts up");
    }

    @Test
    void theClockFollowsAServerThatLags() {
        ServerClock clock = new ServerClock();
        clock.heard(1000);
        // The server does 10 ticks a second, the client 20; a message every 4 of the server's
        double last = clock.now();
        for (int i = 1; i <= 200; i++) {
            clock.tick();
            assertTrue(clock.now() >= last - 2.0, "it doesn't jump back");
            if (i % 8 == 0) {
                clock.heard(1000 + i / 2);
            }
            last = clock.now();
        }
        assertEquals(1100.0, clock.now(), 20.0);
        clock.heard(50_000);
        assertEquals(50_000.0, clock.now());
    }
}
