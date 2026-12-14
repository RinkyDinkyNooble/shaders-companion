package com.rinkynooble.shaderscompanion.client.cloud;

import java.util.Locale;
import java.util.stream.IntStream;

/**
 * The clouds' noise (API.md, "Clouds"): generated once per game on a worker from a fixed seed, so it is the same in
 * every game, and seamlessly tileable (the Perlin lattice and the Worley cells wrap modulo their counts across the
 * texture). Worley noise is used inverted, {@code 1 - F1} with F1 the distance to the nearest feature point in cell
 * sizes (one point per cell), clamped to 0..1; an fBm sums three octaves, each at twice the frequency, weighted
 * 0.625, 0.25 and 0.125. An octave with fewer than two texels per cell would only add texel-sized grain, so it is left
 * out (the last channels have two octaves, 0.75 and 0.25). Every channel is stretched to the full 0..255 range from
 * its own minimum and maximum (logged); the curl channels by their largest magnitude, so 0.5 stays 0.
 * <ul>
 * <li>shape, 128^3: R Perlin-Worley: {@code remap(perlin, worley - 1, 1, 0, 1)} with perlin a 3-octave Perlin fBm from
 * 8 lattice cells (stretched to 0..1 first) and worley the Worley fBm from {@link #SHAPE_CELLS} cells; G, B, A the
 * Worley fBm from 2, 4 and 8 times as many cells.</li>
 * <li>detail, 32^3: R, G, B the Worley fBm from {@link #DETAIL_CELLS}, 2 and 4 times as many cells; A 0 (spare).</li>
 * <li>2D noise, 512^2: R coverage noise, Perlin-Worley as the shape's R (Perlin from 8 cells, Worley from 8); G a
 * second, independent Perlin-Worley at half the frequency; B, A the curl (d/dy, -d/dx) of a smooth 2-octave Perlin fBm
 * from 4 cells.</li>
 * </ul>
 * The 3D volumes come with their mip levels (2 x 2 x 2 box filter, tileable as the sizes are powers of two).
 */
final class CloudNoise {
    static final int SHAPE = 128;
    static final int DETAIL = 32;
    static final int NOISE = 512;
    static final int SHAPE_CELLS = 4;
    static final int DETAIL_CELLS = 2;
    private static final int SHAPE_PERLIN = 8;
    private static final int NOISE_PERLIN = 8;
    private static final int NOISE_CELLS = 8;
    private static final int CURL_PERLIN = 4;
    private static final long SEED = 0x5C_C10D_5L;

    /** The generated textures: per 3D volume its mip levels (RGBA8, x fastest), and the 2D noise. */
    record Result(byte[][] shape, byte[][] detail, byte[] noise, long nanos, String summary) {
    }

    private CloudNoise() {
    }

    static Result generate() {
        long start = System.nanoTime();
        StringBuilder summary = new StringBuilder();
        byte[] shape = shape(summary);
        long shapeNanos = System.nanoTime() - start;
        byte[] detail = detail(summary);
        byte[] noise = noise2d(summary);
        byte[][] shapeMips = mips(shape, SHAPE);
        byte[][] detailMips = mips(detail, DETAIL);
        long nanos = System.nanoTime() - start;
        return new Result(shapeMips, detailMips, noise, nanos, String.format(Locale.ROOT, "%.0f ms (shape %.0f ms) on %d threads; raw ranges: %s", nanos / 1.0e6,
                shapeNanos / 1.0e6, Runtime.getRuntime().availableProcessors(), summary));
    }

    // The volumes

    private static byte[] shape(StringBuilder summary) {
        int n = SHAPE;
        int voxels = n * n * n;
        float[] perlin = new float[voxels];
        float[] r = new float[voxels];
        float[] g = new float[voxels];
        float[] b = new float[voxels];
        float[] a = new float[voxels];
        IntStream.range(0, n).parallel().forEach(z -> {
            for (int y = 0; y < n; y++) {
                for (int x = 0; x < n; x++) {
                    float u = (x + 0.5F) / n;
                    float v = (y + 0.5F) / n;
                    float w = (z + 0.5F) / n;
                    int i = (z * n + y) * n + x;
                    perlin[i] = perlinFbm3(u, v, w, SHAPE_PERLIN, 3, 11);
                    float w1 = worley3(u, v, w, SHAPE_CELLS, 21);
                    float w2 = worley3(u, v, w, SHAPE_CELLS * 2, 22);
                    float w4 = worley3(u, v, w, SHAPE_CELLS * 4, 23);
                    float w8 = worley3(u, v, w, SHAPE_CELLS * 8, 24);
                    float w16 = worley3(u, v, w, SHAPE_CELLS * 16, 25);
                    r[i] = fbm(w1, w2, w4);
                    g[i] = fbm(w2, w4, w8);
                    b[i] = fbm(w4, w8, w16);
                    // 8x: 32, 64 cells; 128 cells would be one texel each (left out)
                    a[i] = w8 * 0.75F + w16 * 0.25F;
                }
            }
        });
        stretch(perlin);
        for (int i = 0; i < voxels; i++) {
            r[i] = clamp01(remap(perlin[i], r[i] - 1.0F, 1.0F, 0.0F, 1.0F));
        }
        byte[] out = new byte[voxels * 4];
        summary.append("shape R ").append(pack(r, out, 0, 4)).append(", G ").append(pack(g, out, 1, 4)).append(", B ").append(pack(b, out, 2, 4))
                .append(", A ").append(pack(a, out, 3, 4));
        return out;
    }

    private static byte[] detail(StringBuilder summary) {
        int n = DETAIL;
        int voxels = n * n * n;
        float[] r = new float[voxels];
        float[] g = new float[voxels];
        float[] b = new float[voxels];
        IntStream.range(0, n).parallel().forEach(z -> {
            for (int y = 0; y < n; y++) {
                for (int x = 0; x < n; x++) {
                    float u = (x + 0.5F) / n;
                    float v = (y + 0.5F) / n;
                    float w = (z + 0.5F) / n;
                    int i = (z * n + y) * n + x;
                    float w1 = worley3(u, v, w, DETAIL_CELLS, 31);
                    float w2 = worley3(u, v, w, DETAIL_CELLS * 2, 32);
                    float w4 = worley3(u, v, w, DETAIL_CELLS * 4, 33);
                    float w8 = worley3(u, v, w, DETAIL_CELLS * 8, 34);
                    r[i] = fbm(w1, w2, w4);
                    g[i] = fbm(w2, w4, w8);
                    // 4x: 8, 16 cells; 32 cells would be one texel each (left out)
                    b[i] = w4 * 0.75F + w8 * 0.25F;
                }
            }
        });
        byte[] out = new byte[voxels * 4];
        summary.append("; detail R ").append(pack(r, out, 0, 4)).append(", G ").append(pack(g, out, 1, 4)).append(", B ").append(pack(b, out, 2, 4));
        return out;
    }

    private static byte[] noise2d(StringBuilder summary) {
        int n = NOISE;
        int texels = n * n;
        float[] perlinR = new float[texels];
        float[] worleyR = new float[texels];
        float[] perlinG = new float[texels];
        float[] worleyG = new float[texels];
        float[] stream = new float[texels];
        IntStream.range(0, n).parallel().forEach(y -> {
            for (int x = 0; x < n; x++) {
                float u = (x + 0.5F) / n;
                float v = (y + 0.5F) / n;
                int i = y * n + x;
                perlinR[i] = perlinFbm2(u, v, NOISE_PERLIN, 3, 41);
                worleyR[i] = fbm(worley2(u, v, NOISE_CELLS, 42), worley2(u, v, NOISE_CELLS * 2, 43), worley2(u, v, NOISE_CELLS * 4, 44));
                perlinG[i] = perlinFbm2(u, v, NOISE_PERLIN / 2, 3, 51);
                worleyG[i] = fbm(worley2(u, v, NOISE_CELLS / 2, 52), worley2(u, v, NOISE_CELLS, 53), worley2(u, v, NOISE_CELLS * 2, 54));
                stream[i] = perlinFbm2(u, v, CURL_PERLIN, 2, 61);
            }
        });
        stretch(perlinR);
        stretch(perlinG);
        float[] r = new float[texels];
        float[] g = new float[texels];
        for (int i = 0; i < texels; i++) {
            r[i] = clamp01(remap(perlinR[i], worleyR[i] - 1.0F, 1.0F, 0.0F, 1.0F));
            g[i] = clamp01(remap(perlinG[i], worleyG[i] - 1.0F, 1.0F, 0.0F, 1.0F));
        }
        // Curl of the stream function by central differences (wrapping), in texels
        float[] curlX = new float[texels];
        float[] curlY = new float[texels];
        float largest = 0.0F;
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                float dx = stream[y * n + (x + 1) % n] - stream[y * n + (x + n - 1) % n];
                float dy = stream[((y + 1) % n) * n + x] - stream[((y + n - 1) % n) * n + x];
                curlX[y * n + x] = dy * 0.5F;
                curlY[y * n + x] = -dx * 0.5F;
                largest = Math.max(largest, Math.max(Math.abs(dx), Math.abs(dy)) * 0.5F);
            }
        }
        byte[] out = new byte[texels * 4];
        summary.append("; 2D R ").append(pack(r, out, 0, 4)).append(", G ").append(pack(g, out, 1, 4));
        float scale = largest > 0.0F ? 1.0F / largest : 1.0F;
        for (int i = 0; i < texels; i++) {
            out[i * 4 + 2] = (byte) Math.round(127.5F + 127.5F * curlX[i] * scale);
            out[i * 4 + 3] = (byte) Math.round(127.5F + 127.5F * curlY[i] * scale);
        }
        summary.append(String.format(Locale.ROOT, ", curl largest %.4f per texel", largest));
        return out;
    }

    // Mip levels

    private static byte[][] mips(byte[] level0, int size) {
        int levels = Integer.numberOfTrailingZeros(size) + 1;
        byte[][] mips = new byte[levels][];
        mips[0] = level0;
        for (int level = 1; level < levels; level++) {
            int n = size >> level;
            int m = n * 2;
            byte[] src = mips[level - 1];
            byte[] dst = new byte[n * n * n * 4];
            for (int z = 0; z < n; z++) {
                for (int y = 0; y < n; y++) {
                    for (int x = 0; x < n; x++) {
                        for (int c = 0; c < 4; c++) {
                            int sum = 0;
                            for (int k = 0; k < 8; k++) {
                                int sx = x * 2 + (k & 1);
                                int sy = y * 2 + (k >> 1 & 1);
                                int sz = z * 2 + (k >> 2);
                                sum += src[((sz * m + sy) * m + sx) * 4 + c] & 255;
                            }
                            dst[((z * n + y) * n + x) * 4 + c] = (byte) ((sum + 4) >> 3);
                        }
                    }
                }
            }
            mips[level] = dst;
        }
        return mips;
    }

    // Packing

    /** Stretches values to 0..1 by their minimum and maximum; returns "min..max" of the raw values. */
    private static String stretch(float[] values) {
        float min = Float.MAX_VALUE;
        float max = -Float.MAX_VALUE;
        for (float value : values) {
            min = Math.min(min, value);
            max = Math.max(max, value);
        }
        float scale = max > min ? 1.0F / (max - min) : 0.0F;
        for (int i = 0; i < values.length; i++) {
            values[i] = (values[i] - min) * scale;
        }
        return String.format(Locale.ROOT, "%.3f..%.3f", min, max);
    }

    /** Stretches a channel to 0..255 into every {@code stride}th byte from {@code offset}; returns its raw range. */
    private static String pack(float[] values, byte[] out, int offset, int stride) {
        String range = stretch(values);
        for (int i = 0; i < values.length; i++) {
            out[i * stride + offset] = (byte) Math.round(values[i] * 255.0F);
        }
        return range;
    }

    private static float remap(float value, float oldMin, float oldMax, float newMin, float newMax) {
        return newMin + (value - oldMin) / (oldMax - oldMin) * (newMax - newMin);
    }

    private static float clamp01(float value) {
        return value < 0.0F ? 0.0F : Math.min(value, 1.0F);
    }

    private static float fbm(float a, float b, float c) {
        return a * 0.625F + b * 0.25F + c * 0.125F;
    }

    // Noise functions; coordinates u, v, w in 0..1 across one period of the texture

    private static long mix(long h) {
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 33;
        h *= 0xC4CEB9FE1A85EC53L;
        h ^= h >>> 33;
        return h;
    }

    private static long hash(int x, int y, int z, int salt) {
        return mix(SEED + salt * 0x9E3779B97F4A7C15L + x * 0xC2B2AE3D27D4EB4FL + y * 0x165667B19E3779F9L + z * 0xD6E8FEB86659FD93L);
    }

    /** Inverted Worley in 3D: {@code 1 - F1} for {@code cells} cells per period, clamped to 0..1. */
    static float worley3(float u, float v, float w, int cells, int salt) {
        float px = u * cells;
        float py = v * cells;
        float pz = w * cells;
        int ix = (int) Math.floor(px);
        int iy = (int) Math.floor(py);
        int iz = (int) Math.floor(pz);
        float best = Float.MAX_VALUE;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dx = -1; dx <= 1; dx++) {
                    int cx = ix + dx;
                    int cy = iy + dy;
                    int cz = iz + dz;
                    long h = hash(Math.floorMod(cx, cells), Math.floorMod(cy, cells), Math.floorMod(cz, cells), salt);
                    float fx = cx + (h & 0xFFFF) / 65536.0F - px;
                    float fy = cy + (h >>> 16 & 0xFFFF) / 65536.0F - py;
                    float fz = cz + (h >>> 32 & 0xFFFF) / 65536.0F - pz;
                    float d = fx * fx + fy * fy + fz * fz;
                    if (d < best) {
                        best = d;
                    }
                }
            }
        }
        return 1.0F - Math.min((float) Math.sqrt(best), 1.0F);
    }

    /** Inverted Worley in 2D. */
    static float worley2(float u, float v, int cells, int salt) {
        float px = u * cells;
        float py = v * cells;
        int ix = (int) Math.floor(px);
        int iy = (int) Math.floor(py);
        float best = Float.MAX_VALUE;
        for (int dy = -1; dy <= 1; dy++) {
            for (int dx = -1; dx <= 1; dx++) {
                int cx = ix + dx;
                int cy = iy + dy;
                long h = hash(Math.floorMod(cx, cells), Math.floorMod(cy, cells), 0, salt);
                float fx = cx + (h & 0xFFFF) / 65536.0F - px;
                float fy = cy + (h >>> 16 & 0xFFFF) / 65536.0F - py;
                float d = fx * fx + fy * fy;
                if (d < best) {
                    best = d;
                }
            }
        }
        return 1.0F - Math.min((float) Math.sqrt(best), 1.0F);
    }

    private static float fade(float t) {
        return t * t * t * (t * (t * 6.0F - 15.0F) + 10.0F);
    }

    private static float lerp(float a, float b, float t) {
        return a + (b - a) * t;
    }

    private static float grad3(long h, float x, float y, float z) {
        int g = (int) (h & 15);
        float a = g < 8 ? x : y;
        float b = g < 4 ? y : g == 12 || g == 14 ? x : z;
        return ((g & 1) == 0 ? a : -a) + ((g & 2) == 0 ? b : -b);
    }

    /** Tileable gradient noise in 3D, about -1..1, with {@code period} lattice cells per period. */
    static float perlin3(float u, float v, float w, int period, int salt) {
        float px = u * period;
        float py = v * period;
        float pz = w * period;
        int ix = (int) Math.floor(px);
        int iy = (int) Math.floor(py);
        int iz = (int) Math.floor(pz);
        float fx = px - ix;
        float fy = py - iy;
        float fz = pz - iz;
        int x0 = Math.floorMod(ix, period);
        int y0 = Math.floorMod(iy, period);
        int z0 = Math.floorMod(iz, period);
        int x1 = (x0 + 1) % period;
        int y1 = (y0 + 1) % period;
        int z1 = (z0 + 1) % period;
        float a = grad3(hash(x0, y0, z0, salt), fx, fy, fz);
        float b = grad3(hash(x1, y0, z0, salt), fx - 1, fy, fz);
        float c = grad3(hash(x0, y1, z0, salt), fx, fy - 1, fz);
        float d = grad3(hash(x1, y1, z0, salt), fx - 1, fy - 1, fz);
        float e = grad3(hash(x0, y0, z1, salt), fx, fy, fz - 1);
        float f = grad3(hash(x1, y0, z1, salt), fx - 1, fy, fz - 1);
        float g = grad3(hash(x0, y1, z1, salt), fx, fy - 1, fz - 1);
        float h = grad3(hash(x1, y1, z1, salt), fx - 1, fy - 1, fz - 1);
        float sx = fade(fx);
        float sy = fade(fy);
        float sz = fade(fz);
        return lerp(lerp(lerp(a, b, sx), lerp(c, d, sx), sy), lerp(lerp(e, f, sx), lerp(g, h, sx), sy), sz);
    }

    private static float grad2(long h, float x, float y) {
        double angle = (h & 0xFFFF) / 65536.0 * Math.PI * 2.0;
        return (float) (Math.cos(angle) * x + Math.sin(angle) * y);
    }

    /** Tileable gradient noise in 2D, about -0.7..0.7. */
    static float perlin2(float u, float v, int period, int salt) {
        float px = u * period;
        float py = v * period;
        int ix = (int) Math.floor(px);
        int iy = (int) Math.floor(py);
        float fx = px - ix;
        float fy = py - iy;
        int x0 = Math.floorMod(ix, period);
        int y0 = Math.floorMod(iy, period);
        int x1 = (x0 + 1) % period;
        int y1 = (y0 + 1) % period;
        float a = grad2(hash(x0, y0, 0, salt), fx, fy);
        float b = grad2(hash(x1, y0, 0, salt), fx - 1, fy);
        float c = grad2(hash(x0, y1, 0, salt), fx, fy - 1);
        float d = grad2(hash(x1, y1, 0, salt), fx - 1, fy - 1);
        float sx = fade(fx);
        return lerp(lerp(a, b, sx), lerp(c, d, sx), fade(fy));
    }

    /** fBm of {@code octaves} octaves of {@link #perlin3}, each at twice the frequency and half the amplitude. */
    static float perlinFbm3(float u, float v, float w, int period, int octaves, int salt) {
        float sum = 0.0F;
        float amplitude = 1.0F;
        float total = 0.0F;
        for (int o = 0; o < octaves; o++) {
            sum += perlin3(u, v, w, period << o, salt * 31 + o) * amplitude;
            total += amplitude;
            amplitude *= 0.5F;
        }
        return sum / total;
    }

    static float perlinFbm2(float u, float v, int period, int octaves, int salt) {
        float sum = 0.0F;
        float amplitude = 1.0F;
        float total = 0.0F;
        for (int o = 0; o < octaves; o++) {
            sum += perlin2(u, v, period << o, salt * 31 + o) * amplitude;
            total += amplitude;
            amplitude *= 0.5F;
        }
        return sum / total;
    }
}
