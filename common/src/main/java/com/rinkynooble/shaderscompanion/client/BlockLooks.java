package com.rinkynooble.shaderscompanion.client;

import com.rinkynooble.shaderscompanion.platform.ClientPlatform;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * What the lattice keeps of a block, worked out once: its shape in cells, its bits (light emission, flags, material
 * class), its fine detail ({@link LatticeDetail}) and its air flags. A look is a number for all four: the block state's
 * id, as a block looks the same wherever it stands. Only a block with a block entity may not (a modded cable's arms are
 * where its block entity is connected), so those are looked at wherever they stand, and each other shape a state turns up
 * with is a look of its own. Render thread.
 */
final class BlockLooks {
    // Cell bits (API.md, "lattice_cells")
    private static final int WATER = 1 << 12;
    private static final int LAVA = 1 << 13;
    static final int SEE_THROUGH = 1 << 14;
    static final int NO_COLLISION = 1 << 15;
    private static final int CLASS_SHIFT = 16;
    private static final int CLASS_BITS = 0x0FFF0000;
    private static final int STATE_BITS = 0x0FFFFF00;
    /** Smallest overlap of a shape box with a cell, per axis, that fills the cell (so panes and carpets keep a cell). */
    private static final double CELL_OVERLAP = 1.0 / 64.0;
    /** Looks beyond one per state at most: past that, a state's further shapes are taken for its first. */
    private static final int MAX_VARIANTS = 8192;

    // Air flags ({@link Lattice#airTexture}, for the fog's near field, FogNear): whether a block stops air along an axis (its
    // shape covers the whole block seen along it: walls, glass, panes, closed doors, slabs from above), whether no air is in
    // it, whether nothing that stops air lies between it and the sky, and whether its quarter-block shape is part of the
    // block (a way through it is as wide as that leaves open)
    private static final int AIR_STOPS_X = 1;
    static final int AIR_STOPS_Y = 2;
    private static final int AIR_STOPS_Z = 4;
    private static final int AIR_NONE = 8;
    static final int AIR_UNDER_SKY = 16;
    private static final int AIR_PARTIAL = 32;

    private long[] shape = new long[0];
    private int[] bits = new int[0];
    private int[] detail = new int[0];
    private byte[] air = new byte[0];
    private boolean[] known = new boolean[0];
    /** The looks beyond the states' own: each one's state, and per state its looks by their cells. */
    private final List<BlockState> variants = new ArrayList<>();
    private final Int2ObjectOpenHashMap<Long2IntOpenHashMap> variantsOf = new Int2ObjectOpenHashMap<>();
    /** The states' own looks come first. */
    private int states;
    private int count;

    private ClientLevel level;
    /** The pipeline's block state to id map the material classes are read from. */
    private Object2IntMap<BlockState> classIds;
    private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

    void start(ClientLevel world) {
        this.level = world;
    }

    /** Forgets every look (the block models were baked again: the details follow the models). */
    void reset() {
        Arrays.fill(this.known, false);
        this.variants.clear();
        this.variantsOf.clear();
        this.count = 0;
        LatticeDetail.reset();
    }

    /** How many looks there are, for the status line. */
    int count() {
        return this.count;
    }

    /** The look of the block at this position. */
    int of(BlockState state, int x, int y, int z) {
        int id = Math.max(Block.BLOCK_STATE_REGISTRY.getId(state), 0);
        if (id >= this.states) {
            // (Blocks are registered before the first world, so this is once)
            this.reset();
            this.states = Math.max(id + 1, Block.BLOCK_STATE_REGISTRY.size());
            this.reserve(this.states);
        }
        if (!this.known[id]) {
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

    int air(int look) {
        return this.air[look];
    }

    /** The look of a block whose block entity may shape it: the state's own, or the one for the shape it has here. */
    private int variant(int id, BlockState state, BlockPos at) {
        long cells;
        try {
            cells = cells(state.getShape(this.level, at, CollisionContext.empty()));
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
        if (this.variants.size() >= MAX_VARIANTS) {
            return id;
        }
        if (looks == null) {
            looks = new Long2IntOpenHashMap();
            this.variantsOf.put(id, looks);
        }
        look = this.states + this.variants.size();
        this.variants.add(state);
        looks.put(cells, look);
        if (look >= this.known.length) {
            this.reserve(Math.max(look + 1, this.known.length + 256));
        }
        this.describe(look, state, at);
        return look;
    }

    private void reserve(int length) {
        this.shape = Arrays.copyOf(this.shape, length);
        this.bits = Arrays.copyOf(this.bits, length);
        this.detail = Arrays.copyOf(this.detail, length);
        this.air = Arrays.copyOf(this.air, length);
        this.known = Arrays.copyOf(this.known, length);
    }

    private void describe(int look, BlockState state, BlockPos at) {
        this.known[look] = true;
        this.count++;
        long cells;
        boolean collides;
        int fine;
        try {
            cells = cells(state.getShape(this.level, at, CollisionContext.empty()));
            collides = !state.getCollisionShape(this.level, at, CollisionContext.empty()).isEmpty();
            fine = LatticeDetail.describe(state, this.level, at, collides);
        } catch (RuntimeException | LinkageError e) {
            // A modded block that needs more of the world than is at hand: a full block if it hides its neighbours
            cells = state.canOcclude() ? -1L : 0L;
            collides = cells != 0;
            fine = cells != 0 ? LatticeDetail.FULL | LatticeDetail.FIELD_EXACT : LatticeDetail.NONE;
        }
        int emission;
        try {
            emission = Mth.clamp(ClientPlatform.INSTANCE.lightEmission(state, this.level, at), 0, 15);
        } catch (RuntimeException | LinkageError e) {
            emission = Mth.clamp(state.getLightEmission(), 0, 15);
        }
        FluidState fluid = state.getFluidState();
        int flags = emission << 8;
        if (fluid.is(FluidTags.WATER)) {
            flags |= WATER;
        } else if (fluid.is(FluidTags.LAVA)) {
            flags |= LAVA;
        }
        // Doors and trapdoors hide nothing by Minecraft's rules, but one can't see through them (glass ones aside)
        if (cells != 0 && !state.canOcclude() && !DoorLight.isDoor(state)) {
            flags |= SEE_THROUGH;
        }
        if (cells != 0 && !collides) {
            flags |= NO_COLLISION;
        }
        flags |= Materials.classOf(this.classIds, state) << CLASS_SHIFT;
        this.shape[look] = cells;
        this.bits[look] = flags & STATE_BITS;
        this.detail[look] = fine;
        this.air[look] = airOf(state, cells, collides);
    }

    /**
     * Takes the material classes from a pipeline's block state to id map: Iris builds a new one with every pipeline (a
     * pack loaded or reloaded, an option changed), and the classes in it change with the pack's options. Whether a look
     * changed.
     */
    boolean reclass(Object2IntMap<BlockState> ids) {
        this.classIds = ids;
        boolean changed = false;
        for (int look = 0; look < this.known.length; look++) {
            if (!this.known[look]) {
                continue;
            }
            BlockState state = look < this.states ? Block.BLOCK_STATE_REGISTRY.byId(look) : this.variants.get(look - this.states);
            int now = (this.bits[look] & ~CLASS_BITS) | (state == null ? 0 : Materials.classOf(ids, state) << CLASS_SHIFT);
            changed |= now != this.bits[look];
            this.bits[look] = now;
        }
        return changed;
    }

    /** The map the classes were last taken from. */
    Object2IntMap<BlockState> classIds() {
        return this.classIds;
    }

    /** The air flags of a block state from its shape's cells: what it stops, whether any air is in it. */
    private static byte airOf(BlockState state, long shape, boolean collides) {
        if (!state.getFluidState().isEmpty() && shape == 0L) {
            return (byte) (AIR_STOPS_X | AIR_STOPS_Y | AIR_STOPS_Z | AIR_NONE);
        }
        if (shape == 0L || !collides && !DoorLight.isDoor(state) || state.is(BlockTags.LEAVES)) {
            return 0;
        }
        int flags = shape == -1L ? AIR_NONE : AIR_PARTIAL;
        // Seen along y: the four layers of 16 cells over each other; along x and z: each row of 4 cells in x (or z) has one filled
        long down = shape | shape >>> 16 | shape >>> 32 | shape >>> 48;
        if ((down & 0xFFFFL) == 0xFFFFL) {
            flags |= AIR_STOPS_Y;
        }
        long alongX = (shape | shape >>> 1 | shape >>> 2 | shape >>> 3) & 0x1111111111111111L;
        if (alongX == 0x1111111111111111L) {
            flags |= AIR_STOPS_X;
        }
        long alongZ = (shape | shape >>> 4 | shape >>> 8 | shape >>> 12) & 0x000F000F000F000FL;
        if (alongZ == 0x000F000F000F000FL) {
            flags |= AIR_STOPS_Z;
        }
        return (byte) flags;
    }

    /** A shape as {@link #shape} gives it. */
    private static long cells(VoxelShape shape) {
        if (shape.isEmpty()) {
            return 0L;
        }
        long[] cells = {0L};
        shape.forAllBoxes((minX, minY, minZ, maxX, maxY, maxZ) -> {
            for (int y = 0; y < 4; y++) {
                if (!overlaps(minY, maxY, y)) {
                    continue;
                }
                for (int z = 0; z < 4; z++) {
                    if (!overlaps(minZ, maxZ, z)) {
                        continue;
                    }
                    for (int x = 0; x < 4; x++) {
                        if (overlaps(minX, maxX, x)) {
                            cells[0] |= 1L << (x + 4 * z + 16 * y);
                        }
                    }
                }
            }
        });
        return cells[0];
    }

    private static boolean overlaps(double min, double max, int cell) {
        return Math.min(max, (cell + 1) * 0.25) - Math.max(min, cell * 0.25) > CELL_OVERLAP;
    }
}
