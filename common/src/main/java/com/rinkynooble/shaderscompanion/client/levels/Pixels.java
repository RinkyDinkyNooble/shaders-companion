package com.rinkynooble.shaderscompanion.client.levels;

/** The size of the picture the game renders, 0 x 0 if it is unknown. */
record Pixels(int width, int height) {
    private static final double FULL_HD = 1920.0 * 1080.0;
    /** The part of a shader pack's cost that grows with the pixels, a guess. The rest is the same at every size. */
    private static final double GROWING = 0.8;

    /** What a shader pack costs at this size, against 1920 x 1080. */
    double cost() {
        double pixels = this.width > 0 && this.height > 0 ? this.width * (double) this.height : FULL_HD;
        return 1 - GROWING + GROWING * pixels / FULL_HD;
    }
}
