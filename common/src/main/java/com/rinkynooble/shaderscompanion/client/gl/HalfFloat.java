package com.rinkynooble.shaderscompanion.client.gl;

/** Half floats (GL_HALF_FLOAT); Java 17 has no conversion of its own. What is past the largest, 65504, becomes it. */
public final class HalfFloat {
    /** The smallest half float with a whole mantissa; below it they are multiples of {@link #STEP}. */
    private static final float SMALLEST = 6.103515625E-5F;
    private static final float STEP = 5.9604645E-8F;
    /** What the exponents of floats and half floats are counted from lies this far apart. */
    private static final int BIAS = 127 - 15;

    private HalfFloat() {
    }

    /** The nearest half float. */
    public static short of(float value) {
        int sign = Float.floatToRawIntBits(value) >>> 16 & 0x8000;
        float size = Math.abs(value);
        // (A carry out of the mantissa goes into the exponent, as it should)
        int half = size < SMALLEST ? Math.round(size / STEP) : Math.min((Float.floatToRawIntBits(size) + 0x1000 >>> 13) - (BIAS << 10), 0x7BFF);
        return (short) (sign | half);
    }

    /** The largest half float not above a value of at least 0. */
    public static short below(float value) {
        short half = of(value);
        return half > 0 && toFloat(half) > value ? (short) (half - 1) : half;
    }

    public static float toFloat(short half) {
        int exponent = half >>> 10 & 0x1F;
        int mantissa = half & 0x3FF;
        float size = exponent == 0 ? mantissa * STEP : Float.intBitsToFloat(exponent + BIAS << 23 | mantissa << 13);
        return half < 0 ? -size : size;
    }
}
