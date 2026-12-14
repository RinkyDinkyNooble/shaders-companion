package com.rinkynooble.shaderscompanion.client.cloud;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.client.cloud.CloudCover.Sample;
import com.rinkynooble.shaderscompanion.client.cloud.CloudCover.Setup;
import com.rinkynooble.shaderscompanion.client.far.FarGround;
import com.rinkynooble.shaderscompanion.client.gl.PixelTransfer;
import com.rinkynooble.shaderscompanion.client.world.FarTiles;
import com.rinkynooble.shaderscompanion.client.world.RingWindow;
import com.rinkynooble.shaderscompanion.compat.LevelCalls;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.LevelChunk;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.system.MemoryUtil;

/**
 * The clouds' climate map (API.md, "Clouds", {@code clouds_map}): coverage, type, density and storm per 32-block
 * column over 16 km around the camera, in world space. A column's texel is its block coordinates / 32 modulo 512, so
 * the window follows the camera without moving data. The window is 32 x 32 tiles of 16 x 16 texels (512 blocks), centred on
 * the tile corner nearest the camera; tiles entering it are worked out on the clouds' worker ({@link CloudCover}), nearest
 * first, and uploaded on the render thread within a small budget a frame.
 * <p>
 * In singleplayer the worker asks the integrated server for the biomes. In multiplayer they come from the loaded chunks,
 * read on the main thread within a budget, and beyond them from the far store's land (seen before, or shared by the server).
 * <p>
 * The whole map starts over (the default climate, then every tile again) in another dimension. Other settings
 * ({@link #change}) and the rain or thunder level passing a quarter step (storm darkness follows them where it rains or
 * snows) have every tile worked out again from the biomes known, each shown as it was until then; in multiplayer a newly
 * read chunk the tiles around it. Render thread only, but for the worker's jobs.
 */
final class CloudClimate {
    static final int SIZE = CloudCover.SIZE;
    /** Blocks per texel. */
    static final int TEXEL = CloudCover.TEXEL;
    private static final int TILE = CloudCover.TILE;
    private static final int TILE_BLOCKS = CloudCover.TILE_BLOCKS;
    private static final int TILES = SIZE / TILE;
    private static final int MAX_IN_FLIGHT = 96;
    private static final int UPLOADS_PER_FRAME = 32;
    private static final long UPLOAD_NANOS = 100_000L;
    /** Cells read from loaded chunks per client tick at most (multiplayer). */
    private static final int SAMPLES_PER_TICK = 256;
    /** Storm darkness rain and thunder each add where it rains or snows, at full strength. */
    private static final float RAIN_STORM = 0.3F;
    private static final float THUNDER_STORM = 0.3F;
    private static final long TINT_NANOS = 250_000_000L;

    /** What a tile was made of: the setup, the weather ({@link #frame}'s step) and how often its biomes had changed. */
    private record Version(int setup, int weather, int changes) {
        private boolean is(int setup, int weather, int changes) {
            return this.setup == setup && this.weather == weather && this.changes == changes;
        }
    }

    /** A tile the worker made; {@code rgba} null when it had left the window before its turn came. */
    private record Result(int tileX, int tileZ, Version version, byte[] rgba) {
    }

    // One of each per world, null without one
    private static ClientLevel level;
    private static CloudCover cover;
    private static FarTiles farTiles;
    private static Setup setup;
    /** The number of the setup in use, for the worker: jobs of earlier ones are skipped. */
    private static volatile int current;

    /** The tiles in the texture, and per slot what each was made of, whether another is being made and how often its biomes changed. */
    private static final RingWindow held = new RingWindow(TILES, 1, TILES);
    private static final Version[] heldVersion = new Version[held.cells()];
    private static final boolean[] inWork = new boolean[held.cells()];
    private static final int[] changes = new int[held.cells()];
    private static int inFlight;
    /** The window's middle, in tiles. */
    private static volatile int centreX;
    private static volatile int centreZ;
    /** The texture's content, for the pictures. */
    private static final byte[] texels = new byte[SIZE * SIZE * 4];
    private static ByteBuffer upload;
    private static final ConcurrentLinkedQueue<Result> results = new ConcurrentLinkedQueue<>();
    /** Tiles whose biomes changed after they were made ({@link CloudCover#key}). */
    private static final ConcurrentLinkedQueue<Long> outdated = new ConcurrentLinkedQueue<>();

    private static final AtomicBoolean tintQueued = new AtomicBoolean();
    private static volatile float[] tintHere;
    private static final float[] shownTint = {1.0F, 1.0F, 1.0F};
    private static long lastTint;
    private static long lastFrame;

    // Multiplayer: the cells read from loaded chunks, as far as the worker's ring still holds them, and what waits for it
    private static final LongOpenHashSet readCells = new LongOpenHashSet();
    private static int forgotAtX;
    private static int forgotAtZ;
    private static final AtomicBoolean samplesQueued = new AtomicBoolean();
    private static final Map<String, Holder<Biome>> biomeByName = new HashMap<>();

    // For the status line
    private static int filled;
    private static long fillStart;
    private static long fillNanos = -1;

    private CloudClimate() {
    }

    /** Another world: the texture all default climate, every tile to be made. */
    static void start(CloudConfig.Profile profile, ClientLevel world) {
        Minecraft mc = Minecraft.getInstance();
        IntegratedServer server = mc.hasSingleplayerServer() ? mc.getSingleplayerServer() : null;
        level = world;
        cover = new CloudCover(server == null ? null : server.getLevel(world.dimension()));
        CloudCover own = cover;
        farTiles = new FarTiles((x, z, tile) -> {
            if (cover == own) {
                take(x, z, tile);
            }
        });
        biomeByName.clear();
        held.clear();
        Arrays.fill(changes, 0);
        outdated.clear();
        readCells.clear();
        tintHere = null;
        System.arraycopy(profile.color, 0, shownTint, 0, 3);
        use(profile);
        byte[] texel = CloudCover.defaultTexel(profile);
        for (int i = 0; i < texels.length; i++) {
            texels[i] = texel[i & 3];
        }
        ByteBuffer all = MemoryUtil.memAlloc(texels.length);
        try (PixelTransfer transfer = PixelTransfer.bind2D(Clouds.MAP.glId())) {
            all.put(texels).flip();
            GL11C.glTexSubImage2D(GL11C.GL_TEXTURE_2D, 0, 0, 0, SIZE, SIZE, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, all);
        } finally {
            MemoryUtil.memFree(all);
        }
    }

    /** Other settings for the same world: every tile is made again from the biomes known, and shown as it was until then. */
    static void change(CloudConfig.Profile profile) {
        int cell = setup.cell();
        use(profile);
        if (setup.cell() != cell) {
            // Another grid: the loaded chunks are read again for it
            readCells.clear();
        }
    }

    private static void use(CloudConfig.Profile profile) {
        setup = Setup.of(current + 1, profile, level);
        current = setup.number();
        Arrays.fill(inWork, false);
        inFlight = 0;
        results.clear();
        filled = 0;
        fillStart = System.nanoTime();
        fillNanos = -1;
        ShadersCompanion.LOGGER.debug("Shaders Companion clouds: climate map for {}, biomes every {} blocks at y {}, blended over {} cells each way",
                LevelCalls.dimension(level), setup.cell(), setup.sampleY(), setup.kernel());
    }

    /** No clouds, or no world any more: jobs still queued are skipped, and nothing holds on to the world. */
    static void stop() {
        if (level != null) {
            level = null;
            cover = null;
            farTiles = null;
            setup = null;
            biomeByName.clear();
            current++;
        }
    }

    static boolean started() {
        return setup != null;
    }

    static int mapCentreX() {
        return centreX * TILE_BLOCKS;
    }

    static int mapCentreZ() {
        return centreZ * TILE_BLOCKS;
    }

    /** The scatter tint for the info texture: the profile's colour, or the blend of the biome rules' colours at the camera. */
    static float[] tint() {
        return shownTint;
    }

    /** Each frame while the clouds are linked: finished tiles uploaded, missing ones asked for, the tint at the camera eased toward its biomes'. */
    static void frame(double cameraX, double cameraZ, float rain, float thunder) {
        if (setup == null) {
            return;
        }
        centreX = (int) Math.floor(cameraX / TILE_BLOCKS + 0.5);
        centreZ = (int) Math.floor(cameraZ / TILE_BLOCKS + 0.5);
        for (Long key; (key = outdated.poll()) != null; ) {
            int slot = held.find((int) (key >> 32), 0, key.intValue());
            if (slot >= 0) {
                changes[slot]++;
            }
        }
        if (!results.isEmpty()) {
            uploadResults();
        }
        askForTiles(Math.round(rain * 4.0F), Math.round(thunder * 4.0F));
        updateTint(cameraX, cameraZ);
    }

    /** Has the worker make the tiles that are missing or were made with something else, nearest first. */
    private static void askForTiles(int rainQuarters, int thunderQuarters) {
        float storm = RAIN_STORM * rainQuarters / 4.0F + THUNDER_STORM * thunderQuarters / 4.0F;
        int weather = rainQuarters | thunderQuarters << 4;
        int done = 0;
        for (int i = 0; i < held.cells(); i++) {
            int x = centreX + held.x(i);
            int z = centreZ + held.z(i);
            int slot = held.find(x, 0, z);
            if (slot < 0) {
                slot = held.take(x, 0, z);
                heldVersion[slot] = null;
                changes[slot] = 0;
            }
            if (heldVersion[slot] != null && heldVersion[slot].is(setup.number(), weather, changes[slot])) {
                done++;
            } else if (!inWork[slot] && inFlight < MAX_IN_FLIGHT) {
                inWork[slot] = true;
                inFlight++;
                CloudCover from = cover;
                Setup with = setup;
                Version version = new Version(setup.number(), weather, changes[slot]);
                Clouds.WORKER.execute(() -> makeTile(from, with, x, z, version, storm));
            }
        }
        filled = done;
        if (done == held.cells() && fillNanos < 0) {
            fillNanos = System.nanoTime() - fillStart;
        }
    }

    /** On the worker. */
    private static void makeTile(CloudCover cover, Setup setup, int x, int z, Version version, float storm) {
        onWorker(setup, () -> {
            cover.prepare(setup);
            takeSamples(cover, setup);
            // (One that left the window would take the places of cells that came in from the cover's ring)
            boolean inWindow = held.reaches(x - centreX, 0, z - centreZ);
            results.add(new Result(x, z, version, inWindow ? cover.tile(x, z, storm) : null));
        });
    }

    /** A job for a setup, skipped once another is in use. */
    private static void onWorker(Setup setup, Runnable job) {
        if (setup.number() != current) {
            return;
        }
        try {
            job.run();
        } catch (Throwable t) {
            Clouds.failed(t);
        }
    }

    /** Uploads the tiles the worker finished, within the frame's budget but one at least: what the binding alone costs may be over it. */
    private static void uploadResults() {
        long start = System.nanoTime();
        int uploaded = 0;
        try (PixelTransfer transfer = PixelTransfer.bind2D(Clouds.MAP.glId())) {
            while (uploaded == 0 || uploaded < UPLOADS_PER_FRAME && System.nanoTime() - start < UPLOAD_NANOS) {
                Result result = results.poll();
                if (result == null) {
                    return;
                }
                if (result.version.setup() != setup.number()) {
                    // Made for the last setup, whose tiles aren't waited for any more
                    continue;
                }
                inFlight--;
                int slot = RingWindow.place(result.tileZ, TILES) * TILES + RingWindow.place(result.tileX, TILES);
                inWork[slot] = false;
                if (result.rgba != null && held.find(result.tileX, 0, result.tileZ) >= 0) {
                    heldVersion[slot] = result.version;
                    upload(result.rgba, slot % TILES * TILE, slot / TILES * TILE);
                    uploaded++;
                }
            }
        }
    }

    private static void upload(byte[] rgba, int x, int z) {
        if (upload == null) {
            upload = MemoryUtil.memAlloc(TILE * TILE * 4);
        }
        upload.clear();
        upload.put(rgba).flip();
        GL11C.glTexSubImage2D(GL11C.GL_TEXTURE_2D, 0, x, z, TILE, TILE, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, upload);
        for (int row = 0; row < TILE; row++) {
            System.arraycopy(rgba, row * TILE * 4, texels, ((z + row) * SIZE + x) * 4, TILE * 4);
        }
    }

    /** The tint where the camera is, asked for now and then and eased over about a second. */
    private static void updateTint(double cameraX, double cameraZ) {
        long now = System.nanoTime();
        if (now - lastTint > TINT_NANOS && tintQueued.compareAndSet(false, true)) {
            lastTint = now;
            CloudCover from = cover;
            Setup with = setup;
            Clouds.WORKER.execute(() -> {
                tintQueued.set(false);
                onWorker(with, () -> {
                    from.prepare(with);
                    tintHere = from.tint(cameraX, cameraZ);
                });
            });
        }
        float[] target = tintHere;
        float ease = (float) (1.0 - Math.exp(-(now - lastFrame) / 1.0E9));
        lastFrame = now;
        for (int c = 0; c < 3 && target != null; c++) {
            shownTint[c] += (target[c] - shownTint[c]) * ease;
        }
    }

    // Multiplayer: the biomes

    /** Each client tick: some cells of the loaded chunks around the camera read, some far tiles asked for. */
    static void tick(double cameraX, double cameraZ) {
        if (setup == null || cover.asksServer()) {
            return;
        }
        int blockX = (int) Math.floor(cameraX);
        int blockZ = (int) Math.floor(cameraZ);
        forgetCells();
        farTiles.tick(blockX, blockZ);
        int cell = setup.cell();
        int reach = (Minecraft.getInstance().options.getEffectiveRenderDistance() + 1) * 16;
        int read = 0;
        for (int z = Math.floorDiv(blockZ - reach, cell); z <= Math.floorDiv(blockZ + reach, cell); z++) {
            for (int x = Math.floorDiv(blockX - reach, cell); x <= Math.floorDiv(blockX + reach, cell) && read < SAMPLES_PER_TICK; x++) {
                if (!readCells.contains(CloudCover.key(x, z)) && readCell(x, z)) {
                    read++;
                }
            }
        }
        if (!cover.samples.isEmpty() && samplesQueued.compareAndSet(false, true)) {
            CloudCover into = cover;
            Setup with = setup;
            Clouds.WORKER.execute(() -> {
                samplesQueued.set(false);
                onWorker(with, () -> {
                    into.prepare(with);
                    takeSamples(into, with);
                });
            });
        }
    }

    private static boolean readCell(int cellX, int cellZ) {
        int x = cellX * setup.cell() + setup.cell() / 2;
        int z = cellZ * setup.cell() + setup.cell() / 2;
        LevelChunk chunk = level.getChunkSource().getChunk(x >> 4, z >> 4, false);
        if (chunk == null) {
            return false;
        }
        Holder<Biome> biome = chunk.getNoiseBiome(QuartPos.fromBlock(x), QuartPos.fromBlock(setup.sampleY()), QuartPos.fromBlock(z));
        cover.samples.add(new Sample(setup.cell(), cellX, cellZ, biome));
        readCells.add(CloudCover.key(cellX, cellZ));
        return true;
    }

    /**
     * Cells that left the window are read again when they come back: the worker's ring gives their places to the cells that
     * came in, known or not.
     */
    private static void forgetCells() {
        if (centreX == forgotAtX && centreZ == forgotAtZ) {
            return;
        }
        forgotAtX = centreX;
        forgotAtZ = centreZ;
        int cells = TILE_BLOCKS / setup.cell();
        int most = TILES / 2 * cells + setup.kernel() + 1;
        readCells.removeIf(cell -> Math.abs((int) (cell >> 32) - centreX * cells) > most || Math.abs((int) cell - centreZ * cells) > most);
    }

    /** A tile of the far store's land, for the cells whose middle is in it, unless they were read from loaded chunks. */
    private static void take(int tileX, int tileZ, FarGround.Tile tile) {
        int size = FarGround.CELLS * 16;
        int cell = setup.cell();
        for (int z = cell / 2; z < size; z += cell) {
            for (int x = cell / 2; x < size; x += cell) {
                int cellX = Math.floorDiv(tileX * size + x, cell);
                int cellZ = Math.floorDiv(tileZ * size + z, cell);
                Holder<Biome> biome = biomeByName.computeIfAbsent(tile.biome()[z / 16 * FarGround.CELLS + x / 16], name -> LevelCalls.biome(level, name));
                if (biome != null && !readCells.contains(CloudCover.key(cellX, cellZ))) {
                    cover.samples.add(new Sample(cell, cellX, cellZ, biome));
                }
            }
        }
    }

    /** On the worker: the samples read since, and the tiles made without them marked. */
    private static void takeSamples(CloudCover cover, Setup setup) {
        for (Sample sample; (sample = cover.samples.poll()) != null; ) {
            if (!cover.take(sample)) {
                continue;
            }
            // Tiles whose blur reaches this cell
            int cell = setup.cell();
            int reach = (setup.kernel() + 1) * cell;
            for (int z = Math.floorDiv(sample.cellZ() * cell - reach, TILE_BLOCKS); z <= Math.floorDiv((sample.cellZ() + 1) * cell + reach, TILE_BLOCKS); z++) {
                for (int x = Math.floorDiv(sample.cellX() * cell - reach, TILE_BLOCKS); x <= Math.floorDiv((sample.cellX() + 1) * cell + reach, TILE_BLOCKS); x++) {
                    outdated.add(CloudCover.key(x, z));
                }
            }
        }
    }

    /** How full the map is, for the status line. */
    static String status() {
        if (setup == null) {
            return "map not started";
        }
        return String.format("map %d%% (%s, %s)", filled * 100 / held.cells(), fillNanos >= 0 ? "filled in " + fillNanos / 1_000_000 + " ms" : inFlight + " tiles being made",
                cover.asksServer() ? "biomes from the integrated server" : "biomes from loaded chunks, " + readCells.size() + " read, and " + farTiles.read() + " far tiles");
    }

    /**
     * The map around the camera for a picture of ABGR pixels: 2 x 512 by 512, left coverage, type and density as red, green
     * and blue, right storm darkness; the camera's tile in the middle.
     */
    static int[] picture() {
        int minX = (centreX - TILES / 2) * TILE;
        int minZ = (centreZ - TILES / 2) * TILE;
        int[] pixels = new int[SIZE * 2 * SIZE];
        for (int z = 0; z < SIZE; z++) {
            for (int x = 0; x < SIZE; x++) {
                int i = (Math.floorMod(minZ + z, SIZE) * SIZE + Math.floorMod(minX + x, SIZE)) * 4;
                int storm = texels[i + 3] & 255;
                pixels[z * SIZE * 2 + x] = 0xFF000000 | (texels[i + 2] & 255) << 16 | (texels[i + 1] & 255) << 8 | texels[i] & 255;
                pixels[z * SIZE * 2 + SIZE + x] = 0xFF000000 | storm << 16 | storm << 8 | storm;
            }
        }
        return pixels;
    }
}
