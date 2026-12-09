package com.rinkynooble.shaderscompanion.client;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.LevelChunk;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.system.MemoryUtil;

/**
 * The clouds' climate map (API.md, "Clouds", {@code clouds_map}): coverage, type, density and storm per 32-block
 * column over 16 km around the camera, in world space. A column's texel is its block coordinates / 32 modulo 512, so
 * the window follows the camera without moving data (as the rain cover's). The window is 32 x 32 tiles of 16 x 16
 * texels (512 blocks), centred on the tile corner nearest the camera; tiles entering it are worked out on the clouds'
 * worker, nearest first, and uploaded on the render thread as 16 x 16 rectangles within a small budget a frame.
 * <p>
 * A tile's climate comes from biomes sampled on a coarser grid ({@link Setup#cell}: 32, 64 or 128 blocks, a quarter
 * of the profile's blend radius or finer) and blurred with a Gaussian (sigma half the blend radius), then interpolated
 * to the texels. Biomes: in singleplayer the integrated server's biome source for any column (its climate noise, no
 * chunk generation), on the worker; otherwise the client's loaded chunks, read on the main thread within a budget, and
 * the profile's default elsewhere. Each biome takes the first biome rule that matches it, and its own climate for what
 * the rule leaves out (or has no rule): coverage from its downfall, type from its temperature. Sampled at the layer's
 * base height (clamped to the build height), so mountains and caves don't change the climate.
 * <p>
 * The whole map starts over (the default climate, then every tile again) when the dimension or the config changes;
 * every tile is worked out again (without sampling again) when the rain or thunder level passes a quarter step, as
 * storm darkness follows them where it rains or snows; in multiplayer the tiles around a newly read chunk again.
 */
final class CloudClimate {
    static final int SIZE = 512;
    /** Blocks per texel. */
    static final int TEXEL = 32;
    static final int TILE = 16;
    static final int TILE_BLOCKS = TILE * TEXEL;
    static final int TILES = SIZE / TILE;
    private static final int SLOTS = TILES * TILES;
    private static final long NONE = Long.MIN_VALUE;
    /** Tile offsets (dx, dz) from the window's centre, nearest first. */
    private static final int[] ORDER = nearestFirst();
    private static final int MAX_IN_FLIGHT = 96;
    private static final int UPLOADS_PER_FRAME = 32;
    private static final long UPLOAD_NANOS = 100_000L;
    /** Loaded-chunk samples read per client tick at most (multiplayer). */
    private static final int SAMPLES_PER_TICK = 256;
    /** Storm darkness rain and thunder each add where it rains or snows, at full strength. */
    private static final float RAIN_STORM = 0.3F;
    private static final float THUNDER_STORM = 0.3F;

    /** A fill's fixed inputs: the profile, where biomes come from, the sampling grid and the blur. */
    record Setup(int generation, CloudConfig.Profile profile, ServerLevel server, int sampleY, int cell, int kernel, float[] weights, String dimension) {
    }

    private record TileResult(long key, int generation, int rain, int stamp, byte[] rgba) {
    }

    private record Sample(int generation, int cellX, int cellZ, Holder<Biome> biome) {
    }

    // Render thread
    private static Setup setup;
    private static volatile int currentGeneration;
    private static final long[] heldKey = new long[SLOTS];
    private static final int[] heldGeneration = new int[SLOTS];
    private static final int[] heldRain = new int[SLOTS];
    private static final int[] heldStamp = new int[SLOTS];
    private static final long[] flightKey = new long[SLOTS];
    private static final int[] wantStamp = new int[SLOTS];
    private static int inFlight;
    private static int centreTileX;
    private static int centreTileZ;
    private static final byte[] cpu = new byte[SIZE * SIZE * 4];
    private static ByteBuffer upload;
    private static final ConcurrentLinkedQueue<TileResult> results = new ConcurrentLinkedQueue<>();
    private static final ConcurrentLinkedQueue<Long> dirtyTiles = new ConcurrentLinkedQueue<>();
    private static final ConcurrentLinkedQueue<Sample> samples = new ConcurrentLinkedQueue<>();
    private static final AtomicBoolean drainQueued = new AtomicBoolean();
    private static final AtomicBoolean colourQueued = new AtomicBoolean();
    private static volatile float[] cameraColour;
    private static final float[] shownColour = {1.0F, 1.0F, 1.0F};
    private static long lastColourNanos;
    private static long lastFrameNanos;
    // Main thread (multiplayer): cells already read from loaded chunks
    private static final LongOpenHashSet sampledCells = new LongOpenHashSet();
    private static int pruneTicks;

    // For the status line and the checks
    static int filled;
    static int uploadedLastFrame;
    private static long fillStart;
    private static long fillDoneNanos = -1;
    private static final AtomicLong workerNanos = new AtomicLong();
    private static final AtomicLong biomeSamples = new AtomicLong();
    private static final AtomicLong tilesWorked = new AtomicLong();
    private static int samplesLastTick;

    // Worker thread only
    private static Setup ringSetup;
    private static int ringSide;
    private static long[] ringKey;
    private static short[] ringClimate;
    private static final List<float[]> climates = new ArrayList<>();
    private static final Map<Biome, Short> biomeIndex = new IdentityHashMap<>();

    private CloudClimate() {
    }

    // Render thread

    /**
     * A new fill (dimension, config): the texture all default climate, every tile again (render thread). With
     * {@code loadedChunksOnly} (a dev check) the biomes come from the loaded chunks as in multiplayer.
     */
    static void start(CloudConfig.Profile profile, ClientLevel level, boolean loadedChunksOnly) {
        Minecraft mc = Minecraft.getInstance();
        ServerLevel server = !loadedChunksOnly && mc.hasSingleplayerServer() && mc.getSingleplayerServer() != null
                ? mc.getSingleplayerServer().getLevel(level.dimension()) : null;
        int sampleY = Math.max(level.getMinBuildHeight(), Math.min(level.getMaxBuildHeight() - 1, Math.round(profile.base)));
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
        int generation = currentGeneration + 1;
        setup = new Setup(generation, profile, server, sampleY, cell, kernel, weights, profile.dimension);
        currentGeneration = generation;
        Arrays.fill(heldKey, NONE);
        Arrays.fill(flightKey, NONE);
        Arrays.fill(wantStamp, 0);
        inFlight = 0;
        results.clear();
        dirtyTiles.clear();
        samples.clear();
        sampledCells.clear();
        cameraColour = null;
        System.arraycopy(profile.color, 0, shownColour, 0, 3);
        // Every texel the default climate until its tile is worked out
        byte[] fallback = bytes(climateOf(profile.fallback, true, profile.color), 0.0F);
        for (int i = 0; i < SIZE * SIZE; i++) {
            System.arraycopy(fallback, 0, cpu, i * 4, 4);
        }
        ByteBuffer all = MemoryUtil.memAlloc(SIZE * SIZE * 4);
        try (PixelTransfer transfer = PixelTransfer.bind2D(Clouds.MAP.glId())) {
            all.put(cpu).flip();
            GL11C.glTexSubImage2D(GL11C.GL_TEXTURE_2D, 0, 0, 0, SIZE, SIZE, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, all);
        } finally {
            MemoryUtil.memFree(all);
        }
        filled = 0;
        fillStart = System.nanoTime();
        fillDoneNanos = -1;
        workerNanos.set(0);
        biomeSamples.set(0);
        tilesWorked.set(0);
        ShadersCompanion.LOGGER.info("Shaders Companion clouds: climate map for {} from {}, biomes every {} blocks at y {}, blend radius {} ({} cells each way)",
                profile.dimension, server != null ? "the integrated server's biome source" : "the loaded chunks", cell, sampleY, profile.blend, kernel);
    }

    /**
     * Stops the fill (no profile, the clouds unlinked, the world unloading): jobs still queued are skipped, and the
     * worker lets go of the sampled cells and the setup (which holds the integrated server's level).
     */
    static void stop() {
        if (setup != null) {
            setup = null;
            currentGeneration++;
            Clouds.WORKER.execute(CloudClimate::releaseRing);
        }
    }

    /** On the worker: the ring and the climate table go unless a newer fill already uses them. */
    private static void releaseRing() {
        if (ringSetup != null && ringSetup.generation != currentGeneration) {
            ringSetup = null;
            ringKey = null;
            ringClimate = null;
            climates.clear();
            biomeIndex.clear();
        }
    }

    static boolean started() {
        return setup != null;
    }

    static int mapCentreX() {
        return centreTileX * TILE_BLOCKS;
    }

    static int mapCentreZ() {
        return centreTileZ * TILE_BLOCKS;
    }

    /** Each frame while the clouds are linked: tiles uploaded and requested, the colour at the camera eased toward its biomes'. */
    static void frame(double cameraX, double cameraZ, float rain, float thunder) {
        Setup s = setup;
        if (s == null) {
            return;
        }
        uploadedLastFrame = 0;
        int rainQuarters = Math.round(rain * 4.0F);
        int thunderQuarters = Math.round(thunder * 4.0F);
        int step = rainQuarters | thunderQuarters << 4;
        float storm = RAIN_STORM * rainQuarters / 4.0F + THUNDER_STORM * thunderQuarters / 4.0F;
        centreTileX = (int) Math.floor(cameraX / TILE_BLOCKS + 0.5);
        centreTileZ = (int) Math.floor(cameraZ / TILE_BLOCKS + 0.5);
        for (Long key; (key = dirtyTiles.poll()) != null; ) {
            int slot = slotOf(key);
            if (wantedKey(slot) == key) {
                wantStamp[slot]++;
            }
        }
        long start = System.nanoTime();
        if (!results.isEmpty()) {
            uploadResults(s, start);
        }
        int done = 0;
        for (int i = 0; i < ORDER.length; i += 2) {
            int tx = centreTileX + ORDER[i];
            int tz = centreTileZ + ORDER[i + 1];
            long key = key(tx, tz);
            int slot = slotOf(key);
            if (heldKey[slot] == key && heldGeneration[slot] == s.generation && heldRain[slot] == step && heldStamp[slot] == wantStamp[slot]) {
                done++;
                continue;
            }
            if (flightKey[slot] != NONE || inFlight >= MAX_IN_FLIGHT) {
                continue;
            }
            flightKey[slot] = key;
            inFlight++;
            int stamp = wantStamp[slot];
            Clouds.WORKER.execute(() -> runTile(s, tx, tz, step, storm, stamp));
        }
        filled = done;
        if (done == SLOTS && fillDoneNanos < 0) {
            fillDoneNanos = System.nanoTime() - fillStart;
            ShadersCompanion.LOGGER.info("Shaders Companion clouds: the climate map of {} filled its {} tiles in {} ms ({} ms on the worker, {} biomes sampled, {} tiles worked out)",
                    s.dimension, SLOTS, fillDoneNanos / 1_000_000, workerNanos.get() / 1_000_000, biomeSamples.get(), tilesWorked.get());
        }
        // The colour where the camera is, from the biome rules' colours around it, eased over about a second
        long now = System.nanoTime();
        if (now - lastColourNanos > 250_000_000L && colourQueued.compareAndSet(false, true)) {
            lastColourNanos = now;
            Clouds.WORKER.execute(() -> runColour(s, cameraX, cameraZ));
        }
        float[] target = cameraColour;
        float ease = lastFrameNanos == 0 ? 0.0F : (float) (1.0 - Math.exp(-(now - lastFrameNanos) / 1.0e9));
        lastFrameNanos = now;
        if (target != null) {
            for (int c = 0; c < 3; c++) {
                shownColour[c] += (target[c] - shownColour[c]) * ease;
            }
        }
    }

    /** Uploads the tiles the worker finished, within the frame's budget (render thread). */
    private static void uploadResults(Setup s, long start) {
        try (PixelTransfer transfer = PixelTransfer.bind2D(Clouds.MAP.glId())) {
            for (TileResult result; uploadedLastFrame < UPLOADS_PER_FRAME && System.nanoTime() - start < UPLOAD_NANOS && (result = results.poll()) != null; ) {
                if (result.generation != s.generation) {
                    // Asked for before the last start, which forgot what was in flight
                    continue;
                }
                int slot = slotOf(result.key);
                if (flightKey[slot] == result.key) {
                    flightKey[slot] = NONE;
                    inFlight--;
                }
                if (result.rgba == null || wantedKey(slot) != result.key) {
                    continue;
                }
                int x0 = (slot % TILES) * TILE;
                int z0 = (slot / TILES) * TILE;
                if (upload == null) {
                    upload = MemoryUtil.memAlloc(TILE * TILE * 4);
                }
                upload.clear();
                upload.put(result.rgba).flip();
                GL11C.glTexSubImage2D(GL11C.GL_TEXTURE_2D, 0, x0, z0, TILE, TILE, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, upload);
                for (int z = 0; z < TILE; z++) {
                    System.arraycopy(result.rgba, z * TILE * 4, cpu, ((z0 + z) * SIZE + x0) * 4, TILE * 4);
                }
                heldKey[slot] = result.key;
                heldGeneration[slot] = result.generation;
                heldRain[slot] = result.rain;
                heldStamp[slot] = result.stamp;
                uploadedLastFrame++;
            }
        }
    }

    /** The scatter tint for the info texture: the profile's colour, or the blend of the biome rules' colours at the camera. */
    static float[] colour() {
        return shownColour;
    }

    /**
     * Multiplayer: reads the biomes of cells inside loaded chunks around the camera (main thread, a budget a tick); the
     * worker works the tiles around them out again.
     */
    static void tick(ClientLevel level, double cameraX, double cameraZ) {
        Setup s = setup;
        samplesLastTick = 0;
        if (s == null || s.server != null) {
            return;
        }
        int reach = (Minecraft.getInstance().options.getEffectiveRenderDistance() + 1) * 16;
        int cell = s.cell;
        int minX = Math.floorDiv((int) Math.floor(cameraX) - reach, cell);
        int maxX = Math.floorDiv((int) Math.floor(cameraX) + reach, cell);
        int minZ = Math.floorDiv((int) Math.floor(cameraZ) - reach, cell);
        int maxZ = Math.floorDiv((int) Math.floor(cameraZ) + reach, cell);
        for (int cz = minZ; cz <= maxZ && samplesLastTick < SAMPLES_PER_TICK; cz++) {
            for (int cx = minX; cx <= maxX && samplesLastTick < SAMPLES_PER_TICK; cx++) {
                long cellKey = key(cx, cz);
                if (sampledCells.contains(cellKey)) {
                    continue;
                }
                int x = cx * cell + cell / 2;
                int z = cz * cell + cell / 2;
                LevelChunk chunk = level.getChunkSource().getChunk(x >> 4, z >> 4, false);
                if (chunk == null) {
                    continue;
                }
                samples.add(new Sample(s.generation, cx, cz, chunk.getNoiseBiome(QuartPos.fromBlock(x), QuartPos.fromBlock(s.sampleY), QuartPos.fromBlock(z))));
                sampledCells.add(cellKey);
                samplesLastTick++;
            }
        }
        if (++pruneTicks >= 200) {
            pruneTicks = 0;
            int far = SIZE * TEXEL / 2 / cell + 4;
            int centreX = Math.floorDiv((int) Math.floor(cameraX), cell);
            int centreZ = Math.floorDiv((int) Math.floor(cameraZ), cell);
            sampledCells.removeIf(k -> Math.abs((int) (k >> 32) - centreX) > far || Math.abs((int) k - centreZ) > far);
        }
        if (!samples.isEmpty() && drainQueued.compareAndSet(false, true)) {
            Clouds.WORKER.execute(() -> {
                drainQueued.set(false);
                long start = System.nanoTime();
                try {
                    if (s.generation == currentGeneration) {
                        prepareRing(s);
                        drainSamples(s);
                    }
                } catch (Throwable t) {
                    ShadersCompanion.LOGGER.error("Shaders Companion clouds: reading the loaded chunks' biomes failed", t);
                }
                workerNanos.addAndGet(System.nanoTime() - start);
            });
        }
    }

    /** How full the map is, for the status line. */
    static String status() {
        Setup s = setup;
        if (s == null) {
            return "map not started";
        }
        return String.format("map %d%% (%d of %d tiles%s, %s)", filled * 100 / SLOTS, filled, SLOTS,
                fillDoneNanos >= 0 ? String.format(", filled in %d ms", fillDoneNanos / 1_000_000) : inFlight > 0 ? ", " + inFlight + " being worked out" : "",
                s.server != null ? "biomes from the integrated server" : "biomes from loaded chunks, " + sampledCells.size() + " read");
    }

    static long fillMillis() {
        return fillDoneNanos < 0 ? -1 : fillDoneNanos / 1_000_000;
    }

    static int filledPercent() {
        return filled * 100 / SLOTS;
    }

    /**
     * The map around the camera for a picture: 2 x 512 by 512, left coverage, type and density as red, green and blue,
     * right storm darkness; the camera's tile at the centre (texels ARGB as NativeImage wants them: ABGR ints).
     */
    static int[] picture() {
        int minX = (centreTileX - TILES / 2) * TILE;
        int minZ = (centreTileZ - TILES / 2) * TILE;
        int[] pixels = new int[SIZE * 2 * SIZE];
        for (int z = 0; z < SIZE; z++) {
            for (int x = 0; x < SIZE; x++) {
                int i = (Math.floorMod(minZ + z, SIZE) * SIZE + Math.floorMod(minX + x, SIZE)) * 4;
                int r = cpu[i] & 255;
                int g = cpu[i + 1] & 255;
                int b = cpu[i + 2] & 255;
                int a = cpu[i + 3] & 255;
                pixels[z * SIZE * 2 + x] = 0xFF000000 | b << 16 | g << 8 | r;
                pixels[z * SIZE * 2 + SIZE + x] = 0xFF000000 | a << 16 | a << 8 | a;
            }
        }
        return pixels;
    }

    private static long key(int x, int z) {
        return (long) x << 32 | (z & 0xFFFFFFFFL);
    }

    private static int slotOf(long key) {
        return Math.floorMod((int) key, TILES) * TILES + Math.floorMod((int) (key >> 32), TILES);
    }

    /** The tile a slot should hold for the current window. */
    private static long wantedKey(int slot) {
        int minX = centreTileX - TILES / 2;
        int minZ = centreTileZ - TILES / 2;
        int tx = minX + Math.floorMod(slot % TILES - minX, TILES);
        int tz = minZ + Math.floorMod(slot / TILES - minZ, TILES);
        return key(tx, tz);
    }

    private static int[] nearestFirst() {
        Integer[] order = new Integer[SLOTS];
        for (int i = 0; i < SLOTS; i++) {
            order[i] = i;
        }
        // Offsets -16..15 on each axis; tiles whose centre is nearest the window's centre (a tile corner) first
        Arrays.sort(order, (a, b) -> Integer.compare(distance(a), distance(b)));
        int[] offsets = new int[SLOTS * 2];
        for (int i = 0; i < SLOTS; i++) {
            offsets[i * 2] = order[i] % TILES - TILES / 2;
            offsets[i * 2 + 1] = order[i] / TILES - TILES / 2;
        }
        return offsets;
    }

    private static int distance(int i) {
        int x = (i % TILES - TILES / 2) * 2 + 1;
        int z = (i / TILES - TILES / 2) * 2 + 1;
        return x * x + z * z;
    }

    // Worker thread

    private static void runTile(Setup s, int tx, int tz, int step, float storm, int stamp) {
        long key = key(tx, tz);
        if (s.generation != currentGeneration) {
            results.add(new TileResult(key, s.generation, step, stamp, null));
            return;
        }
        long start = System.nanoTime();
        byte[] rgba = null;
        try {
            prepareRing(s);
            drainSamples(s);
            rgba = tile(s, tx, tz, storm);
            tilesWorked.incrementAndGet();
        } catch (Throwable t) {
            ShadersCompanion.LOGGER.error("Shaders Companion clouds: a climate tile failed", t);
        }
        workerNanos.addAndGet(System.nanoTime() - start);
        results.add(new TileResult(key, s.generation, step, stamp, rgba));
    }

    private static void runColour(Setup s, double cameraX, double cameraZ) {
        colourQueued.set(false);
        if (s.generation != currentGeneration) {
            return;
        }
        long start = System.nanoTime();
        try {
            prepareRing(s);
            int k = s.kernel;
            int cx = (int) Math.floor(cameraX / s.cell);
            int cz = (int) Math.floor(cameraZ / s.cell);
            float[] sum = new float[3];
            float total = 0.0F;
            for (int dz = -k; dz <= k; dz++) {
                for (int dx = -k; dx <= k; dx++) {
                    float w = s.weights[Math.abs(dx)] * s.weights[Math.abs(dz)];
                    float[] climate = climates.get(climateAt(s, cx + dx, cz + dz));
                    for (int c = 0; c < 3; c++) {
                        sum[c] += climate[5 + c] * w;
                    }
                    total += w;
                }
            }
            for (int c = 0; c < 3; c++) {
                sum[c] /= total;
            }
            if (s.generation == currentGeneration) {
                cameraColour = sum;
            }
        } catch (Throwable t) {
            ShadersCompanion.LOGGER.error("Shaders Companion clouds: the colour at the camera failed", t);
        }
        workerNanos.addAndGet(System.nanoTime() - start);
    }

    /** The ring of sampled cells and the climate table, made again for a new setup. */
    private static void prepareRing(Setup s) {
        if (ringSetup == s) {
            return;
        }
        ringSetup = s;
        ringSide = SIZE * TEXEL / s.cell + 2 * (s.kernel + 3);
        ringKey = new long[ringSide * ringSide];
        ringClimate = new short[ringSide * ringSide];
        Arrays.fill(ringKey, NONE);
        climates.clear();
        biomeIndex.clear();
        climates.add(climateOf(s.profile.fallback, true, s.profile.color));
    }

    /** Multiplayer samples from the main thread: into the ring, and the tiles around each changed cell worked out again. */
    private static void drainSamples(Setup s) {
        for (Sample sample; (sample = samples.poll()) != null; ) {
            if (sample.generation != s.generation) {
                continue;
            }
            short climate = climateIndex(s, sample.biome);
            int slot = ringSlot(sample.cellX, sample.cellZ);
            long cellKey = key(sample.cellX, sample.cellZ);
            boolean changed = ringKey[slot] != cellKey || ringClimate[slot] != climate;
            boolean known = ringKey[slot] == cellKey;
            ringKey[slot] = cellKey;
            ringClimate[slot] = climate;
            if (changed && known) {
                // Tiles whose blur reaches this cell
                int reach = (s.kernel + 1) * s.cell;
                int x0 = Math.floorDiv(sample.cellX * s.cell - reach, TILE_BLOCKS);
                int x1 = Math.floorDiv(sample.cellX * s.cell + s.cell + reach, TILE_BLOCKS);
                int z0 = Math.floorDiv(sample.cellZ * s.cell - reach, TILE_BLOCKS);
                int z1 = Math.floorDiv(sample.cellZ * s.cell + s.cell + reach, TILE_BLOCKS);
                for (int tz = z0; tz <= z1; tz++) {
                    for (int tx = x0; tx <= x1; tx++) {
                        dirtyTiles.add(key(tx, tz));
                    }
                }
            }
        }
    }

    private static int ringSlot(int cellX, int cellZ) {
        return Math.floorMod(cellZ, ringSide) * ringSide + Math.floorMod(cellX, ringSide);
    }

    /** A cell's climate index, sampled now if the ring doesn't hold it (the default where no biome is known). */
    private static int climateAt(Setup s, int cellX, int cellZ) {
        int slot = ringSlot(cellX, cellZ);
        long cellKey = key(cellX, cellZ);
        if (ringKey[slot] == cellKey) {
            return ringClimate[slot];
        }
        short climate = 0;
        if (s.server != null) {
            int x = cellX * s.cell + s.cell / 2;
            int z = cellZ * s.cell + s.cell / 2;
            try {
                climate = climateIndex(s, s.server.getUncachedNoiseBiome(QuartPos.fromBlock(x), QuartPos.fromBlock(s.sampleY), QuartPos.fromBlock(z)));
                biomeSamples.incrementAndGet();
            } catch (RuntimeException e) {
                climate = 0;
            }
        }
        ringKey[slot] = cellKey;
        ringClimate[slot] = climate;
        return climate;
    }

    private static short climateIndex(Setup s, Holder<Biome> biome) {
        Short index = biomeIndex.get(biome.value());
        if (index != null) {
            return index;
        }
        short added = (short) Math.min(climates.size(), Short.MAX_VALUE);
        if (added == Short.MAX_VALUE) {
            return 0;
        }
        climates.add(climateOf(s.profile, biome));
        biomeIndex.put(biome.value(), added);
        return added;
    }

    /** A biome's climate: its first matching rule, and its own climate for what the rule leaves out. */
    private static float[] climateOf(CloudConfig.Profile profile, Holder<Biome> biome) {
        Biome.ClimateSettings settings = biome.value().getModifiedClimateSettings();
        float downfall = Math.max(0.0F, Math.min(1.0F, settings.downfall()));
        boolean precipitation = settings.hasPrecipitation();
        float coverage = Math.min(1.0F, 0.1F + 0.6F * downfall) * (precipitation ? 1.0F : 0.5F);
        float warmth = Math.max(0.0F, Math.min(1.0F, (settings.temperature() - 0.15F) / 0.85F));
        float type = 0.15F + 0.45F * warmth + 0.4F * warmth * downfall;
        float density = 1.0F;
        float storm = 0.0F;
        float[] color = profile.color;
        for (CloudConfig.Rule rule : profile.rules) {
            if (rule.matches(biome)) {
                coverage = Float.isNaN(rule.coverage()) ? coverage : rule.coverage();
                type = Float.isNaN(rule.type()) ? type : rule.type();
                density = Float.isNaN(rule.density()) ? density : rule.density();
                storm = Float.isNaN(rule.storm()) ? storm : rule.storm();
                color = rule.color() == null ? color : rule.color();
                break;
            }
        }
        return new float[]{coverage, type, density, storm, precipitation ? 1.0F : 0.0F, color[0], color[1], color[2]};
    }

    private static float[] climateOf(CloudConfig.Climate climate, boolean precipitation, float[] color) {
        return new float[]{climate.coverage(), climate.type(), climate.density(), climate.storm(), precipitation ? 1.0F : 0.0F, color[0], color[1], color[2]};
    }

    /** One texel's RGBA8: coverage, type, density / 2, storm (with the rain's part where it rains). */
    private static byte[] bytes(float[] climate, float rainStorm) {
        return new byte[]{unit(climate[0]), unit(climate[1]), unit(climate[2] * 0.5F), unit(climate[3] + climate[4] * rainStorm)};
    }

    private static byte unit(float value) {
        return (byte) Math.round(Math.max(0.0F, Math.min(1.0F, value)) * 255.0F);
    }

    /** A tile's 16 x 16 texels: the cells under it and around it blurred, then interpolated to the texel centres. */
    private static byte[] tile(Setup s, int tx, int tz, float storm) {
        int cell = s.cell;
        int k = s.kernel;
        int n = TILE_BLOCKS / cell;
        int out = n + 2;
        int span = out + 2 * k;
        int firstX = tx * n - 1 - k;
        int firstZ = tz * n - 1 - k;
        float[] raw = new float[span * span * 4];
        for (int z = 0; z < span; z++) {
            for (int x = 0; x < span; x++) {
                float[] climate = climates.get(climateAt(s, firstX + x, firstZ + z));
                int i = (z * span + x) * 4;
                raw[i] = climate[0];
                raw[i + 1] = climate[1];
                raw[i + 2] = climate[2];
                raw[i + 3] = climate[3] + climate[4] * storm;
            }
        }
        // Along x, then along z
        float[] across = new float[span * out * 4];
        for (int z = 0; z < span; z++) {
            for (int x = 0; x < out; x++) {
                for (int c = 0; c < 4; c++) {
                    float sum = 0.0F;
                    for (int d = -k; d <= k; d++) {
                        sum += raw[(z * span + x + k + d) * 4 + c] * s.weights[Math.abs(d)];
                    }
                    across[(z * out + x) * 4 + c] = sum;
                }
            }
        }
        float[] blurred = new float[out * out * 4];
        for (int z = 0; z < out; z++) {
            for (int x = 0; x < out; x++) {
                for (int c = 0; c < 4; c++) {
                    float sum = 0.0F;
                    for (int d = -k; d <= k; d++) {
                        sum += across[((z + k + d) * out + x) * 4 + c] * s.weights[Math.abs(d)];
                    }
                    blurred[(z * out + x) * 4 + c] = sum;
                }
            }
        }
        // Texel centres in blurred cells' coordinates (index 0 is the cell before the tile's first)
        byte[] rgba = new byte[TILE * TILE * 4];
        for (int j = 0; j < TILE; j++) {
            float v = (j * TEXEL + TEXEL * 0.5F - cell * 0.5F) / cell + 1.0F;
            int v0 = (int) Math.floor(v);
            float fv = v - v0;
            for (int i = 0; i < TILE; i++) {
                float u = (i * TEXEL + TEXEL * 0.5F - cell * 0.5F) / cell + 1.0F;
                int u0 = (int) Math.floor(u);
                float fu = u - u0;
                int u1 = Math.min(u0 + 1, out - 1);
                int v1 = Math.min(v0 + 1, out - 1);
                for (int c = 0; c < 4; c++) {
                    float a = blurred[(v0 * out + u0) * 4 + c];
                    float b = blurred[(v0 * out + u1) * 4 + c];
                    float d = blurred[(v1 * out + u0) * 4 + c];
                    float e = blurred[(v1 * out + u1) * 4 + c];
                    float value = (a + (b - a) * fu) + ((d + (e - d) * fu) - (a + (b - a) * fu)) * fv;
                    rgba[(j * TILE + i) * 4 + c] = unit(c == 2 ? value * 0.5F : value);
                }
            }
        }
        return rgba;
    }
}
