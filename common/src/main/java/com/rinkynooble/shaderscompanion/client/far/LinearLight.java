package com.rinkynooble.shaderscompanion.client.far;

/**
 * Colours averaged in linear light (a channel decoded with power 2.2, as shader packs decode textures) and encoded back,
 * as Minecraft's own mipmaps are ({@code MipmapGenerator.gammaBlend}): a flat face is then as bright as the chunk
 * terrain's texture looks from afar, where a pixel covers many texels. An average of the encoded values is darker the
 * more a texture varies: 2% on grass, 6 to 12% on dirt, cobblestone, leaves and grass block sides.
 * <p>
 * RGBA8 has red in the low byte; linear values run from 0 to 255 too.
 */
final class LinearLight {
    /** Most texels of a rectangle read each way: a large one (a high resolution pack's) is sampled evenly. */
    static final int MOST_SAMPLES = 32;
    private static final double[] LINEAR = new double[256];

    static {
        for (int channel = 0; channel < 256; channel++) {
            LINEAR[channel] = 255.0 * Math.pow(channel / 255.0, 2.2);
        }
    }

    /** A picture's texels, as 0xAABBGGRR. */
    @FunctionalInterface
    interface Texels {
        int at(int x, int y);
    }

    private LinearLight() {
    }

    /** An encoded channel (its low 8 bits) in linear light. */
    static double linear(int channel) {
        return LINEAR[channel & 0xFF];
    }

    /** A rectangle's mean in linear light: red, green and blue times alpha, then the mean alpha (0 to 1). */
    static float[] mean(Texels texels, int x0, int y0, int x1, int y1) {
        int width = x1 - x0;
        int height = y1 - y0;
        int columns = Math.min(width, MOST_SAMPLES);
        int rows = Math.min(height, MOST_SAMPLES);
        if (columns <= 0 || rows <= 0) {
            return new float[4];
        }
        double r = 0;
        double g = 0;
        double b = 0;
        double a = 0;
        for (int row = 0; row < rows; row++) {
            // The middle of each of the equal parts the side is cut into: every texel of a side of up to MOST_SAMPLES
            int y = y0 + (2 * row + 1) * height / (2 * rows);
            for (int column = 0; column < columns; column++) {
                int c = texels.at(x0 + (2 * column + 1) * width / (2 * columns), y);
                double alpha = (c >>> 24) / 255.0;
                r += linear(c) * alpha;
                g += linear(c >> 8) * alpha;
                b += linear(c >> 16) * alpha;
                a += alpha;
            }
        }
        double n = (double) rows * columns;
        return new float[]{(float) (r / n), (float) (g / n), (float) (b / n), (float) (a / n)};
    }

    /** RGBA8 from linear means times alpha and the mean alpha; the alpha byte is the coverage (0 to 1). */
    static int rgba(double r, double g, double b, double alpha, double coverage) {
        if (alpha <= 0) {
            return 0;
        }
        return encoded(r / alpha) | encoded(g / alpha) << 8 | encoded(b / alpha) << 16 | (int) Math.round(Math.max(0, Math.min(1, coverage)) * 255) << 24;
    }

    /** A linear value as an encoded channel. */
    private static int encoded(double linear) {
        return (int) Math.round(255.0 * Math.pow(Math.max(0, Math.min(255, linear)) / 255.0, 1.0 / 2.2));
    }

    /** An RGBA8 colour times a tint (0xRRGGBB), encoded values as Minecraft multiplies them; alpha kept. */
    static int multiply(int rgba, int rgb) {
        int r = (rgba & 0xFF) * (rgb >> 16 & 0xFF) / 255;
        int g = (rgba >> 8 & 0xFF) * (rgb >> 8 & 0xFF) / 255;
        int b = (rgba >> 16 & 0xFF) * (rgb & 0xFF) / 255;
        return r | g << 8 | b << 16 | rgba & 0xFF000000;
    }
}
