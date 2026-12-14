package com.rinkynooble.shaderscompanion.client.fog;

import com.rinkynooble.shaderscompanion.client.fog.FogLand.Climate;
import com.rinkynooble.shaderscompanion.client.fog.FogLand.Look;
import com.rinkynooble.shaderscompanion.client.gl.HalfFloat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.IntUnaryOperator;

/**
 * The numbers of the fog's ground map (API.md, "Fog", {@code fog_map}), worked out from the land on the fog's worker: how
 * far a place lies below the land within about 300 blocks (a valley holds fog, a ridge stands out of it), how wet it is,
 * how much of each style its biomes have, and what falls there. Eased from what was shown, so nothing jumps as land
 * becomes known or the settings change. One per world; the render thread reads what is shown while the next is made,
 * which may mix two maps that are a step apart.
 */
final class FogMap {
    static final int SIZE = FogLand.SIZE;
    /** The land, the weights of styles 0 to 3 and 4 to 7, the biomes' tint, what falls from the sky: four values a texel each. */
    static final int SLICES = 5;
    static final int VALUES = SLICES * 4;
    /** A map goes up in pieces of this many rows. */
    static final int ROWS = 32;
    /** Where the styles' weights, the tint and what falls begin among a texel's values. */
    static final int STYLES = 4;
    static final int TINT = 12;
    static final int FALLS = 16;
    private static final int CELLS = SIZE * SIZE;
    /** Cells (256 blocks) within which unknown land has the nearest known land's weather, gone at twice that. */
    private static final float NEAR_KNOWN = 16.0F;
    /** This many known cells speak for the land beyond them (render distance 5 loads 169 with the edge). */
    private static final int ENOUGH_KNOWN = 150;

    /** What became of a map: per piece of rows a bit for each slice that changed, and whether all of it is at its values. */
    record Made(int[] changed, boolean settled) {
    }

    /** Per cell the chunk shown ({@link FogLand#key}). */
    private final long[] chunk = new long[CELLS];
    private final float[] shown = new float[CELLS * VALUES];
    /** The same as half floats, slice after slice, as the texture takes them. */
    final short[] texels = new short[CELLS * VALUES];
    private final byte[] falls = new byte[CELLS];
    private final int[] nearest = new int[CELLS];
    private final List<float[]> fields = new ArrayList<>();
    private int fieldsUsed;

    FogMap() {
        Arrays.fill(this.chunk, Long.MIN_VALUE);
    }

    /**
     * Works the map out around a chunk. {@code atCamera}: what falls where the camera is, for while little land is known;
     * {@code ease}: go only a part of the way from what is shown.
     */
    Made make(FogLand land, Look look, int centreX, int centreZ, byte atCamera, boolean ease) {
        int minX = centreX - SIZE / 2;
        int minZ = centreZ - SIZE / 2;
        this.fieldsUsed = 0;
        Places places = new Places(this, look);
        places.read(land, minX, minZ, this.falls);
        places.spread();
        float[] wets = this.field();
        float[] snows = this.field();
        spreadFalls(this.falls, this.nearest, atCamera, wets, snows);
        // Every cell has some weather, so plain means: over about 100 blocks from edge to edge of a border, and over some
        // 500 for the clouds above it
        float[] cover = this.copy(wets);
        blur(wets, 2, 2);
        blur(snows, 2, 2);
        blur(cover, 7, 3);
        int[] changed = new int[SIZE / ROWS];
        float[] value = new float[VALUES];
        boolean settled = true;
        for (int i = 0; i < CELLS; i++) {
            places.values(i, value);
            // (The blurs' running sums can end a hair under 0)
            value[FALLS] = clamp(wets[i]);
            value[FALLS + 1] = Math.min(clamp(snows[i]), value[FALLS]);
            value[FALLS + 2] = clamp(cover[i]);
            settled &= this.show(minX + i % SIZE, minZ + i / SIZE, value, ease, changed);
        }
        return new Made(changed, settled);
    }

    /**
     * Moves a chunk's values to or toward new ones, a slice only when it is more than a quarter of a block or a hundredth
     * off. Whether it has arrived.
     */
    private boolean show(int x, int z, float[] value, boolean ease, int[] changed) {
        int cell = FogLand.cell(x, z);
        long key = FogLand.key(x, z);
        boolean same = ease && this.chunk[cell] == key;
        this.chunk[cell] = key;
        boolean settled = true;
        for (int slice = 0; slice < SLICES; slice++) {
            int first = slice * 4;
            int at = cell * VALUES + first;
            float apart = 0.0F;
            for (int c = 0; c < 4 && same; c++) {
                apart = Math.max(apart, Math.abs(value[first + c] - this.shown[at + c]) * (first + c < 2 ? 4.0F : 100.0F));
            }
            if (same && apart <= 1.0F) {
                continue;
            }
            boolean part = apart * 0.6F > 1.0F;
            settled &= !part;
            for (int c = 0; c < 4; c++) {
                float old = this.shown[at + c];
                float v = part ? old + (value[first + c] - old) * 0.4F : value[first + c];
                this.shown[at + c] = v;
                this.texels[(slice * CELLS + cell) * 4 + c] = HalfFloat.of(v);
            }
            changed[cell / SIZE / ROWS] |= 1 << slice;
        }
        return settled;
    }

    /** The land and its biomes around the camera, read and blurred, and what a place's fog is made of. */
    private static final class Places {
        private final Look look;
        /** Where land is known, and what it has; blurred over two chunks to each side, a value over the known is its mean. */
        private final float[] known;
        private final float[] ground;
        private final float[] water;
        private final float[] moisture;
        private final float[][] weight;
        private final float[][] tint;
        /** The known land and its height over one chunk to each side, and over some 300 blocks. */
        private final float[] near;
        private final float[] nearGround;
        private final float[] wide;
        private final float[] wideGround;

        Places(FogMap map, Look look) {
            this.look = look;
            this.known = map.field();
            this.ground = map.field();
            this.water = map.field();
            this.moisture = map.field();
            this.weight = new float[look.places()][];
            Arrays.setAll(this.weight, place -> map.field());
            this.tint = new float[][]{map.field(), map.field(), map.field()};
            this.near = map.field();
            this.nearGround = map.field();
            this.wide = map.field();
            this.wideGround = map.field();
        }

        void read(FogLand land, int minX, int minZ, byte[] falls) {
            synchronized (land) {
                for (int i = 0; i < CELLS; i++) {
                    int x = minX + i % SIZE;
                    int z = minZ + i / SIZE;
                    int cell = FogLand.cell(x, z);
                    falls[i] = FogLand.FALLS_UNKNOWN;
                    if (land.chunk[cell] != FogLand.key(x, z)) {
                        continue;
                    }
                    Climate climate = this.look.of(land.biome[cell]);
                    falls[i] = land.falls[cell];
                    this.known[i] = 1.0F;
                    this.ground[i] = land.ground[cell];
                    this.water[i] = land.water[cell];
                    this.moisture[i] = climate.moisture();
                    if (climate.place() >= 0) {
                        this.weight[climate.place()][i] = climate.density();
                    }
                    for (int c = 0; c < 3; c++) {
                        this.tint[c][i] = climate.color()[c];
                    }
                }
            }
        }

        void spread() {
            System.arraycopy(this.known, 0, this.near, 0, CELLS);
            System.arraycopy(this.ground, 0, this.nearGround, 0, CELLS);
            blur(this.near, 1, 1);
            blur(this.nearGround, 1, 1);
            System.arraycopy(this.known, 0, this.wide, 0, CELLS);
            System.arraycopy(this.ground, 0, this.wideGround, 0, CELLS);
            // Three box blurs, 7 chunks to each side: about a Gaussian of 120 blocks, reaching some 300
            blur(this.wide, 7, 3);
            blur(this.wideGround, 7, 3);
            blur(this.known, 2, 2);
            blur(this.water, 2, 2);
            blur(this.moisture, 2, 2);
            for (float[] field : this.weight) {
                blur(field, 2, 2);
            }
            for (float[] field : this.tint) {
                blur(field, 2, 2);
            }
        }

        /**
         * A cell's slices but the last: the top of the fog (world Y at full strength), the ground (world Y), how much fog the
         * place collects (0 to 1), moisture; the weights of the styles (a biome's density in its own style's); the tint.
         */
        void values(int i, float[] value) {
            boolean land = this.known[i] > 1.0E-3F;
            float mean = this.wide[i] > 1.0E-3F ? this.wideGround[i] / this.wide[i] : 64.0F;
            float here = this.near[i] > 1.0E-3F ? this.nearGround[i] / this.near[i] : mean;
            float wet = land ? this.water[i] / this.known[i] : 0.0F;
            float damp = land ? this.moisture[i] / this.known[i] : this.look.unknown().moisture();
            float below = Math.max(mean - here, 0.0F);
            float above = Math.max(here - mean, 0.0F);
            float total = clamp(damp * 0.85F + wet * 0.5F);
            // Flat land keeps a thin layer, a hollow 20 blocks deep or a lake fills up, a ridge sheds it; dry land has none
            float collects = clamp(0.35F + below / 20.0F + 0.35F * wet);
            value[0] = here + this.look.height() * (5.0F + 8.0F * total + 5.0F * wet + 0.65F * Math.min(below, 48.0F));
            value[1] = here;
            value[2] = smooth(clamp((total - 0.08F) / 0.5F)) * collects * (float) Math.exp(-above / 14.0F);
            value[3] = total;
            for (int k = 0; k < this.weight.length; k++) {
                value[STYLES + k] = land ? this.weight[k][i] / this.known[i] : k == this.look.unknown().place() ? 1.0F : 0.0F;
            }
            for (int c = 0; c < 3; c++) {
                value[TINT + c] = land ? this.tint[c][i] / this.known[i] : 1.0F;
            }
            value[TINT + 3] = 1.0F;
        }
    }

    // What falls from the sky

    /**
     * What falls on every cell, as shares (wet: rain or snow; snow: the part of it that is snow). Known land has its own.
     * Unknown land has the nearest known land's within {@link #NEAR_KNOWN} cells of it and, from twice that on, one value:
     * the mean of all known land, so a patch at the edge of the loaded chunks doesn't decide for the kilometres behind it.
     * While few cells are known that mean leans on what falls where the camera is ({@code atCamera}).
     */
    private static void spreadFalls(byte[] falls, int[] nearest, byte atCamera, float[] wet, float[] snow) {
        int known = 0;
        float meanWet = 0.0F;
        float meanSnow = 0.0F;
        for (int i = 0; i < CELLS; i++) {
            nearest[i] = falls[i] == FogLand.FALLS_UNKNOWN ? -1 : i;
            if (nearest[i] >= 0) {
                known++;
                meanWet += wetOf(falls[i]);
                meanSnow += snowOf(falls[i]);
            }
        }
        float sure = smooth(Math.min(1.0F, known / (float) ENOUGH_KNOWN));
        meanWet = wetOf(atCamera) * (1.0F - sure) + meanWet / Math.max(1, known) * sure;
        meanSnow = snowOf(atCamera) * (1.0F - sure) + meanSnow / Math.max(1, known) * sure;
        if (known > 0) {
            findNearest(nearest);
        }
        for (int i = 0; i < CELLS; i++) {
            float own = 0.0F;
            if (nearest[i] >= 0) {
                float away = (float) Math.sqrt(apart(nearest[i], i % SIZE, i / SIZE));
                own = 1.0F - smooth(clamp(away / NEAR_KNOWN - 1.0F));
            }
            wet[i] = own == 0.0F ? meanWet : wetOf(falls[nearest[i]]) * own + meanWet * (1.0F - own);
            snow[i] = own == 0.0F ? meanSnow : snowOf(falls[nearest[i]]) * own + meanSnow * (1.0F - own);
        }
    }

    private static float wetOf(byte falls) {
        return falls == FogLand.FALLS_RAIN || falls == FogLand.FALLS_SNOW ? 1.0F : 0.0F;
    }

    private static float snowOf(byte falls) {
        return falls == FogLand.FALLS_SNOW ? 1.0F : 0.0F;
    }

    /**
     * Gives every cell without one (-1) the nearest cell that has one: two sweeps that hand the nearest found so far on,
     * near enough to exact.
     */
    private static void findNearest(int[] nearest) {
        for (int sweep = 0; sweep < 2; sweep++) {
            int way = sweep == 0 ? -1 : 1;
            for (int k = 0; k < CELLS; k++) {
                int i = sweep == 0 ? k : CELLS - 1 - k;
                int x = i % SIZE;
                int z = i / SIZE;
                for (int side = 0; side < 4; side++) {
                    int nx = x + (side == 3 ? way : side - 1);
                    int nz = side == 3 ? z : z + way;
                    if (nx < 0 || nx >= SIZE || nz < 0 || nz >= SIZE) {
                        continue;
                    }
                    int other = nearest[nz * SIZE + nx];
                    if (other >= 0 && (nearest[i] < 0 || apart(other, x, z) < apart(nearest[i], x, z))) {
                        nearest[i] = other;
                    }
                }
            }
        }
    }

    private static int apart(int cell, int x, int z) {
        int dx = cell % SIZE - x;
        int dz = cell / SIZE - z;
        return dx * dx + dz * dz;
    }

    // Fields of a value a cell

    /** A field of zeros for this map (the last one's are used again). */
    private float[] field() {
        if (this.fieldsUsed == this.fields.size()) {
            this.fields.add(new float[CELLS]);
        }
        float[] field = this.fields.get(this.fieldsUsed++);
        Arrays.fill(field, 0.0F);
        return field;
    }

    private float[] copy(float[] field) {
        float[] copy = this.field();
        System.arraycopy(field, 0, copy, 0, CELLS);
        return copy;
    }

    /** Box blurs along both axes, edges repeated; the same on values and weights, so their quotient is a mean. */
    private static void blur(float[] field, int radius, int times) {
        float[] line = new float[SIZE];
        float scale = 1.0F / (2 * radius + 1);
        for (int t = 0; t < times; t++) {
            for (int axis = 0; axis < 2; axis++) {
                int step = axis == 0 ? 1 : SIZE;
                int next = axis == 0 ? SIZE : 1;
                for (int row = 0; row < SIZE; row++) {
                    int start = row * next;
                    for (int i = 0; i < SIZE; i++) {
                        line[i] = field[start + i * step];
                    }
                    double sum = 0.0;
                    for (int i = -radius; i <= radius; i++) {
                        sum += line[Math.max(0, Math.min(SIZE - 1, i))];
                    }
                    for (int i = 0; i < SIZE; i++) {
                        field[start + i * step] = (float) (sum * scale);
                        sum += line[Math.min(SIZE - 1, i + radius + 1)] - line[Math.max(0, i - radius)];
                    }
                }
            }
        }
    }

    private static float clamp(float v) {
        return Math.max(0.0F, Math.min(1.0F, v));
    }

    private static float smooth(float v) {
        return v * v * (3.0F - 2.0F * v);
    }

    // What is shown

    /** The values shown at a chunk: {top, ground, amount, moisture}, the styles' weights, the tint and 1, what falls: {share, snow, wide, 0}. */
    float[] valuesAt(int chunkX, int chunkZ) {
        int cell = FogLand.cell(chunkX, chunkZ);
        return Arrays.copyOfRange(this.shown, cell * VALUES, cell * VALUES + VALUES);
    }

    /** One of them; NaN where the map shows another chunk. */
    float valueAt(int chunkX, int chunkZ, int value) {
        int cell = FogLand.cell(chunkX, chunkZ);
        return this.chunk[cell] == FogLand.key(chunkX, chunkZ) ? this.shown[cell * VALUES + value] : Float.NaN;
    }

    /** A picture of the map around a chunk, an ABGR pixel each: red how much fog, green how far its top is above the ground, blue the ground's height. */
    int[] picture(int centreX, int centreZ) {
        return picture(centreX, centreZ, at -> color(this.shown[at + 2], (this.shown[at] - this.shown[at + 1]) / 48.0F, (this.shown[at + 1] - 40.0F) / 120.0F));
    }

    /** The same of where rain (blue) and snow (white) fall and what stays dry (sand), shaded by the ground's height. */
    int[] rainPicture(int centreX, int centreZ) {
        return picture(centreX, centreZ, at -> {
            float snow = clamp(this.shown[at + FALLS + 1]);
            float rain = clamp(this.shown[at + FALLS]) - snow;
            float dry = 1.0F - rain - snow;
            float light = 0.55F + 0.45F * clamp((this.shown[at + 1] - 40.0F) / 120.0F);
            return color(light * (0.9F * dry + 0.15F * rain + snow), light * (0.75F * dry + 0.35F * rain + snow), light * (0.45F * dry + 0.95F * rain + snow));
        });
    }

    private static int[] picture(int centreX, int centreZ, IntUnaryOperator colorAt) {
        int[] pixels = new int[CELLS];
        for (int i = 0; i < CELLS; i++) {
            pixels[i] = colorAt.applyAsInt(FogLand.cell(centreX - SIZE / 2 + i % SIZE, centreZ - SIZE / 2 + i / SIZE) * VALUES);
        }
        return pixels;
    }

    private static int color(float red, float green, float blue) {
        return 0xFF000000 | Math.round(clamp(blue) * 255.0F) << 16 | Math.round(clamp(green) * 255.0F) << 8 | Math.round(clamp(red) * 255.0F);
    }
}
