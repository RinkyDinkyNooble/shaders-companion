package com.rinkynooble.shaderscompanion.client.cloud;

import com.rinkynooble.shaderscompanion.compat.LevelCalls;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;

/**
 * How cloudy it is over a world's land, in tiles of the clouds' climate map ({@link CloudClimate}). The biomes are sampled
 * on a grid ({@link Setup#cell}: 32, 64 or 128 blocks, a quarter of the profile's blend radius or finer), blurred with a
 * Gaussian (sigma half the blend radius) and interpolated to the texels. In singleplayer they come from the integrated
 * server's biome source for any column (its climate noise, no chunk is generated), else from {@link #take}; where none is
 * known the profile's default climate counts. What a biome has is the profile's matter ({@link CloudConfig.Profile#of}).
 * Sampled at the layer's base height, so mountains and caves don't change the climate.
 * <p>
 * The cells sampled are kept in a ring around the camera, a cell at its coordinates modulo the ring's side. One per world,
 * on the clouds' worker only but for {@link #samples}.
 */
final class CloudCover {
    /** Texels on each side of the map and of a tile, and blocks on each side of a texel and of a tile. */
    static final int SIZE = 512;
    static final int TILE = 16;
    static final int TEXEL = 32;
    static final int TILE_BLOCKS = TILE * TEXEL;
    private static final long NONE = Long.MIN_VALUE;
    /** A cell's values: coverage, type, density, storm, 1 where it rains or snows, and the tint. */
    private static final int RAINS = 4;
    private static final int TINT = 5;

    /** What the tiles are made with: the profile, the height and the grid biomes are sampled on, and the blur in cells. {@code number} tells setups apart. */
    record Setup(int number, CloudConfig.Profile profile, int sampleY, int cell, int kernel, float[] weights) {
        static Setup of(int number, CloudConfig.Profile profile, Level level) {
            int sampleY = Math.max(LevelCalls.lowestY(level), Math.min(LevelCalls.highestY(level), Math.round(profile.base)));
            int cell = profile.blend < 128.0F ? 32 : profile.blend < 256.0F ? 64 : 128;
            float sigma = profile.blend * 0.5F / cell;
            int kernel = sigma <= 0.01F ? 0 : (int) Math.ceil(2.0F * sigma);
            float[] weights = new float[kernel + 1];
            float total = 0.0F;
            for (int k = 0; k <= kernel; k++) {
                weights[k] = kernel == 0 ? 1.0F : (float) Math.exp(-k * k / (2.0 * sigma * sigma));
                total += k == 0 ? weights[k] : 2.0F * weights[k];
            }
            for (int k = 0; k <= kernel; k++) {
                weights[k] /= total;
            }
            return new Setup(number, profile, sampleY, cell, kernel, weights);
        }
    }

    /** A biome of a cell of the grid of this cell size, read elsewhere (multiplayer). */
    record Sample(int cell, int cellX, int cellZ, Holder<Biome> biome) {
    }

    /** Null in multiplayer. */
    private final ServerLevel server;
    /** The samples that wait to be taken: the main thread adds them. */
    final ConcurrentLinkedQueue<Sample> samples = new ConcurrentLinkedQueue<>();
    private Setup setup;
    private int side;
    private long[] keys;
    /** Per cell its biome's place in {@link #biomes}. */
    private short[] sampled;
    /** The biomes met, null first for where none is known, and each one's values with the setup's profile. */
    private final List<Holder<Biome>> biomes = new ArrayList<>();
    private final Map<Biome, Short> biomeIndex = new IdentityHashMap<>();
    private final List<float[]> values = new ArrayList<>();

    CloudCover(ServerLevel server) {
        this.server = server;
        this.biomes.add(null);
    }

    /** Whether the integrated server knows every biome (any thread). */
    boolean asksServer() {
        return this.server != null;
    }

    /** Gets ready for a setup; the biomes known stay, on its grid. */
    void prepare(Setup next) {
        if (this.setup == next) {
            return;
        }
        Setup before = this.setup;
        long[] keysBefore = this.keys;
        short[] sampledBefore = this.sampled;
        this.setup = next;
        this.side = SIZE * TEXEL / next.cell + 2 * (next.kernel + 3);
        this.keys = new long[this.side * this.side];
        this.sampled = new short[this.keys.length];
        Arrays.fill(this.keys, NONE);
        this.values.clear();
        this.biomes.forEach(biome -> this.values.add(values(next.profile, biome)));
        // (The server tells the biomes at another height anew; elsewhere those known are the best there is)
        if (before != null && (this.server == null || before.sampleY == next.sampleY)) {
            for (int i = 0; i < keysBefore.length; i++) {
                if (keysBefore[i] != NONE && sampledBefore[i] != 0) {
                    this.keep((int) (keysBefore[i] >> 32) * before.cell, (int) keysBefore[i] * before.cell, before.cell, sampledBefore[i]);
                }
            }
        }
    }

    /** A cell of another grid (its lowest block, its size, its biome): the cells of this one whose middle lies in it have its biome. */
    private void keep(int blockX, int blockZ, int size, short biome) {
        int cell = this.setup.cell;
        for (int z = firstMiddleFrom(blockZ, cell); z * cell + cell / 2 < blockZ + size; z++) {
            for (int x = firstMiddleFrom(blockX, cell); x * cell + cell / 2 < blockX + size; x++) {
                int slot = this.slot(x, z);
                this.keys[slot] = key(x, z);
                this.sampled[slot] = biome;
            }
        }
    }

    /** The first cell whose middle isn't before a block. */
    private static int firstMiddleFrom(int block, int cell) {
        return -Math.floorDiv(cell / 2 - block, cell);
    }

    /**
     * Takes a sample read elsewhere. Whether a tile may have been made without it: the cell was asked for before, and had no
     * biome or another one.
     */
    boolean take(Sample sample) {
        if (sample.cell != this.setup.cell) {
            return false;
        }
        short biome = this.index(sample.biome);
        int slot = this.slot(sample.cellX, sample.cellZ);
        long key = key(sample.cellX, sample.cellZ);
        boolean missed = this.keys[slot] == key && this.sampled[slot] != biome;
        this.keys[slot] = key;
        this.sampled[slot] = biome;
        return missed;
    }

    /** A cell's values, its biome asked for now if the ring doesn't hold the cell. */
    private float[] at(int cellX, int cellZ) {
        int slot = this.slot(cellX, cellZ);
        long key = key(cellX, cellZ);
        if (this.keys[slot] != key) {
            this.keys[slot] = key;
            this.sampled[slot] = this.server == null ? 0 : this.ask(cellX * this.setup.cell + this.setup.cell / 2, cellZ * this.setup.cell + this.setup.cell / 2);
        }
        return this.values.get(this.sampled[slot]);
    }

    private short ask(int x, int z) {
        try {
            return this.index(this.server.getUncachedNoiseBiome(QuartPos.fromBlock(x), QuartPos.fromBlock(this.setup.sampleY), QuartPos.fromBlock(z)));
        } catch (RuntimeException | LinkageError e) {
            // A modded biome source that can't be asked from here: the default climate
            return 0;
        }
    }

    private short index(Holder<Biome> biome) {
        return this.biomeIndex.computeIfAbsent(biome.value(), value -> {
            this.biomes.add(biome);
            this.values.add(values(this.setup.profile, biome));
            return (short) (this.biomes.size() - 1);
        });
    }

    private static float[] values(CloudConfig.Profile profile, Holder<Biome> biome) {
        CloudConfig.BiomeClouds clouds = profile.of(biome);
        CloudConfig.Climate climate = clouds.climate();
        return new float[]{climate.coverage(), climate.type(), climate.density(), climate.storm(), clouds.rains() ? 1.0F : 0.0F, clouds.color()[0], clouds.color()[1],
                clouds.color()[2]};
    }

    private int slot(int cellX, int cellZ) {
        return Math.floorMod(cellZ, this.side) * this.side + Math.floorMod(cellX, this.side);
    }

    static long key(int x, int z) {
        return (long) x << 32 | z & 0xFFFFFFFFL;
    }

    /** The clouds' tint over a place (world x and z). */
    float[] tint(double x, double z) {
        int k = this.setup.kernel;
        int cellX = (int) Math.floor(x / this.setup.cell);
        int cellZ = (int) Math.floor(z / this.setup.cell);
        float[] tint = new float[3];
        for (int dz = -k; dz <= k; dz++) {
            for (int dx = -k; dx <= k; dx++) {
                float weight = this.setup.weights[Math.abs(dx)] * this.setup.weights[Math.abs(dz)];
                float[] values = this.at(cellX + dx, cellZ + dz);
                for (int c = 0; c < 3; c++) {
                    tint[c] += values[TINT + c] * weight;
                }
            }
        }
        return tint;
    }

    /** One RGBA8 texel of the profile's default climate in dry weather, what the map holds before its tiles. */
    static byte[] defaultTexel(CloudConfig.Profile profile) {
        float[] values = values(profile, null);
        return new byte[]{unit(values[0]), unit(values[1]), unit(values[2] * 0.5F), unit(values[3])};
    }

    /**
     * A tile's 16 x 16 texels, RGBA8: coverage, type, density / 2, storm with the weather's {@code storm} where it rains. The
     * cells under it and around it blurred, then interpolated to the texels' middles.
     */
    byte[] tile(int tileX, int tileZ, float storm) {
        int k = this.setup.kernel;
        int cells = TILE_BLOCKS / this.setup.cell;
        // A cell more on each side to interpolate with
        int out = cells + 2;
        int span = out + 2 * k;
        float[] raw = new float[span * span * 4];
        for (int z = 0; z < span; z++) {
            for (int x = 0; x < span; x++) {
                float[] values = this.at(tileX * cells - 1 - k + x, tileZ * cells - 1 - k + z);
                System.arraycopy(values, 0, raw, (z * span + x) * 4, 4);
                raw[(z * span + x) * 4 + 3] += values[RAINS] * storm;
            }
        }
        return texels(this.blur(this.blur(raw, span, span, out, true), out, span, out, false), out);
    }

    /** Blurs four values a cell along x (or z), which leaves {@code out} cells of {@code out + 2 * kernel}. */
    private float[] blur(float[] from, int width, int height, int out, boolean alongX) {
        int k = this.setup.kernel;
        int outWidth = alongX ? out : width;
        int outHeight = alongX ? height : out;
        int step = (alongX ? 1 : width) * 4;
        float[] blurred = new float[outWidth * outHeight * 4];
        for (int z = 0; z < outHeight; z++) {
            for (int x = 0; x < outWidth; x++) {
                int first = (z * width + x) * 4;
                for (int c = 0; c < 4; c++) {
                    float sum = 0.0F;
                    for (int d = -k; d <= k; d++) {
                        sum += from[first + (k + d) * step + c] * this.setup.weights[Math.abs(d)];
                    }
                    blurred[(z * outWidth + x) * 4 + c] = sum;
                }
            }
        }
        return blurred;
    }

    /** The texels of a tile out of its cells, of which the first on each axis is the one before the tile's. */
    private byte[] texels(float[] cells, int width) {
        byte[] rgba = new byte[TILE * TILE * 4];
        for (int j = 0; j < TILE; j++) {
            float v = this.cellAt(j);
            int v0 = (int) v;
            for (int i = 0; i < TILE; i++) {
                float u = this.cellAt(i);
                int u0 = (int) u;
                int at = (v0 * width + u0) * 4;
                for (int c = 0; c < 4; c++) {
                    float near = between(u - u0, cells[at + c], cells[at + 4 + c]);
                    float far = between(u - u0, cells[at + width * 4 + c], cells[at + width * 4 + 4 + c]);
                    float value = between(v - v0, near, far);
                    rgba[(j * TILE + i) * 4 + c] = unit(c == 2 ? value * 0.5F : value);
                }
            }
        }
        return rgba;
    }

    /** Where a texel's middle lies along a tile's blurred cells, counted from middle to middle. */
    private float cellAt(int texel) {
        return (texel * TEXEL + TEXEL * 0.5F - this.setup.cell * 0.5F) / this.setup.cell + 1.0F;
    }

    private static float between(float part, float from, float to) {
        return from + (to - from) * part;
    }

    private static byte unit(float value) {
        return (byte) Math.round(Math.max(0.0F, Math.min(1.0F, value)) * 255.0F);
    }
}
