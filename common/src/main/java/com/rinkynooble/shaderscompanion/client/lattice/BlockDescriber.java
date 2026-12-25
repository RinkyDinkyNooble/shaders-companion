package com.rinkynooble.shaderscompanion.client.lattice;

import com.rinkynooble.shaderscompanion.client.light.DoorLight;
import com.rinkynooble.shaderscompanion.client.material.BlockHeat;
import com.rinkynooble.shaderscompanion.platform.ClientPlatform;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Works out a block's look ({@link BlockLooks}) from the client's world, where the block stands. Render thread. */
final class BlockDescriber implements BlockLooks.Describer {
    /** Smallest overlap of a shape box with a cell, per axis, that fills the cell (so panes and carpets keep a cell). */
    private static final double CELL_OVERLAP = 1.0 / 64.0;

    private ClientLevel level;

    /** Another world, or null for none. */
    void start(ClientLevel world) {
        this.level = world;
    }

    @Override
    public long cells(BlockState state, BlockPos at) {
        return cells(state.getShape(this.level, at, CollisionContext.empty()));
    }

    @Override
    public BlockLooks.Look describe(BlockState state, BlockPos at) {
        long cells;
        boolean collides;
        int detail;
        try {
            cells = this.cells(state, at);
            collides = !state.getCollisionShape(this.level, at, CollisionContext.empty()).isEmpty();
            detail = LatticeDetail.describe(state, this.level, at, collides);
        } catch (RuntimeException | LinkageError e) {
            // A modded block that needs more of the world than is at hand: a full block if it hides its neighbours
            cells = state.canOcclude() ? -1L : 0L;
            collides = cells != 0;
            detail = cells != 0 ? LatticeDetail.FULL | LatticeDetail.FIELD_EXACT : LatticeDetail.NONE;
        }
        int emission;
        try {
            emission = Mth.clamp(ClientPlatform.INSTANCE.lightEmission(state, this.level, at), 0, 15);
        } catch (RuntimeException | LinkageError e) {
            emission = Mth.clamp(state.getLightEmission(), 0, 15);
        }
        FluidState fluid = state.getFluidState();
        int bits = emission << BlockLooks.EMISSION_SHIFT;
        if (fluid.is(FluidTags.WATER)) {
            bits |= BlockLooks.WATER;
        } else if (fluid.is(FluidTags.LAVA)) {
            bits |= BlockLooks.LAVA;
        }
        // Doors and trapdoors hide nothing by Minecraft's rules, but one can't see through them (glass ones aside)
        if (cells != 0 && !state.canOcclude() && !DoorLight.isDoor(state)) {
            bits |= BlockLooks.SEE_THROUGH;
        }
        if (cells != 0 && !collides) {
            bits |= BlockLooks.NO_COLLISION;
        }
        return new BlockLooks.Look(cells, bits, detail, air(state, cells, collides) | BlockHeat.of(state) << BlockLooks.HEAT_SHIFT);
    }

    /** A block's air flags from its shape's cells: what it stops, whether any air is in it. */
    private static int air(BlockState state, long shape, boolean collides) {
        if (!state.getFluidState().isEmpty() && shape == 0L) {
            return BlockLooks.AIR_STOPS_X | BlockLooks.AIR_STOPS_Y | BlockLooks.AIR_STOPS_Z | BlockLooks.AIR_NONE;
        }
        if (shape == 0L || !collides && !DoorLight.isDoor(state) || state.is(BlockTags.LEAVES)) {
            return 0;
        }
        int flags = shape == -1L ? BlockLooks.AIR_NONE : BlockLooks.AIR_PARTIAL;
        // Seen along y: the four layers of 16 cells over each other; along x and z: each row of 4 cells in x (or z) has one filled
        long down = shape | shape >>> 16 | shape >>> 32 | shape >>> 48;
        if ((down & 0xFFFFL) == 0xFFFFL) {
            flags |= BlockLooks.AIR_STOPS_Y;
        }
        long alongX = (shape | shape >>> 1 | shape >>> 2 | shape >>> 3) & 0x1111111111111111L;
        if (alongX == 0x1111111111111111L) {
            flags |= BlockLooks.AIR_STOPS_X;
        }
        long alongZ = (shape | shape >>> 4 | shape >>> 8 | shape >>> 12) & 0x000F000F000F000FL;
        if (alongZ == 0x000F000F000F000FL) {
            flags |= BlockLooks.AIR_STOPS_Z;
        }
        return flags;
    }

    /** A shape as {@link BlockLooks#shape} gives it. */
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
