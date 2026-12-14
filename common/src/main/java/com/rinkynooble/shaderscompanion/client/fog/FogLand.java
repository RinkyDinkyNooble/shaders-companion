package com.rinkynooble.shaderscompanion.client.fog;

import com.rinkynooble.shaderscompanion.client.far.FarGround;
import com.rinkynooble.shaderscompanion.client.world.FarTiles;
import com.rinkynooble.shaderscompanion.compat.LevelCalls;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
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

/**
 * What the fog knows of a world's land, a cell per chunk at its coordinates modulo {@link #SIZE}: the ground's height
 * (trees looked through; the lower half of 16 columns, so a street counts and the roofs beside it don't), how much of it
 * is water, its biome and what falls from its sky. Loaded chunks are read within a budget a tick, and past them the far
 * store's land ({@link FarTiles}).
 * <p>
 * Main thread only, but for the cells and the climates of a {@link Look}: the fog's worker reads them holding this
 * object's lock, and they change only under it.
 */
final class FogLand {
    /** Cells on each side of the window around the camera. */
    static final int SIZE = 512;
    private static final int CHUNKS_PER_TICK = 24;
    private static final long NONE = Long.MIN_VALUE;
    /** What falls on a cell while it rains: nothing (a desert), rain, snow, or not known (a biome the game doesn't have). */
    static final byte FALLS_NOTHING = 0;
    static final byte FALLS_RAIN = 1;
    static final byte FALLS_SNOW = 2;
    static final byte FALLS_UNKNOWN = 3;

    /** What a biome is to the map: the place of its style ({@link FogPlaces}, -1 for no fog) and {@link FogConfig.BiomeFog}'s rest. */
    record Climate(int place, float density, float[] color, float moisture) {
    }

    /** What a map is made with besides the land: the settings, and what each {@link #biome} is with them; {@code unknown}: the first. */
    record Look(float height, int places, List<Climate> climates, Climate unknown) {
        /**
         * What a biome is. One met after other settings took the place of these isn't among them: it counts as unknown in
         * the map still made with these, and the next map has it.
         */
        Climate of(int biome) {
            return biome < this.climates.size() ? this.climates.get(biome) : this.unknown;
        }
    }

    /** Per cell the chunk it holds ({@link #key}), {@link #NONE} for none. */
    final long[] chunk = new long[SIZE * SIZE];
    final float[] ground = new float[SIZE * SIZE];
    final float[] water = new float[SIZE * SIZE];
    /** The place of its biome among those met so far, 0 for one the game doesn't know. */
    final short[] biome = new short[SIZE * SIZE];
    final byte[] falls = new byte[SIZE * SIZE];
    /** Read from the chunk itself, not from the far store. */
    private final boolean[] exact = new boolean[SIZE * SIZE];

    private final ClientLevel level;
    private final FarTiles farTiles = new FarTiles(this::take);
    private FogConfig.Profile profile;
    private FogPlaces places;
    private List<Climate> climates;
    private final List<Holder<Biome>> biomes = new ArrayList<>();
    private final Map<Biome, Integer> biomeIndex = new IdentityHashMap<>();
    private final Map<String, Integer> biomeByName = new HashMap<>();
    /** The loaded chunk read again next. */
    private int cursor;
    private final BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
    /** Whether anything changed since this was last set to false. */
    boolean changed;
    private int chunksRead;

    FogLand(ClientLevel level, FogConfig.Profile profile, FogPlaces places) {
        this.level = level;
        Arrays.fill(this.chunk, NONE);
        this.biomes.add(null);
        this.use(profile, places);
    }

    /** Other settings: the land stays, what its biomes are to the fog is worked out again. */
    void use(FogConfig.Profile profile, FogPlaces places) {
        this.profile = profile;
        this.places = places;
        List<Climate> climates = new ArrayList<>();
        this.biomes.forEach(biome -> climates.add(this.climate(biome)));
        this.climates = climates;
    }

    Look look() {
        return new Look(this.profile.height, this.places.count(), this.climates, this.climates.get(0));
    }

    private Climate climate(Holder<Biome> biome) {
        FogConfig.BiomeFog fog = this.profile.of(biome);
        return new Climate(this.places.of(fog.style()), fog.density(), fog.color(), fog.moisture());
    }

    /** A biome's place in {@link #biomes}; 0 for null. */
    private int index(Holder<Biome> biome) {
        return biome == null ? 0 : this.biomeIndex.computeIfAbsent(biome.value(), value -> {
            this.biomes.add(biome);
            synchronized (this) {
                this.climates.add(this.climate(biome));
            }
            return this.biomes.size() - 1;
        });
    }

    /** Each client tick: some loaded chunks read (new ones, nearest first, then each again in turn), some far tiles asked for. */
    void tick(int centreX, int centreZ) {
        int reach = Minecraft.getInstance().options.getEffectiveRenderDistance() + 1;
        int side = 2 * reach + 1;
        int read = 0;
        for (int ring = 0; ring <= reach; ring++) {
            for (int z = centreZ - ring; z <= centreZ + ring; z++) {
                for (int x = centreX - ring; x <= centreX + ring; x += Math.abs(z - centreZ) == ring ? 1 : 2 * ring) {
                    if (read < CHUNKS_PER_TICK && !(this.known(x, z) && this.exact[cell(x, z)])) {
                        read += this.readChunk(x, z) ? 1 : 0;
                    }
                }
            }
        }
        // One known chunk again in turn: land changes
        this.cursor = (this.cursor + 1) % (side * side);
        this.readChunk(centreX - reach + this.cursor % side, centreZ - reach + this.cursor / side);
        this.farTiles.tick(centreX * 16, centreZ * 16);
    }

    private boolean readChunk(int x, int z) {
        LevelChunk chunk = this.level.getChunkSource().getChunk(x, z, false);
        if (chunk == null) {
            return false;
        }
        Heightmap tops = chunk.getOrCreateHeightmapUnprimed(Heightmap.Types.MOTION_BLOCKING);
        int[] heights = new int[16];
        int wet = 0;
        for (int i = 0; i < 16; i++) {
            int bx = x * 16 + (i & 3) * 4 + 2;
            int bz = z * 16 + (i >> 2) * 4 + 2;
            heights[i] = this.groundUnder(chunk, bx, tops.getFirstAvailable(bx & 15, bz & 15), bz);
            wet += chunk.getBlockState(this.at.set(bx, heights[i] - 1, bz)).getFluidState().is(FluidTags.WATER) ? 1 : 0;
        }
        Arrays.sort(heights);
        float ground = 0.0F;
        for (int i = 0; i < 8; i++) {
            ground += heights[i] / 8.0F;
        }
        Holder<Biome> biome = chunk.getNoiseBiome(QuartPos.fromBlock(x * 16 + 8), QuartPos.fromBlock(Math.round(ground) + 1), QuartPos.fromBlock(z * 16 + 8));
        this.put(x, z, ground, wet / 16.0F, biome, true);
        this.chunksRead++;
        return true;
    }

    /** The height over the first ground or water below a column's top, 48 blocks down at most. */
    private int groundUnder(LevelChunk chunk, int x, int top, int z) {
        int stop = Math.max(LevelCalls.lowestY(this.level), top - 48);
        for (int y = top; y > stop; y--) {
            BlockState state = chunk.getBlockState(this.at.set(x, y - 1, z));
            boolean tree = state.is(BlockTags.LEAVES) || state.is(BlockTags.LOGS);
            if (state.getFluidState().is(FluidTags.WATER) || !state.isAir() && !tree && state.canOcclude()) {
                return y;
            }
        }
        return Math.min(stop, top);
    }

    /** A tile of the far store's land. */
    private void take(int tileX, int tileZ, FarGround.Tile tile) {
        for (int i = 0; i < tile.ground().length; i++) {
            if (!Float.isNaN(tile.ground()[i])) {
                int known = this.biomeByName.computeIfAbsent(tile.biome()[i], name -> this.index(LevelCalls.biome(this.level, name)));
                this.put(tileX * FarGround.CELLS + i % FarGround.CELLS, tileZ * FarGround.CELLS + i / FarGround.CELLS, tile.ground()[i], tile.water()[i], this.biomes.get(known), false);
            }
        }
    }

    private void put(int x, int z, float ground, float water, Holder<Biome> biome, boolean exact) {
        int cell = cell(x, z);
        boolean same = this.known(x, z);
        if (same && this.exact[cell] && !exact) {
            return;
        }
        int index = this.index(biome);
        byte falls = this.falls(biome, x, z, Math.round(ground));
        if (same && Math.abs(this.ground[cell] - ground) < 0.5F && Math.abs(this.water[cell] - water) < 0.1F && this.biome[cell] == index && this.falls[cell] == falls) {
            this.exact[cell] |= exact;
            return;
        }
        synchronized (this) {
            this.chunk[cell] = key(x, z);
            this.exact[cell] = exact;
            this.ground[cell] = ground;
            this.water[cell] = water;
            this.biome[cell] = (short) index;
            this.falls[cell] = falls;
        }
        this.changed = true;
    }

    /** What falls at a height of a chunk while it rains, by its biome: cold heights get snow. */
    byte falls(Holder<Biome> biome, int x, int z, int y) {
        if (biome == null) {
            return FALLS_UNKNOWN;
        }
        return switch (LevelCalls.falls(this.level, biome.value(), this.at.set(x * 16 + 8, y, z * 16 + 8))) {
            case NONE -> FALLS_NOTHING;
            case RAIN -> FALLS_RAIN;
            case SNOW -> FALLS_SNOW;
        };
    }

    /** Whether the land of a chunk and of those around it is known. */
    boolean knownAround(int x, int z) {
        for (int i = 0; i < 9; i++) {
            if (!this.known(x - 1 + i % 3, z - 1 + i / 3)) {
                return false;
            }
        }
        return true;
    }

    private boolean known(int x, int z) {
        return this.chunk[cell(x, z)] == key(x, z);
    }

    /** The cell of a chunk, in this and in the map made of it. */
    static int cell(int x, int z) {
        return (z & SIZE - 1) * SIZE + (x & SIZE - 1);
    }

    static long key(int x, int z) {
        return (long) x << 32 | z & 0xFFFFFFFFL;
    }

    /** For the status line. */
    String status() {
        return this.chunksRead + " chunks and " + this.farTiles.read() + " far tiles read";
    }
}
