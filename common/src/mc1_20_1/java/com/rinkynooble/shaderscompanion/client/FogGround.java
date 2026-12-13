package com.rinkynooble.shaderscompanion.client;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.client.far.FarGround;
import java.nio.ShortBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.system.MemoryUtil;

/**
 * The fog's ground map (API.md, "Fog", {@code fog_map}): a texel per chunk over 8 km around the camera, in world space,
 * in {@link #SLICES} slices of one 3D texture: how high fog reaches there, where the ground is and how much fog the place
 * collects; how much of each of the dimension's styles ({@link FogConfig.Style}) its biomes have; their tint; whether rain
 * or snow falls there while it rains. A chunk's texel is its coordinates modulo {@link #SIZE}, so the window follows the
 * camera without moving data.
 * <p>
 * The land: each loaded chunk's ground height (trees looked through; the lower half of 16 columns, so a street counts and
 * the roofs beside it don't), water and biome, read on the main thread within a budget, and past them the far store's
 * ({@link FarGround}). From it, on the fog's worker: how far a place lies below the land within about 300 blocks (a valley
 * holds fog, a ridge stands out of it), how wet it is (its biome, water nearby). Worked out again a moment after the land
 * known changed, and eased from what was shown, so nothing jumps as chunks load.
 */
final class FogGround {
    static final int SIZE = 512;
    /** Blocks per texel: a chunk. */
    static final int TEXEL = 16;
    /** The land, the weights of styles 0 to 3 and 4 to 7, the biomes' tint, what falls from the sky: four values a texel each. */
    static final int SLICES = 5;
    private static final int VALUES = SLICES * 4;
    private static final int TILE = FarGround.CELLS;
    private static final int TILES = SIZE / TILE;
    private static final int CHUNKS_PER_TICK = 24;
    private static final int ASKS = 4;
    private static final long AGAIN_UNKNOWN = 30_000_000_000L;
    private static final long AGAIN_KNOWN = 300_000_000_000L;
    private static final long COMPOSE_NANOS = 500_000_000L;
    /**
     * The camera moving more chunks than this in a frame was put somewhere else. A map then waits this long for the land
     * there, and for as long after it maps aren't eased, while more chunks come in.
     */
    private static final int JUMP = 2;
    private static final long ARRIVE_NANOS = 2_000_000_000L;
    /** A map is uploaded in pieces of this many rows, one a frame, those slices of it in which something changed. */
    private static final int ROWS = 32;
    private static final long NONE = Long.MIN_VALUE;
    /** What falls on a cell while it rains: nothing (a desert), rain, snow, or not known (a biome the game doesn't have). */
    private static final byte FALLS_NOTHING = 0;
    private static final byte FALLS_RAIN = 1;
    private static final byte FALLS_SNOW = 2;
    private static final byte FALLS_UNKNOWN = 3;
    /** Cells (256 blocks) within which unknown land has the nearest known land's weather, gone at twice that. */
    private static final float NEAR_KNOWN = 16.0F;
    /** This many known cells speak for the land beyond them (render distance 5 loads 169 with the edge). */
    private static final int ENOUGH_KNOWN = 150;

    /** The land per cell, by chunk coordinates modulo SIZE (guarded by itself: the main thread writes, the worker copies). */
    private static final class Land {
        final long[] key = new long[SIZE * SIZE];
        final boolean[] exact = new boolean[SIZE * SIZE];
        final float[] ground = new float[SIZE * SIZE];
        final float[] water = new float[SIZE * SIZE];
        /** The place of its biome in {@link #biomes}. */
        final short[] biome = new short[SIZE * SIZE];
        final byte[] falls = new byte[SIZE * SIZE];
    }

    /** What a biome is to the map: the place of its style ({@link FogPlaces}, -1 for no fog) and {@link FogConfig.BiomeFog}'s rest. */
    private record Climate(int place, float density, float[] color, float moisture) {
    }

    /** What a map is made from besides the land: the settings, and the climates of {@link #biomes} with them (grows with it, guarded by the land). */
    private record Look(float height, int places, List<Climate> climates, Climate unknown) {
    }

    private static Land land;
    private static FogConfig.Profile profile;
    private static FogPlaces places;
    /** The biomes of the land read so far (null first: one the game doesn't know), each one's place, and their climates. */
    private static final List<Holder<Biome>> biomes = new ArrayList<>();
    private static final Map<Biome, Integer> biomeIndex = new IdentityHashMap<>();
    private static final Map<String, Integer> biomeByName = new HashMap<>();
    private static List<Climate> climates;
    /** The settings changed since the last map that was shown whole, with all of it arrived at its values. */
    private static boolean changing;
    private static ClientLevel level;
    private static int generation;
    private static int centreX;
    private static int centreZ;
    private static int composedX;
    private static int composedZ;
    /** The centre of the map in the texture. */
    private static int shownX;
    private static int shownZ;
    /** Since when the camera has been where the land isn't in the map yet, after joining or a teleport; 0 otherwise. */
    private static long arrived;
    private static long easeFrom;
    private static boolean dirty;
    private static long lastCompose;
    private static int chunkCursor;
    private static final long[] tileAsked = new long[TILES * TILES];
    private static final long[] tileKey = new long[TILES * TILES];
    private static int asking;
    private static final AtomicBoolean composing = new AtomicBoolean();
    private static volatile Result result;
    private static Result uploading;
    private static int uploadPiece;
    private static ShortBuffer upload;
    private static boolean filled;
    private static final BlockPos.MutableBlockPos fallsAt = new BlockPos.MutableBlockPos();
    // For the status line
    private static int chunksRead;
    private static int tilesRead;
    private static int maps;
    private static int piecesSent;
    private static volatile long composeMillis;

    /** The worker's, while there is a map: what it shows, to ease from, and the fields the next one is worked out in. */
    private static final class Work {
        final long[] key = new long[SIZE * SIZE];
        final float[] shown = new float[SIZE * SIZE * VALUES];
        final short[] texels = new short[SIZE * SIZE * VALUES];
        final byte[] falls = new byte[SIZE * SIZE];
        final int[] nearest = new int[SIZE * SIZE];
        private final List<float[]> fields = new ArrayList<>();
        int fieldsUsed;

        Work() {
            Arrays.fill(key, NONE);
        }

        /** A field of zeros for this map (the last one's are used again). */
        float[] field() {
            if (fieldsUsed == fields.size()) {
                fields.add(new float[SIZE * SIZE]);
            }
            float[] field = fields.get(fieldsUsed++);
            Arrays.fill(field, 0.0F);
            return field;
        }

        float[] copy(float[] field) {
            float[] copy = field();
            System.arraycopy(field, 0, copy, 0, copy.length);
            return copy;
        }
    }

    private static volatile Work work;

    private static int texture;
    private static boolean allocated;

    /** {@code arrived}: the arrival whose land this map holds, -1 for none; {@code changed}: per piece of rows, a bit per slice. */
    private record Result(int generation, FogPlaces places, int centreX, int centreZ, long arrived, short[] texels, int[] changed, boolean settled) {
    }

    private FogGround() {
    }

    /** At startup (render thread): one empty texel. */
    static void register() {
        texture = Texture3D.placeholder(GL30C.GL_RGBA16F, GL11C.GL_REPEAT, 0, 0, 0, 0);
    }

    /** No longer read: the video memory goes. */
    static void release() {
        if (allocated) {
            allocated = false;
            Gl.deleteTexture(texture);
            register();
        }
    }

    static int texture() {
        return texture;
    }

    /** The placeholder grows to the whole map. */
    private static void allocate() {
        if (!allocated) {
            allocated = true;
            try (PixelTransfer transfer = PixelTransfer.save3D()) {
                GL11C.glBindTexture(GL12C.GL_TEXTURE_3D, texture);
                GL12C.glTexImage3D(GL12C.GL_TEXTURE_3D, 0, GL30C.GL_RGBA16F, SIZE, SIZE, SLICES, 0, GL11C.GL_RGBA, GL30C.GL_HALF_FLOAT, (ShortBuffer) null);
                GL11C.glTexParameteri(GL12C.GL_TEXTURE_3D, GL12C.GL_TEXTURE_WRAP_R, GL12C.GL_CLAMP_TO_EDGE);
            }
        }
    }

    static int centreBlockX() {
        return shownX * TEXEL;
    }

    static int centreBlockZ() {
        return shownZ * TEXEL;
    }

    /** Whether the map holds a first result for this world. */
    static boolean filled() {
        return filled;
    }

    static void start(FogConfig.Profile p, FogPlaces styles, ClientLevel world) {
        generation++;
        level = world;
        biomes.clear();
        biomeIndex.clear();
        biomeByName.clear();
        biomes.add(null);
        use(p, styles);
        changing = false;
        land = new Land();
        Arrays.fill(land.key, NONE);
        Arrays.fill(tileKey, NONE);
        asking = 0;
        chunkCursor = 0;
        arrived = System.nanoTime();
        dirty = false;
        filled = false;
        uploading = null;
        result = null;
        chunksRead = 0;
        tilesRead = 0;
        maps = 0;
        piecesSent = 0;
        allocate();
    }

    /** Other settings for the same world: the next map is made with them and eased in from the one shown. */
    static void change(FogConfig.Profile p, FogPlaces styles) {
        use(p, styles);
        dirty = true;
        changing = true;
    }

    /** Whether a map with the settings of the last {@link #change} is shown, with nothing left of those before. */
    static boolean changed() {
        return !changing;
    }

    private static void use(FogConfig.Profile p, FogPlaces styles) {
        profile = p;
        places = styles;
        climates = biomes.stream().map(FogGround::climate).collect(Collectors.toCollection(ArrayList::new));
    }

    private static Climate climate(Holder<Biome> biome) {
        FogConfig.BiomeFog fog = profile.of(biome);
        return new Climate(places.of(fog.style()), fog.density(), fog.color(), fog.moisture());
    }

    static void stop() {
        if (level != null) {
            generation++;
            level = null;
            profile = null;
            land = null;
            biomes.clear();
            biomeIndex.clear();
            biomeByName.clear();
            filled = false;
            uploading = null;
            result = null;
            // Also the map of a job still running here, which comes after the line above
            Fog.WORKER.execute(() -> {
                work = null;
                result = null;
            });
        }
    }

    // Main thread: the land

    /** Each client tick: some loaded chunks read (new ones, nearest first, then each again in turn), some far tiles asked for. */
    static void tick() {
        if (level == null) {
            return;
        }
        int reach = Minecraft.getInstance().options.getEffectiveRenderDistance() + 1;
        int side = 2 * reach + 1;
        int read = 0;
        for (int ring = 0; ring <= reach; ring++) {
            for (int z = centreZ - ring; z <= centreZ + ring; z++) {
                for (int x = centreX - ring; x <= centreX + ring; x += Math.abs(z - centreZ) == ring ? 1 : 2 * ring) {
                    if (read < CHUNKS_PER_TICK && (!known(x, z) || !land.exact[cell(x, z)])) {
                        read += readChunk(x, z) ? 1 : 0;
                    }
                }
            }
        }
        // One known chunk again in turn: land changes
        chunkCursor = (chunkCursor + 1) % (side * side);
        readChunk(centreX - reach + chunkCursor % side, centreZ - reach + chunkCursor / side);
        askTiles();
    }

    private static boolean readChunk(int x, int z) {
        LevelChunk chunk = level.getChunkSource().getChunk(x, z, false);
        if (chunk == null) {
            return false;
        }
        Heightmap tops = chunk.getOrCreateHeightmapUnprimed(Heightmap.Types.MOTION_BLOCKING);
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        int[] heights = new int[16];
        int water = 0;
        int bottom = level.getMinBuildHeight();
        for (int i = 0; i < 16; i++) {
            int bx = (i & 3) * 4 + 2;
            int bz = (i >> 2) * 4 + 2;
            int y = tops.getFirstAvailable(bx, bz);
            int stop = Math.max(bottom, y - 48);
            boolean wet = false;
            while (y > stop) {
                BlockState state = chunk.getBlockState(at.set(x * 16 + bx, y - 1, z * 16 + bz));
                if (state.getFluidState().is(FluidTags.WATER)) {
                    wet = true;
                    break;
                }
                if (!state.isAir() && !state.is(BlockTags.LEAVES) && !state.is(BlockTags.LOGS) && state.canOcclude()) {
                    break;
                }
                y--;
            }
            heights[i] = y;
            water += wet ? 1 : 0;
        }
        Arrays.sort(heights);
        float ground = 0.0F;
        for (int i = 0; i < 8; i++) {
            ground += heights[i] / 8.0F;
        }
        Holder<Biome> biome = chunk.getNoiseBiome(QuartPos.fromBlock(x * 16 + 8), QuartPos.fromBlock(Math.round(ground) + 1), QuartPos.fromBlock(z * 16 + 8));
        put(x, z, ground, water / 16.0F, index(biome), falls(biome.value(), x, z, ground), true);
        chunksRead++;
        return true;
    }

    /** What falls on a cell while it rains, by its biome and how high its ground is: cold heights get snow. */
    private static byte falls(Biome biome, int x, int z, float ground) {
        if (biome == null) {
            return FALLS_UNKNOWN;
        }
        return switch (biome.getPrecipitationAt(fallsAt.set(x * 16 + 8, Math.round(ground), z * 16 + 8))) {
            case NONE -> FALLS_NOTHING;
            case RAIN -> FALLS_RAIN;
            case SNOW -> FALLS_SNOW;
        };
    }

    private static void put(int x, int z, float ground, float water, int biome, byte falls, boolean exact) {
        int cell = cell(x, z);
        long key = key(x, z);
        Land l = land;
        boolean same = l.key[cell] == key;
        if (same && l.exact[cell] && !exact) {
            return;
        }
        if (same && Math.abs(l.ground[cell] - ground) < 0.5F && Math.abs(l.water[cell] - water) < 0.1F && l.biome[cell] == biome
                && l.falls[cell] == falls) {
            l.exact[cell] |= exact;
            return;
        }
        synchronized (l) {
            l.key[cell] = key;
            l.exact[cell] = exact;
            l.ground[cell] = ground;
            l.water[cell] = water;
            l.biome[cell] = (short) biome;
            l.falls[cell] = falls;
        }
        dirty = true;
    }

    /** The far store's tiles around the camera, nearest first, a few at a time; unknown ones again after a while. */
    private static void askTiles() {
        if (asking >= ASKS || !FarGround.available()) {
            return;
        }
        long now = System.nanoTime();
        int tileX = Math.floorDiv(centreX, TILE);
        int tileZ = Math.floorDiv(centreZ, TILE);
        for (int ring = 0; ring < TILES / 2 && asking < ASKS; ring++) {
            for (int dz = -ring; dz <= ring && asking < ASKS; dz++) {
                for (int dx = -ring; dx <= ring && asking < ASKS; dx += dz == -ring || dz == ring ? 1 : Math.max(1, 2 * ring)) {
                    int tx = tileX + dx;
                    int tz = tileZ + dz;
                    int slot = Math.floorMod(tz, TILES) * TILES + Math.floorMod(tx, TILES);
                    if (tileKey[slot] == key(tx, tz) && now - tileAsked[slot] < 0L) {
                        continue;
                    }
                    tileKey[slot] = key(tx, tz);
                    tileAsked[slot] = now + AGAIN_UNKNOWN;
                    ask(tx, tz, slot);
                }
            }
        }
    }

    private static void ask(int tx, int tz, int slot) {
        int asked = generation;
        asking++;
        CompletableFuture<FarGround.Tile> future = FarGround.ask(tx, tz);
        future.whenCompleteAsync((tile, error) -> {
            if (asked != generation) {
                return;
            }
            asking--;
            if (error != null || tile == null) {
                return;
            }
            tilesRead++;
            tileAsked[slot] = System.nanoTime() + AGAIN_KNOWN;
            for (int z = 0; z < TILE; z++) {
                for (int x = 0; x < TILE; x++) {
                    int i = x + TILE * z;
                    if (!Float.isNaN(tile.ground()[i])) {
                        int biome = biomeByName.computeIfAbsent(tile.biome()[i], name -> index(LevelCalls.biome(level, name)));
                        put(tx * TILE + x, tz * TILE + z, tile.ground()[i], tile.water()[i], biome,
                                falls(biome == 0 ? null : biomes.get(biome).value(), tx * TILE + x, tz * TILE + z, tile.ground()[i]), false);
                    }
                }
            }
        }, Minecraft.getInstance());
    }

    /** A biome's place in {@link #biomes}; 0 for null. */
    private static int index(Holder<Biome> biome) {
        if (biome == null) {
            return 0;
        }
        return biomeIndex.computeIfAbsent(biome.value(), value -> {
            biomes.add(biome);
            synchronized (land) {
                climates.add(climate(biome));
            }
            return biomes.size() - 1;
        });
    }

    private static boolean known(int x, int z) {
        return land.key[cell(x, z)] == key(x, z);
    }

    /** Whether the land of the chunk at the camera and of those around it is known. */
    private static boolean knownHere() {
        for (int i = 0; i < 9; i++) {
            if (!known(centreX - 1 + i % 3, centreZ - 1 + i / 3)) {
                return false;
            }
        }
        return true;
    }

    private static int cell(int x, int z) {
        return (z & SIZE - 1) * SIZE + (x & SIZE - 1);
    }

    private static long key(int x, int z) {
        return (long) x << 32 | (z & 0xFFFFFFFFL);
    }

    // Render thread: the upload

    static void frame(double cameraX, double cameraZ) {
        if (level == null) {
            return;
        }
        long now = System.nanoTime();
        int x = (int) Math.floor(cameraX / TEXEL);
        int z = (int) Math.floor(cameraZ / TEXEL);
        boolean jumped = Math.max(Math.abs(x - centreX), Math.abs(z - centreZ)) > JUMP;
        centreX = x;
        centreZ = z;
        boolean known = arrived == 0L && !jumped || knownHere();
        if (jumped && !known) {
            arrived = now;
        }
        boolean moved = Math.abs(centreX - composedX) >= 16 || Math.abs(centreZ - composedZ) >= 16;
        if ((dirty || moved || arrived != 0L && known) && (known || now - arrived > ARRIVE_NANOS) && now - lastCompose > COMPOSE_NANOS && result == null && uploading == null
                && composing.compareAndSet(false, true)) {
            dirty = false;
            lastCompose = now;
            if (moved || !filled) {
                composedX = centreX;
                composedZ = centreZ;
            }
            int cx = composedX;
            int cz = composedZ;
            Land from = land;
            Look look = new Look(profile.height, places.count(), climates, climates.get(0));
            FogPlaces styles = places;
            int g = generation;
            long arrival = known ? arrived : -1L;
            boolean ease = filled && arrived == 0L && now - easeFrom > 0L;
            // For where no land is known at all: what falls where the camera is
            BlockPos eye = Minecraft.getInstance().gameRenderer.getMainCamera().getBlockPosition();
            byte here = falls(level.getBiome(eye).value(), centreX, centreZ, eye.getY());
            Fog.WORKER.execute(() -> {
                try {
                    long start = System.nanoTime();
                    result = compose(from, look, styles, g, cx, cz, here, ease, arrival);
                    composeMillis = (System.nanoTime() - start) / 1_000_000;
                } catch (Throwable t) {
                    work = null;
                    ShadersCompanion.LOGGER.error("Shaders Companion fog: the ground map failed", t);
                } finally {
                    composing.set(false);
                }
            });
        }
        if (uploading == null && result != null) {
            uploading = result.generation == generation ? result : null;
            result = null;
            uploadPiece = 0;
        }
        if (uploading != null) {
            while (uploadPiece < uploading.changed.length && uploading.changed[uploadPiece] == 0) {
                uploadPiece++;
            }
            if (uploadPiece < uploading.changed.length) {
                upload(uploading, uploadPiece++);
            }
            if (uploadPiece == uploading.changed.length) {
                dirty |= !uploading.settled;
                changing &= !uploading.settled || uploading.places != places;
                shownX = uploading.centreX;
                shownZ = uploading.centreZ;
                if (arrived != 0L && uploading.arrived == arrived) {
                    arrived = 0L;
                    easeFrom = now + ARRIVE_NANOS;
                }
                uploading = null;
                filled = true;
                maps++;
            }
        }
    }

    private static void upload(Result map, int piece) {
        if (upload == null) {
            upload = MemoryUtil.memAllocShort(SIZE * ROWS * 4);
        }
        try (PixelTransfer transfer = PixelTransfer.save3D()) {
            GL11C.glBindTexture(GL12C.GL_TEXTURE_3D, texture);
            for (int slice = 0; slice < SLICES; slice++) {
                if ((map.changed[piece] >> slice & 1) != 0) {
                    upload.clear();
                    upload.put(map.texels, (slice * SIZE + piece * ROWS) * SIZE * 4, SIZE * ROWS * 4).flip();
                    GL12C.glTexSubImage3D(GL12C.GL_TEXTURE_3D, 0, 0, piece * ROWS, slice, SIZE, ROWS, 1, GL11C.GL_RGBA, GL30C.GL_HALF_FLOAT, upload);
                    piecesSent++;
                }
            }
        }
    }

    // Worker

    /**
     * The map's texels, slice after slice: top of the fog (world Y at full strength), ground (world Y), how much fog the
     * place collects (0 to 1), moisture; the weights of the styles (a biome's density in its own style's); the tint; the
     * share of what falls (rain or snow), the part of it that is snow, the first over a wider stretch.
     */
    private static Result compose(Land from, Look look, FogPlaces places, int g, int cx, int cz, byte atCamera, boolean ease, long arrival) {
        int n = SIZE * SIZE;
        int minX = cx - SIZE / 2;
        int minZ = cz - SIZE / 2;
        Work w = work;
        if (w == null) {
            work = w = new Work();
        }
        w.fieldsUsed = 0;
        float[] known = w.field();
        float[] ground = w.field();
        float[] water = w.field();
        float[] moisture = w.field();
        int styles = look.places;
        float[][] weight = new float[styles][];
        for (int k = 0; k < styles; k++) {
            weight[k] = w.field();
        }
        float[][] tint = {w.field(), w.field(), w.field()};
        byte[] falls = w.falls;
        Arrays.fill(falls, FALLS_UNKNOWN);
        synchronized (from) {
            for (int z = 0; z < SIZE; z++) {
                for (int x = 0; x < SIZE; x++) {
                    int i = z * SIZE + x;
                    int cell = cell(minX + x, minZ + z);
                    if (from.key[cell] == key(minX + x, minZ + z)) {
                        known[i] = 1.0F;
                        ground[i] = from.ground[cell];
                        water[i] = from.water[cell];
                        falls[i] = from.falls[cell];
                        Climate climate = look.climates.get(from.biome[cell]);
                        moisture[i] = climate.moisture;
                        if (climate.place >= 0) {
                            weight[climate.place][i] = climate.density;
                        }
                        for (int c = 0; c < 3; c++) {
                            tint[c][i] = climate.color[c];
                        }
                    }
                }
            }
        }
        float[] near = w.copy(known);
        float[] local = w.copy(ground);
        blur(near, 1, 1);
        blur(local, 1, 1);
        float[] wide = w.copy(known);
        float[] around = w.copy(ground);
        // Three box blurs, 7 chunks to each side: about a Gaussian of 120 blocks, reaching some 300
        blur(wide, 7, 3);
        blur(around, 7, 3);
        float[] middle = w.copy(known);
        blur(middle, 2, 2);
        blur(water, 2, 2);
        blur(moisture, 2, 2);
        for (float[] field : weight) {
            blur(field, 2, 2);
        }
        for (float[] field : tint) {
            blur(field, 2, 2);
        }
        // What falls from the sky: every cell has some, so plain means: over about 100 blocks from edge to edge of a border,
        // and over some 500 for the clouds above it
        float[] wets = w.field();
        float[] snows = w.field();
        spreadFalls(falls, w.nearest, atCamera, wets, snows);
        float[] cover = w.copy(wets);
        blur(wets, 2, 2);
        blur(snows, 2, 2);
        blur(cover, 7, 3);
        int[] changed = new int[SIZE / ROWS];
        float[] value = new float[VALUES];
        boolean settled = true;
        for (int z = 0; z < SIZE; z++) {
            for (int x = 0; x < SIZE; x++) {
                int i = z * SIZE + x;
                int cell = cell(minX + x, minZ + z);
                float mean = wide[i] > 1e-3F ? around[i] / wide[i] : 64.0F;
                float here = near[i] > 1e-3F ? local[i] / near[i] : mean;
                float wet = middle[i] > 1e-3F ? water[i] / middle[i] : 0.0F;
                float damp = middle[i] > 1e-3F ? moisture[i] / middle[i] : look.unknown.moisture;
                float below = Math.max(mean - here, 0.0F);
                float above = Math.max(here - mean, 0.0F);
                float total = clamp(damp * 0.85F + wet * 0.5F);
                // Flat land keeps a thin layer, a hollow 20 blocks deep or a lake fills up, a ridge sheds it; dry land has none
                float collects = clamp(0.35F + below / 20.0F + 0.35F * wet);
                float amount = smooth(clamp((total - 0.08F) / 0.5F)) * collects * (float) Math.exp(-above / 14.0F);
                float top = here + look.height * (5.0F + 8.0F * total + 5.0F * wet + 0.65F * Math.min(below, 48.0F));
                value[0] = top;
                value[1] = here;
                value[2] = amount;
                value[3] = total;
                boolean land = middle[i] > 1e-3F;
                for (int k = 0; k < styles; k++) {
                    value[4 + k] = land ? weight[k][i] / middle[i] : k == look.unknown.place ? 1.0F : 0.0F;
                }
                for (int c = 0; c < 3; c++) {
                    value[12 + c] = land ? tint[c][i] / middle[i] : 1.0F;
                }
                value[15] = 1.0F;
                // (The blurs' running sums can end a hair under 0)
                value[16] = clamp(wets[i]);
                value[17] = Math.min(clamp(snows[i]), value[16]);
                value[18] = clamp(cover[i]);
                value[19] = 0.0F;
                long key = key(minX + x, minZ + z);
                boolean same = ease && w.key[cell] == key;
                w.key[cell] = key;
                for (int slice = 0; slice < SLICES; slice++) {
                    // How far the texel is from the one shown, in quarters of a block or hundredths: up to 1 it stays
                    int first = slice * 4;
                    int at = cell * VALUES + first;
                    float apart = 0.0F;
                    for (int c = 0; c < 4 && same; c++) {
                        apart = Math.max(apart, Math.abs(value[first + c] - w.shown[at + c]) * (first + c < 2 ? 4.0F : 100.0F));
                    }
                    if (same && apart <= 1.0F) {
                        continue;
                    }
                    boolean part = apart * 0.6F > 1.0F;
                    settled &= !part;
                    for (int c = 0; c < 4; c++) {
                        float old = w.shown[at + c];
                        float v = part ? old + (value[first + c] - old) * 0.4F : value[first + c];
                        w.shown[at + c] = v;
                        w.texels[(slice * n + cell) * 4 + c] = Half.of(v);
                    }
                    changed[cell / SIZE / ROWS] |= 1 << slice;
                }
            }
        }
        return new Result(g, places, cx, cz, arrival, w.texels, changed, settled);
    }

    /**
     * What falls on every cell, as shares (wet: rain or snow; snow: the part of it that is snow). Known land has its own.
     * Unknown land has the nearest known land's within {@link #NEAR_KNOWN} cells of it and, from twice that on, one value:
     * the mean of all known land, so a patch at the edge of the loaded chunks doesn't decide for the kilometres behind it.
     * While few cells are known that mean leans on what falls where the camera is ({@code atCamera}).
     */
    private static void spreadFalls(byte[] falls, int[] nearest, byte atCamera, float[] wet, float[] snow) {
        int n = falls.length;
        int known = 0;
        float meanWet = 0.0F;
        float meanSnow = 0.0F;
        for (int i = 0; i < n; i++) {
            nearest[i] = falls[i] == FALLS_UNKNOWN ? -1 : i;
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
        for (int i = 0; i < n; i++) {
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
        return falls == FALLS_RAIN || falls == FALLS_SNOW ? 1.0F : 0.0F;
    }

    private static float snowOf(byte falls) {
        return falls == FALLS_SNOW ? 1.0F : 0.0F;
    }

    /**
     * Gives every cell without one (-1) the nearest cell that has one: two sweeps that hand the nearest found so far on,
     * near enough to exact.
     */
    private static void findNearest(int[] nearest) {
        int n = nearest.length;
        for (int sweep = 0; sweep < 2; sweep++) {
            int way = sweep == 0 ? -1 : 1;
            for (int k = 0; k < n; k++) {
                int i = sweep == 0 ? k : n - 1 - k;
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

    /** Box blurs of a SIZE x SIZE field along both axes, edges repeated; the same on values and weights, so their quotient is a mean. */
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

    /** A float as a half float (GL_HALF_FLOAT), rounded; out of range clamped. */
    static final class Half {
        private Half() {
        }

        static short of(float value) {
            int bits = Float.floatToIntBits(value);
            int sign = bits >>> 16 & 0x8000;
            int rounded = (bits & 0x7FFFFFFF) + 0x1000;
            if (rounded >= 0x47800000) {
                return (short) (sign | 0x7BFF);
            }
            return (short) (rounded < 0x38800000 ? sign : sign | rounded - 0x38000000 >>> 13);
        }
    }

    static String status() {
        return level == null ? "ground map not started" : String.format(Locale.ROOT, "ground map %s (%d chunks and %d far tiles read; %d maps, %d MB uploaded, the last worked out in %d ms)",
                filled ? "ready" : "filling", chunksRead, tilesRead, maps, (long) piecesSent * SIZE * ROWS * 8 >> 20, composeMillis);
    }

    /** The shown values at a block ({top, ground, amount, moisture}, the styles' weights, the tint and 1, what falls: {share, snow, wide, 0}), or null. */
    static float[] valuesAt(int blockX, int blockZ) {
        Work w = work;
        int cell = cell(blockX >> 4, blockZ >> 4);
        return w == null || !filled ? null : Arrays.copyOfRange(w.shown, cell * VALUES, cell * VALUES + VALUES);
    }

    /**
     * The share of the rain that falls at a place (world x and z) at or near the camera, as the texture gives it: between the
     * four nearest chunks. NaN where the map holds another place, or only a guess since the camera has just arrived.
     */
    static float rainAt(double x, double z) {
        if (arrived != 0L) {
            return Float.NaN;
        }
        double u = x / TEXEL - 0.5;
        double v = z / TEXEL - 0.5;
        int cellX = (int) Math.floor(u);
        int cellZ = (int) Math.floor(v);
        float partX = (float) (u - cellX);
        float partZ = (float) (v - cellZ);
        float north = shownRain(cellX, cellZ) * (1.0F - partX) + shownRain(cellX + 1, cellZ) * partX;
        float south = shownRain(cellX, cellZ + 1) * (1.0F - partX) + shownRain(cellX + 1, cellZ + 1) * partX;
        return north * (1.0F - partZ) + south * partZ;
    }

    private static float shownRain(int x, int z) {
        Work w = work;
        int cell = cell(x, z);
        return w != null && w.key[cell] == key(x, z) ? w.shown[cell * VALUES + 16] : Float.NaN;
    }

    /** The map around the camera for a picture, 512 x 512 ABGR: red how much fog, green how far its top is above the ground, blue the ground's height. */
    static int[] picture() {
        Work w = work;
        int[] pixels = new int[SIZE * SIZE];
        if (w == null) {
            return pixels;
        }
        float[] s = w.shown;
        for (int z = 0; z < SIZE; z++) {
            for (int x = 0; x < SIZE; x++) {
                int cell = cell(shownX - SIZE / 2 + x, shownZ - SIZE / 2 + z) * VALUES;
                int r = Math.round(clamp(s[cell + 2]) * 255.0F);
                int green = Math.round(clamp((s[cell] - s[cell + 1]) / 48.0F) * 255.0F);
                int b = Math.round(clamp((s[cell + 1] - 40.0F) / 120.0F) * 255.0F);
                pixels[z * SIZE + x] = 0xFF000000 | b << 16 | green << 8 | r;
            }
        }
        return pixels;
    }

    /** Where rain (blue) and snow (white) fall around the camera, and what stays dry (sand), 512 x 512 ABGR, shaded by the ground's height. */
    static int[] rainPicture() {
        Work w = work;
        int[] pixels = new int[SIZE * SIZE];
        if (w == null) {
            return pixels;
        }
        float[] s = w.shown;
        for (int z = 0; z < SIZE; z++) {
            for (int x = 0; x < SIZE; x++) {
                int cell = cell(shownX - SIZE / 2 + x, shownZ - SIZE / 2 + z) * VALUES;
                float snow = clamp(s[cell + 17]);
                float rain = clamp(s[cell + 16]) - snow;
                float dry = 1.0F - rain - snow;
                float light = 0.55F + 0.45F * clamp((s[cell + 1] - 40.0F) / 120.0F);
                int r = Math.round(255.0F * clamp(light * (0.9F * dry + 0.15F * rain + snow)));
                int green = Math.round(255.0F * clamp(light * (0.75F * dry + 0.35F * rain + snow)));
                int b = Math.round(255.0F * clamp(light * (0.45F * dry + 0.95F * rain + snow)));
                pixels[z * SIZE + x] = 0xFF000000 | b << 16 | green << 8 | r;
            }
        }
        return pixels;
    }
}
