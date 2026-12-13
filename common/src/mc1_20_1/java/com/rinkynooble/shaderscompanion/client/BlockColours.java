package com.rinkynooble.shaderscompanion.client;

import com.rinkynooble.shaderscompanion.client.far.StateColors;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import java.util.Arrays;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.BiomeColors;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The lattice's block colours (API.md, "Block colours"), by block state: worked out the first time a state is asked for,
 * as far as the frame has time, the rest over the next frames. Grass, leaves and water take their biome's colour at the
 * middle of the section being read. Render thread.
 */
final class BlockColours {
    private static final byte UNKNOWN = 0;
    /** Seen, and to be worked out when a frame has time. */
    private static final byte WAITING = 1;
    private static final byte KNOWN = 2;
    /** Worked out but for the biome's part, which is added per section. */
    private static final byte TINTED = 3;

    private int[] colour = new int[0];
    private byte[] kind = new byte[0];
    /** Per tinted state: the section its colour was last made for. */
    private int[] madeFor = new int[0];
    /** The faces (StateColors.faces) and their tint kinds, seventh, of the states whose colour is the biome's. */
    private final Int2ObjectOpenHashMap<int[]> tintedFaces = new Int2ObjectOpenHashMap<>();
    private final IntArrayList waiting = new IntArrayList();
    private final int[] faces = new int[6];
    private long frameEnds;

    // The section being read: its number, its biome's grass, foliage and water colours (once asked for)
    private ClientLevel level;
    private final BlockPos.MutableBlockPos middle = new BlockPos.MutableBlockPos();
    private int section;
    private int tintsMadeFor;
    private final int[] tints = new int[3];
    private boolean incomplete;

    private long worked;
    private long nanos;

    /** Forgets every colour (the block models were baked again). */
    void reset() {
        Arrays.fill(this.kind, UNKNOWN);
        this.tintedFaces.clear();
        this.waiting.clear();
    }

    void forgetLevel() {
        this.level = null;
    }

    /** Counts anew for {@link #describe}. */
    void count() {
        this.worked = 0;
        this.nanos = 0;
    }

    /**
     * Starts a frame: new colours are worked out until {@code ends}, and waiting ones now, until {@code until}. True when
     * the last waiting one is done: the sections that lack one can be read again.
     */
    boolean beginFrame(long until, long ends) {
        this.frameEnds = ends;
        if (this.waiting.isEmpty()) {
            return false;
        }
        do {
            int id = this.waiting.popInt();
            BlockState state = Block.BLOCK_STATE_REGISTRY.byId(id);
            if (state != null) {
                this.workOut(id, state);
            }
        } while (!this.waiting.isEmpty() && System.nanoTime() < until);
        return this.waiting.isEmpty();
    }

    void beginSection(ClientLevel level, int sectionX, int sectionY, int sectionZ) {
        this.level = level;
        this.section++;
        this.middle.set(sectionX * 16 + 8, sectionY * 16 + 8, sectionZ * 16 + 8);
        this.incomplete = false;
    }

    /** Whether the section being read has a block whose colour isn't worked out yet. */
    boolean incomplete() {
        return this.incomplete;
    }

    /** A block state's colour in the section being read, 0 for air and while it isn't worked out. */
    int of(BlockState state) {
        if (state.isAir()) {
            return 0;
        }
        int id = Math.max(Block.BLOCK_STATE_REGISTRY.getId(state), 0);
        if (id >= this.kind.length) {
            int length = Math.max(id + 1, Block.BLOCK_STATE_REGISTRY.size());
            this.colour = Arrays.copyOf(this.colour, length);
            this.kind = Arrays.copyOf(this.kind, length);
            this.madeFor = Arrays.copyOf(this.madeFor, length);
        }
        if (this.kind[id] == UNKNOWN) {
            if (System.nanoTime() < this.frameEnds) {
                this.workOut(id, state);
            } else {
                this.kind[id] = WAITING;
                this.waiting.add(id);
            }
        }
        if (this.kind[id] == WAITING) {
            this.incomplete = true;
            return 0;
        }
        if (this.kind[id] == TINTED && this.madeFor[id] != this.section) {
            if (this.tintsMadeFor != this.section) {
                this.tintsMadeFor = this.section;
                this.tints[0] = this.level.getBlockTint(this.middle, BiomeColors.GRASS_COLOR_RESOLVER);
                this.tints[1] = this.level.getBlockTint(this.middle, BiomeColors.FOLIAGE_COLOR_RESOLVER);
                this.tints[2] = this.level.getBlockTint(this.middle, BiomeColors.WATER_COLOR_RESOLVER);
            }
            int[] known = this.tintedFaces.get(id);
            this.colour[id] = StateColors.blockColour(known, known[6], this.tints);
            this.madeFor[id] = this.section;
        }
        return this.colour[id];
    }

    /** The fluid table was made again: the liquids' colours once more. Whether one changed. */
    boolean liquidsAgain() {
        boolean changed = false;
        for (int id = 0; id < this.kind.length; id++) {
            if (this.kind[id] != KNOWN && this.kind[id] != TINTED) {
                continue;
            }
            BlockState state = Block.BLOCK_STATE_REGISTRY.byId(id);
            if (state != null && state.getBlock() instanceof LiquidBlock) {
                int before = this.colour[id];
                this.workOut(id, state);
                changed |= this.kind[id] == KNOWN && this.colour[id] != before;
            }
        }
        return changed;
    }

    private void workOut(int id, BlockState state) {
        this.kind[id] = KNOWN;
        this.colour[id] = 0;
        if (state.is(Blocks.BARRIER)) {
            // Nobody sees it, and its particle sprite is the item's red sign
            return;
        }
        long start = System.nanoTime();
        int kinds = 0;
        try {
            kinds = StateColors.faces(Minecraft.getInstance(), state, this.faces, 0);
        } catch (RuntimeException | LinkageError e) {
            // A model or tint provider that needs more than is at hand: grey
            Arrays.fill(this.faces, state.canOcclude() ? 0xFF808080 : 0x55808080);
        }
        if (kinds == 0) {
            this.colour[id] = StateColors.blockColour(this.faces, 0, this.tints);
        } else {
            int[] known = Arrays.copyOf(this.faces, 7);
            known[6] = kinds;
            this.tintedFaces.put(id, known);
            this.kind[id] = TINTED;
            this.madeFor[id] = 0;
        }
        this.worked++;
        this.nanos += System.nanoTime() - start;
    }

    /** For the log: the colours worked out since {@link #count}, and the milliseconds that took. */
    String describe() {
        return String.format("%.1f ms of it for the colours of %d", this.nanos / 1.0e6, this.worked);
    }
}
