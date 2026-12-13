package com.rinkynooble.shaderscompanion.client.far;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.rinkynooble.shaderscompanion.far.CapturedSection;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderOwner;
import net.minecraft.core.IdMapper;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** A far store in a folder, the sections to fill it with, and a clock the test moves. */
final class TestStore {
    static final long SECOND = 1_000_000_000L;
    static final int MIN_Y = -64;
    static final int MAX_Y = 320;
    static final int SECTIONS = (MAX_Y - MIN_Y) / 16;
    private static final Holder<Biome> PLAINS = Holder.Reference.createStandAlone(new HolderOwner<>() {
    }, Biomes.PLAINS);
    /** The biomes of its sections, as a level has them. */
    static final IdMapper<Holder<Biome>> BIOMES = new IdMapper<>();

    static {
        BIOMES.add(PLAINS);
    }

    final Path folder;
    /** What the store would say in the chat. */
    final List<String> chat = new ArrayList<>();
    FarNodes nodes;
    long now = System.nanoTime();
    /** The world's game time. */
    long worldTime = 5000;

    TestStore(Path folder) {
        this.folder = folder;
        open();
    }

    void open() {
        nodes = new FarNodes(1, new FarNodes.Place("test", "test", MIN_Y, MAX_Y, true, folder, () -> worldTime), 64, new FarBlockFilter(List.of()), chat::add);
    }

    void reopen() {
        nodes.close();
        open();
    }

    /** Runs what is due after this many more seconds, a second at a time. */
    void pass(int seconds) {
        for (int i = 0; i < seconds; i++) {
            now += SECOND;
            nodes.runDueRebuilds(now, Long.MAX_VALUE);
            nodes.trim(now);
            nodes.writeWhenDue(now);
        }
    }

    void ingest(CapturedSection... sections) {
        for (CapturedSection section : sections) {
            nodes.ingest(section, now);
        }
    }

    /** A section of one block, with a few others strewn in (none: sunlit air), sky light above it or not. */
    static CapturedSection section(int x, int y, int z, Block block, long seed) {
        return section(x, y, z, block, seed, false);
    }

    static CapturedSection section(int x, int y, int z, Block block, long seed, boolean live) {
        Object[] biomes = new Object[64];
        Arrays.fill(biomes, PLAINS);
        if (block == null) {
            return new CapturedSection(1, x, y, z, null, null, null, biomes, null, null, null, 15, live);
        }
        BlockState[] palette = {block.defaultBlockState(), Blocks.AIR.defaultBlockState(), Blocks.OAK_PLANKS.defaultBlockState()};
        short[] indices = new short[4096];
        Random random = new Random(seed);
        for (int i = 0; i < 100; i++) {
            indices[random.nextInt(4096)] = (short) (1 + random.nextInt(2));
        }
        return new CapturedSection(1, x, y, z, null, palette, indices, biomes, null, null, null, 0, live);
    }

    /** The state stored at a block position at a level, or null when none is. */
    BlockState at(int level, int x, int y, int z) {
        int size = Node.SIZE << level;
        Node node = nodes.read(level, Math.floorDiv(x, size), Math.floorDiv(y, size), Math.floorDiv(z, size));
        return node == null ? null : nodes.states.state(node.state(Node.index(Math.floorMod(x, size) >> level, Math.floorMod(y, size) >> level, Math.floorMod(z, size) >> level)));
    }

    /** Whether a section's content is stored as it was captured, as far as its hash says. */
    void assertStored(CapturedSection... sections) {
        long before = nodes.sessionUnchanged;
        ingest(sections);
        assertEquals(sections.length, nodes.sessionUnchanged - before, "sections stored as they are");
    }

    /** The lines of states.txt. */
    List<String> stateLines() throws IOException {
        return Files.readAllLines(folder.resolve("states.txt"));
    }
}
