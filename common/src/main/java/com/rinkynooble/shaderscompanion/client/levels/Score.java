package com.rinkynooble.shaderscompanion.client.levels;

/** Turns the card's points and the screen size into the score: 100 is an RTX 5050 on a 1920 x 1080 screen. */
final class Score {
    private static final double FULL_HD = 1920.0 * 1080.0;
    /** The part of a frame's cost that grows with the screen (a guess, to be measured). The rest is the same on every screen. */
    private static final double SCREEN_PART = 0.8;

    private Score() {
    }

    static int of(double cardPoints, int width, int height) {
        double screen = width > 0 && height > 0 ? width * (double) height / FULL_HD : 1;
        return (int) Math.round(cardPoints / (1 - SCREEN_PART + SCREEN_PART * screen));
    }
}
