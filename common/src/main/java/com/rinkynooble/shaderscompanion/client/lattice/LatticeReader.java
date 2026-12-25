package com.rinkynooble.shaderscompanion.client.lattice;

import com.rinkynooble.shaderscompanion.client.light.DoorLight;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.lighting.LayerLightEventListener;
import org.lwjgl.system.MemoryUtil;

/**
 * Reads one 16-block section of the client's world into the texels of the lattice's four textures, x fastest, then y,
 * then z. Render thread.
 */
final class LatticeReader {
    private static final long HASH = 0x9E3779B97F4A7C15L;
    private static final long SHAPE_HASH = 0xC2B2AE3D27D4EB4FL;
    private static final long PRIME = 0x100000001B3L;

    final IntBuffer cells = MemoryUtil.memAllocInt(8192);
    final IntBuffer shapes = MemoryUtil.memAllocInt(8192);
    final IntBuffer details = MemoryUtil.memAllocInt(4096);
    /** Per block its air flags and its heat ({@link BlockLooks#air}). */
    final ByteBuffer air = MemoryUtil.memAlloc(8192);

    private final BlockLooks looks;
    private final BlockColours colours;
    private final OpenSky openSky;
    private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
    private final int[] columnSky = new int[256];
    /** A section and the blocks around it (18 x 18 x 18, x fastest): whether each has a fine detail, then near one. */
    private final boolean[] fineAround = new boolean[18 * 18 * 18];
    private final LevelChunkSection[] around = new LevelChunkSection[27];
    private boolean fine;
    private boolean hot;

    LatticeReader(BlockLooks looks, BlockColours colours, OpenSky openSky) {
        this.looks = looks;
        this.colours = colours;
        this.openSky = openSky;
    }

    /** Whether the section read last has a block with a fine detail ({@link LatticeDetail#fine}). */
    boolean fine() {
        return this.fine;
    }

    /** Whether the section read last has a block that heats the air. */
    boolean hot() {
        return this.hot;
    }

    /** Whether a block's colour was missing in the section read last. */
    boolean colourless() {
        return this.colours.incomplete();
    }

    /** Whether the section read last has shapes there was no time to work out ({@link BlockLooks#unfinished}). */
    boolean unfinished() {
        return this.looks.unfinished();
    }

    /** Fills the buffers with a section; {@code tag} is the valid bit and the window's parity of its texels. */
    void read(ClientLevel level, int sectionX, int sectionY, int sectionZ, int tag) {
        this.fine = false;
        this.hot = false;
        this.looks.beginSection();
        this.colours.beginSection(level, sectionX, sectionY, sectionZ);
        LevelChunk chunk = level.getChunkSource().getChunk(sectionX, sectionZ, false);
        int index = level.getSectionIndexFromSectionY(sectionY);
        if (chunk == null || index < 0) {
            // Not loaded, or below the world: unknown
            this.fill(0, 0, 0);
            return;
        }
        if (index >= level.getSectionsCount()) {
            // Above the world: open air
            this.fill(tag | (level.dimensionType().hasSkyLight() ? 15 << 4 : 0), tag, BlockLooks.AIR_UNDER_SKY);
            return;
        }
        LevelChunkSection section = chunk.getSection(index);
        SectionPos sectionPos = SectionPos.of(sectionX, sectionY, sectionZ);
        LayerLightEventListener skyListener = level.getLightEngine().getLayerListener(LightLayer.SKY);
        DataLayer blockLight = level.getLightEngine().getLayerListener(LightLayer.BLOCK).getDataLayerData(sectionPos);
        DataLayer skyLight = skyListener.getDataLayerData(sectionPos);
        if (skyLight == null) {
            // No sky light data stored here: every column holds the light it gets from above
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    this.columnSky[x + 16 * z] = skyListener.getLightValue(this.pos.set(sectionX * 16 + x, sectionY * 16 + 15, sectionZ * 16 + z));
                }
            }
        }
        // Closed doors keep light out (DoorLight): the light engine's data still holds what came through them
        boolean doors = DoorLight.hasSection(SectionPos.asLong(sectionX, sectionY, sectionZ));
        boolean onlyAir = section.hasOnlyAir();
        int[] skyHeights = this.openSky.heights(level, chunk, sectionX, sectionZ);
        BlockState lastState = null;
        boolean lastVaries = false;
        int look = -1;
        int colour = 0;
        int i = 0;
        for (int z = 0; z < 16; z++) {
            for (int y = 0; y < 16; y++) {
                for (int x = 0; x < 16; x++, i++) {
                    int blockX = sectionX * 16 + x;
                    int blockY = sectionY * 16 + y;
                    int blockZ = sectionZ * 16 + z;
                    long shape = 0;
                    int bits = 0;
                    int detail = LatticeDetail.NONE;
                    int flags = blockY >= skyHeights[x + 16 * z] ? BlockLooks.AIR_UNDER_SKY : 0;
                    if (!onlyAir) {
                        BlockState state = section.getBlockState(x, y, z);
                        if (state != lastState) {
                            lastState = state;
                            lastVaries = state.hasBlockEntity();
                            look = this.looks.of(state, blockX, blockY, blockZ);
                            colour = this.colours.of(state);
                        } else if (lastVaries) {
                            look = this.looks.of(state, blockX, blockY, blockZ);
                        }
                        shape = this.looks.shape(look);
                        bits = this.looks.bits(look);
                        detail = this.looks.detail(look);
                        flags |= this.looks.air(look);
                    }
                    int block = blockLight == null ? 0 : blockLight.get(x, y, z);
                    int sky = skyLight == null ? this.columnSky[x + 16 * z] : skyLight.get(x, y, z);
                    if (doors) {
                        long at = BlockPos.asLong(blockX, blockY, blockZ);
                        block = DoorLight.light(LightLayer.BLOCK, at, block);
                        sky = DoorLight.light(LightLayer.SKY, at, sky);
                    }
                    this.cells.put(2 * i, tag | block | sky << 4 | bits);
                    this.cells.put(2 * i + 1, colour);
                    this.shapes.put(2 * i, (int) shape);
                    this.shapes.put(2 * i + 1, (int) (shape >>> 32));
                    this.details.put(i, tag | detail);
                    this.air.put(2 * i, (byte) flags);
                    this.air.put(2 * i + 1, (byte) (flags >> BlockLooks.HEAT_SHIFT));
                    this.hot |= flags >> BlockLooks.HEAT_SHIFT != 0;
                }
            }
        }
        if (!onlyAir) {
            this.markNearFine(level, sectionX, sectionY, sectionZ);
        }
    }

    /** Every block the same, with no shape and no colour. */
    private void fill(int cell, int detail, int flags) {
        for (int i = 0; i < 4096; i++) {
            this.cells.put(2 * i, cell);
            this.cells.put(2 * i + 1, 0);
            this.shapes.put(2 * i, 0);
            this.shapes.put(2 * i + 1, 0);
            this.details.put(i, detail);
            this.air.put(2 * i, (byte) flags);
            this.air.put(2 * i + 1, (byte) 0);
        }
    }

    /**
     * Sets {@link LatticeDetail#NEAR_FINE} on the section's blocks that have a fine detail in or next to them, reading the
     * blocks around the section from the world (unloaded ones count as not fine), except in neighbours the lattice holds
     * as they are without a fine detail.
     */
    private void markNearFine(ClientLevel level, int sectionX, int sectionY, int sectionZ) {
        boolean any = false;
        for (int z = 0; z < 16; z++) {
            for (int y = 0; y < 16; y++) {
                for (int x = 0; x < 16; x++) {
                    boolean here = LatticeDetail.fine(this.details.get((z * 16 + y) * 16 + x));
                    this.fineAround[((z + 1) * 18 + y + 1) * 18 + x + 1] = here;
                    any |= here;
                }
            }
        }
        this.fine = any;
        for (int dy = -1; dy <= 1; dy++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    int nx = sectionX + dx;
                    int ny = sectionY + dy;
                    int nz = sectionZ + dz;
                    boolean knownPlain = (dx | dy | dz) != 0 && Lattice.holdsPlain(nx, ny, nz);
                    LevelChunk chunk = knownPlain ? null : level.getChunkSource().getChunk(nx, nz, false);
                    int index = level.getSectionIndexFromSectionY(ny);
                    this.around[(dy + 1) * 9 + (dz + 1) * 3 + dx + 1] = chunk == null || index < 0 || index >= level.getSectionsCount()
                            ? null : chunk.getSection(index);
                }
            }
        }
        for (int z = -1; z <= 16; z++) {
            for (int y = -1; y <= 16; y++) {
                boolean edge = z < 0 || z > 15 || y < 0 || y > 15;
                for (int x = -1; x <= 16; x += edge ? 1 : 17) {
                    LevelChunkSection section = this.around[((y >> 4) + 1) * 9 + ((z >> 4) + 1) * 3 + (x >> 4) + 1];
                    boolean there = false;
                    if (section != null && !section.hasOnlyAir()) {
                        BlockState state = section.getBlockState(x & 15, y & 15, z & 15);
                        there = !state.isAir()
                                && LatticeDetail.fine(this.looks.detail(this.looks.of(state, sectionX * 16 + x, sectionY * 16 + y, sectionZ * 16 + z)));
                    }
                    this.fineAround[((z + 1) * 18 + y + 1) * 18 + x + 1] = there;
                    any |= there;
                }
            }
        }
        if (!any) {
            return;
        }
        // Grown by one block along each axis in turn
        for (int axis = 0; axis < 3; axis++) {
            int step = axis == 0 ? 1 : axis == 1 ? 18 : 18 * 18;
            boolean[] from = this.fineAround.clone();
            for (int i = 0; i < from.length; i++) {
                int c = axis == 0 ? i % 18 : axis == 1 ? i / 18 % 18 : i / (18 * 18);
                this.fineAround[i] = from[i] || (c > 0 && from[i - step]) || (c < 17 && from[i + step]);
            }
        }
        for (int z = 0; z < 16; z++) {
            for (int y = 0; y < 16; y++) {
                for (int x = 0; x < 16; x++) {
                    if (this.fineAround[((z + 1) * 18 + y + 1) * 18 + x + 1]) {
                        int i = (z * 16 + y) * 16 + x;
                        this.details.put(i, this.details.get(i) | LatticeDetail.NEAR_FINE);
                    }
                }
            }
        }
    }

    /** Everything but the colours. */
    long hash() {
        long h = HASH;
        for (int i = 0; i < 4096; i++) {
            h = (h ^ this.cells.get(2 * i)) * PRIME;
        }
        for (int i = 0; i < 8192; i++) {
            h = (h ^ this.shapes.get(i)) * PRIME;
        }
        for (int i = 0; i < 4096; i++) {
            h = (h ^ this.details.get(i)) * PRIME;
            h = (h ^ this.air.getShort(2 * i)) * PRIME;
        }
        return h;
    }

    /** The blocks' colours, apart: they come late and change nothing for the fog's near field. */
    long colourHash() {
        long h = HASH;
        for (int i = 0; i < 4096; i++) {
            h = (h ^ this.cells.get(2 * i + 1)) * PRIME;
        }
        return h;
    }

    /** Shapes and the plant and see-through flags: what the openness field reads. */
    long shapeHash() {
        long h = SHAPE_HASH;
        for (int i = 0; i < 4096; i++) {
            h = (h ^ (this.cells.get(2 * i) & (BlockLooks.SEE_THROUGH | BlockLooks.NO_COLLISION))) * PRIME;
            h = (h ^ this.shapes.get(2 * i)) * PRIME;
            h = (h ^ this.shapes.get(2 * i + 1)) * PRIME;
        }
        return h;
    }
}
