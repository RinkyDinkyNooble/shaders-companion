package com.rinkynooble.shaderscompanion.client.far;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import java.util.Arrays;
import java.util.function.LongSupplier;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The tables of {@link StateColors}, which says what is in them: which colours are worked out when, for how long they
 * hold, and what changed since the GPU got them. The colours themselves come from the {@link Game}. Render thread; a
 * table is replaced when it grows and written in place otherwise, and any thread may read the states up to
 * {@link #resolved} and the biomes as it finds them.
 */
final class ColourTable {
    /** The ints a state has in {@link #colours}: its faces' colours, their own block light and their own sky light. */
    static final int STATE_INTS = 8;
    static final int BLOCK_LIGHT = 6;
    static final int SKY_LIGHT = 7;
    /** In {@link Game#faces}, behind those: the state's info. */
    static final int INFO = STATE_INTS;

    /** Where the colours come from. */
    interface Game {
        /**
         * A state's {@link #STATE_INTS} numbers, then its info without the property id, and one more number (any) when a
         * tint that changes with the seasons is in the colours.
         */
        int[] faces(BlockState state);

        /** A state's shader pack id as the info holds it (0: none). */
        int propertyId(BlockState state);

        /** A biome's grass, foliage and water colours, RGBA8; those of the plains for "" and for one that can't say. */
        int[] biome(String name);
    }

    /** Most time a frame spends on colours, but for new biomes'. */
    static final long BUDGET_NANOS = 300_000L;
    /** Every biome is asked again this often. */
    static final long BIOMES_AGAIN_NANOS = 5_000_000_000L;
    static final int PROPERTY_SHIFT = 16;

    private final Game game;
    private final LongSupplier clock;
    private volatile int[] colours = new int[0];
    private volatile int[] info = new int[0];
    private volatile int[] biomeColours = new int[0];
    private volatile int resolved;
    private volatile long version;
    private int changedFrom = Integer.MAX_VALUE;
    private int changedTo;

    private StateIds ids;
    private BiomeIds biomes;
    private int waterState = -1;
    /** A state's {@link Game#faces} as worked out since the resources were loaded. */
    private final Reference2ObjectOpenHashMap<BlockState, int[]> known = new Reference2ObjectOpenHashMap<>();
    /** Ids whose colours have a tint of the season in them, and how many of them are up to date with the biomes' colours. */
    private final IntArrayList seasonal = new IntArrayList();
    private int seasonalDone;
    /** The biomes' colours as they are being asked again, how many have answered, and when that began; null in between. */
    private int[] asking;
    private int asked;
    private long askedAt;

    // Statistics
    private long stateNanos;
    private int statesTimed;
    private long stateMaxNanos;

    ColourTable(Game game, LongSupplier clock) {
        this.game = game;
        this.clock = clock;
    }

    int[] colours() {
        return colours;
    }

    int[] info() {
        return info;
    }

    int[] biomeColours() {
        return biomeColours;
    }

    /** The id of still water, -1 until its colour is worked out. */
    int waterState() {
        return waterState;
    }

    /** State ids below this have their colours. */
    int resolved() {
        return resolved;
    }

    /** Grows with every change. */
    long version() {
        return version;
    }

    /** The state ids whose colours were written since the last {@link #uploaded}: from, and up to. */
    int changedFrom() {
        return Math.min(changedFrom, changedTo);
    }

    int changedTo() {
        return changedTo;
    }

    /** The GPU has the tables as they are now. */
    void uploaded() {
        changedFrom = Integer.MAX_VALUE;
        changedTo = 0;
    }

    /** The resources were loaded again: no colour holds. */
    void forget() {
        known.clear();
    }

    /**
     * Another world, or another dimension of it: its numbers mean other states and biomes, so nothing of the old tables is
     * read again. The states' colours hold, but for those of a season, which goes on while the player is away.
     */
    void begin(StateIds states, BiomeIds biomeIds) {
        ids = states;
        biomes = biomeIds;
        resolved = 0;
        biomeColours = new int[0];
        waterState = -1;
        seasonal.clear();
        seasonalDone = 0;
        asking = null;
        askedAt = clock.getAsLong();
        known.values().removeIf(faces -> faces.length > INFO + 1);
        version++;
    }

    /** Works out what is new, within the frame's budget. */
    void frame() {
        long start = clock.getAsLong();
        newBiomes();
        askBiomesAgain(start);
        int size = ids.size();
        if (resolved >= size && seasonalDone >= seasonal.size()) {
            return;
        }
        if (info.length < size) {
            int capacity = Math.max(size, info.length * 2);
            colours = Arrays.copyOf(colours, capacity * STATE_INTS);
            info = Arrays.copyOf(info, capacity);
        }
        // One state at least
        for (int id = resolved, first = id; id < size && (id == first || within(start)); id++) {
            resolve(id);
            resolved = id + 1;
        }
        while (seasonalDone < seasonal.size() && within(start)) {
            int id = seasonal.getInt(seasonalDone++);
            write(id, workedOut(ids.state(id)));
        }
        version++;
    }

    private boolean within(long start) {
        return clock.getAsLong() - start < BUDGET_NANOS;
    }

    /** Biomes without a colour get it at once: every tinted texture is grey without. */
    private void newBiomes() {
        String[] names = biomes.published();
        int had = biomeColours.length / 4;
        if (had >= names.length) {
            return;
        }
        int[] table = Arrays.copyOf(biomeColours, names.length * 4);
        for (int id = had; id < names.length; id++) {
            System.arraycopy(game.biome(names[id]), 0, table, id * 4, 3);
        }
        biomeColours = table;
        asking = null;
        version++;
    }

    /** All biomes every few seconds, as many a frame as the budget allows: a mod's seasons change them. */
    private void askBiomesAgain(long start) {
        if (asking == null) {
            if (start - askedAt < BIOMES_AGAIN_NANOS) {
                return;
            }
            askedAt = start;
            asking = new int[biomeColours.length];
            asked = 0;
        }
        String[] names = biomes.published();
        while (asked * 4 < asking.length) {
            if (!within(start)) {
                return;
            }
            System.arraycopy(game.biome(names[asked]), 0, asking, asked * 4, 3);
            asked++;
        }
        if (!Arrays.equals(asking, biomeColours)) {
            // Another season: a provider's own colours may have changed with it (birch and spruce leaves)
            biomeColours = asking;
            seasonalDone = 0;
            version++;
        }
        asking = null;
    }

    /** The shader pack's ids, or the colours it gives to liquids, are others now. */
    void propertiesChanged() {
        for (int id = 0; id < resolved; id++) {
            BlockState state = ids.state(id);
            if (state != null && state.getBlock() instanceof LiquidBlock) {
                write(id, workedOut(state));
            } else {
                info[id] = info[id] & (1 << PROPERTY_SHIFT) - 1 | propertyId(state);
                changed(id);
            }
        }
        version++;
    }

    private int propertyId(BlockState state) {
        return state == null ? 0 : game.propertyId(state) << PROPERTY_SHIFT;
    }

    private void resolve(int id) {
        BlockState state = ids.state(id);
        if (state == null || state.isAir()) {
            Arrays.fill(colours, id * STATE_INTS, (id + 1) * STATE_INTS, 0);
            info[id] = 0;
            changed(id);
            return;
        }
        int[] faces = known.get(state);
        if (faces == null) {
            long start = clock.getAsLong();
            faces = workedOut(state);
            long nanos = clock.getAsLong() - start;
            stateNanos += nanos;
            statesTimed++;
            stateMaxNanos = Math.max(stateMaxNanos, nanos);
        }
        write(id, faces);
        if (state == Blocks.WATER.defaultBlockState()) {
            waterState = id;
        }
        if (faces.length > INFO + 1) {
            // Up to date, if the ones before it are
            seasonalDone += seasonalDone == seasonal.size() ? 1 : 0;
            seasonal.add(id);
        }
    }

    private void write(int id, int[] faces) {
        System.arraycopy(faces, 0, colours, id * STATE_INTS, STATE_INTS);
        info[id] = faces[INFO] | propertyId(ids.state(id));
        changed(id);
    }

    private void changed(int id) {
        changedFrom = Math.min(changedFrom, id);
        changedTo = Math.max(changedTo, id + 1);
    }

    /** A state's colours, kept for the next world, but for liquids: theirs come from the fluid table of the shader pack in use. */
    private int[] workedOut(BlockState state) {
        int[] faces = game.faces(state);
        if (!(state.getBlock() instanceof LiquidBlock)) {
            known.put(state, faces);
        }
        return faces;
    }

    /** The status line's part. */
    String status() {
        return String.format("colours of %d of %d block states, %.0f us a state (at most %.0f)", resolved, ids == null ? 0 : ids.size(),
                statesTimed == 0 ? 0.0 : stateNanos / 1.0e3 / statesTimed, stateMaxNanos / 1.0e3);
    }
}
