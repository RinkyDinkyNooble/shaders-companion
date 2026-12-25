package com.rinkynooble.shaderscompanion.client.lattice;

import com.rinkynooble.shaderscompanion.client.material.Materials;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.ToIntFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * What the lattice keeps of a block, worked out once ({@link BlockDescriber}): its shape in cells, its bits (light
 * emission, flags, material class), its fine detail ({@link LatticeDetail}) and its air flags. A look is a number for all
 * four: the block state's id, as a block looks the same wherever it stands. Only a block with a block entity may not (a
 * modded cable's arms are where its block entity is connected), so those are looked at wherever they stand, and each
 * further shape a state turns up with is a look of its own: a variant. A chiselled wall has hundreds of them, so they are
 * worked out as far as the frame has time, at least one a section. Render thread.
 */
final class BlockLooks {
    // Cell bits (API.md, "lattice_cells")
    static final int EMISSION_SHIFT = 8;
    static final int WATER = 1 << 12;
    static final int LAVA = 1 << 13;
    static final int SEE_THROUGH = 1 << 14;
    static final int NO_COLLISION = 1 << 15;
    private static final int CLASS_SHIFT = 16;
    private static final int CLASS_BITS = 0x0FFF0000;
    /** Variants kept at most: past that they are forgotten, and those still around are worked out again. */
    static final int MAX_VARIANTS = 1 << 15;

    // Air flags ({@link Lattice#airTexture}, for the fog's near field, FogNear): whether a block stops air along an axis (its
    // shape covers the whole block seen along it: walls, glass, panes, closed doors, slabs from above), whether no air is in
    // it, whether nothing that stops air lies between it and the sky, and whether its quarter-block shape is part of the
    // block (a way through it is as wide as that leaves open)
    static final int AIR_STOPS_X = 1;
    static final int AIR_STOPS_Y = 2;
    static final int AIR_STOPS_Z = 4;
    static final int AIR_NONE = 8;
    static final int AIR_UNDER_SKY = 16;
    static final int AIR_PARTIAL = 32;
    /** Above the air flags: how much the block heats the air (BlockHeat, 0 to 255), the texture's second channel. */
    static final int HEAT_SHIFT = 8;

    /** Looks at a block where it stands ({@link BlockDescriber}; the tests have their own). */
    interface Describer {
        /** Its shape ({@link #shape}). Throws if the block needs more of the world than is at hand. */
        long cells(BlockState state, BlockPos at);

        Look describe(BlockState state, BlockPos at);
    }

    /** A block's look but for its material class, which is the shader pack's. */
    record Look(long shape, int bits, int detail, int air) {
    }

    private final Describer describer;
    // By look: the states' own first, by the state's id, then the variants
    private long[] shape = new long[0];
    private int[] bits = new int[0];
    private int[] detail = new int[0];
    private short[] air = new short[0];
    /** Which states' own looks are worked out, and how many. */
    private boolean[] known = new boolean[0];
    private int knownStates;
    /** Each variant's state, and per state its variants by their cells. */
    private final List<BlockState> variants = new ArrayList<>();
    private final Int2ObjectOpenHashMap<Long2IntOpenHashMap> variantsOf = new Int2ObjectOpenHashMap<>();

    private long frameEnds;
    // In the section being read: a variant was worked out, and one had no time left
    private boolean variantMade;
    private boolean unfinished;

    /** The pipeline's block state to id map the material classes are read from. */
    private Object2IntMap<BlockState> classIds;
    private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

    BlockLooks(Describer describer) {
        this.describer = describer;
    }

    /** Forgets every look (the block models were baked again: the details follow the models). */
    void reset() {
        Arrays.fill(this.known, false);
        this.knownStates = 0;
        this.forgetVariants();
        LatticeDetail.reset();
    }

    private void forgetVariants() {
        this.variants.clear();
        this.variantsOf.clear();
    }

    /** How many looks there are, for the status line. */
    int count() {
        return this.knownStates + this.variants.size();
    }

    /** Starts a frame: variants are worked out until {@code ends}. */
    void beginFrame(long ends) {
        this.frameEnds = ends;
    }

    void beginSection() {
        this.variantMade = false;
        this.unfinished = false;
    }

    /** Whether the section being read has a variant there was no time for: it got its state's own look. */
    boolean unfinished() {
        return this.unfinished;
    }

    /** The look of the block at this position. */
    int of(BlockState state, int x, int y, int z) {
        int id = Math.max(Block.BLOCK_STATE_REGISTRY.getId(state), 0);
        if (id >= this.known.length) {
            // (Blocks are registered before the first world, so this is once)
            this.reset();
            this.known = new boolean[Math.max(id + 1, Block.BLOCK_STATE_REGISTRY.size())];
            this.reserve(this.known.length);
        }
        if (!this.known[id]) {
            this.known[id] = true;
            this.knownStates++;
            this.describe(id, state, this.pos.set(x, y, z));
        } else if (state.hasBlockEntity()) {
            return this.variant(id, state, this.pos.set(x, y, z));
        }
        return id;
    }

    /** 4 x 4 x 4 quarter-block cells: bit x + 4 z + 16 y for the cell at (x, y, z). */
    long shape(int look) {
        return this.shape[look];
    }

    int bits(int look) {
        return this.bits[look];
    }

    int detail(int look) {
        return this.detail[look];
    }

    /** Its air flags, and from {@link #HEAT_SHIFT} on its heat. */
    int air(int look) {
        return this.air[look] & 0xFFFF;
    }

    /** The look of a block whose block entity may shape it: the state's own, or the one for the shape it has here. */
    private int variant(int id, BlockState state, BlockPos at) {
        long cells;
        try {
            cells = this.describer.cells(state, at);
        } catch (RuntimeException | LinkageError e) {
            return id;
        }
        if (cells == this.shape[id]) {
            return id;
        }
        Long2IntOpenHashMap looks = this.variantsOf.get(id);
        int look = looks == null ? 0 : looks.get(cells);
        if (look != 0) {
            return look;
        }
        if (this.variantMade && System.nanoTime() >= this.frameEnds) {
            this.unfinished = true;
            return id;
        }
        this.variantMade = true;
        if (this.variants.size() >= MAX_VARIANTS) {
            this.forgetVariants();
        }
        look = this.known.length + this.variants.size();
        this.variants.add(state);
        this.variantsOf.computeIfAbsent(id, i -> new Long2IntOpenHashMap()).put(cells, look);
        if (look >= this.shape.length) {
            this.reserve(this.known.length + 2 * this.variants.size() + 256);
        }
        this.describe(look, state, at);
        return look;
    }

    private void reserve(int looks) {
        this.shape = Arrays.copyOf(this.shape, looks);
        this.bits = Arrays.copyOf(this.bits, looks);
        this.detail = Arrays.copyOf(this.detail, looks);
        this.air = Arrays.copyOf(this.air, looks);
    }

    private void describe(int look, BlockState state, BlockPos at) {
        Look found = this.describer.describe(state, at);
        this.shape[look] = found.shape();
        this.bits[look] = this.withClass(found.bits(), state);
        this.detail[look] = found.detail();
        this.air[look] = (short) found.air();
    }

    private int withClass(int bits, BlockState state) {
        return bits & ~CLASS_BITS | Materials.classOf(this.classIds, state) << CLASS_SHIFT & CLASS_BITS;
    }

    /**
     * Takes the material classes from a pipeline's block state to id map: Iris builds a new one with every pipeline (a
     * pack loaded or reloaded, an option changed), and the classes in it change with the pack's options. Whether a look
     * changed.
     */
    boolean reclass(Object2IntMap<BlockState> ids) {
        this.classIds = ids;
        boolean changed = false;
        for (int id = 0; id < this.known.length; id++) {
            if (this.known[id]) {
                changed |= this.reclass(id, Block.BLOCK_STATE_REGISTRY.byId(id));
            }
        }
        for (int i = 0; i < this.variants.size(); i++) {
            changed |= this.reclass(this.known.length + i, this.variants.get(i));
        }
        return changed;
    }

    private boolean reclass(int look, BlockState state) {
        int before = this.bits[look];
        this.bits[look] = this.withClass(before, state);
        return this.bits[look] != before;
    }

    /** Takes how much each block known so far heats the air anew; whether a look changed. */
    boolean reheat(ToIntFunction<BlockState> heat) {
        boolean changed = false;
        for (int look = 0; look < this.known.length + this.variants.size(); look++) {
            if (look < this.known.length && !this.known[look]) {
                continue;
            }
            BlockState state = look < this.known.length ? Block.BLOCK_STATE_REGISTRY.byId(look) : this.variants.get(look - this.known.length);
            short before = this.air[look];
            this.air[look] = (short) (before & (1 << HEAT_SHIFT) - 1 | heat.applyAsInt(state) << HEAT_SHIFT);
            changed |= this.air[look] != before;
        }
        return changed;
    }

    /** The map the classes were last taken from. */
    Object2IntMap<BlockState> classIds() {
        return this.classIds;
    }
}
