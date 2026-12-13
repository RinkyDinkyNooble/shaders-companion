package com.rinkynooble.shaderscompanion.client.far;

import com.rinkynooble.shaderscompanion.compat.Nbt;
import com.rinkynooble.shaderscompanion.far.CapturedSection;
import com.rinkynooble.shaderscompanion.far.ChunkSource;
import com.rinkynooble.shaderscompanion.far.ColumnWire;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentSkipListMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

/** Saved chunks of one section each, and what goes wrong with some of them. */
public class TestWorld implements ChunkSource {
    record Chunk(Block block, int written) {
    }

    final Map<Long, Chunk> chunks = new ConcurrentSkipListMap<>();
    Status status = Status.COMPLETE;

    public void save(int x, int z, Block block, int written) {
        chunks.put(Node.columnKey(x, z), new Chunk(block, written));
    }

    @Override
    public ResourceKey<Level> dimension() {
        return Level.OVERWORLD;
    }

    @Override
    public byte[] pack(List<CapturedSection> sections, boolean hide) {
        return ColumnWire.encode(sections, TestStore.MIN_Y >> 4, TestStore.SECTIONS, TestStore.BIOMES, hide);
    }

    @Override
    public LongOpenHashSet regions() {
        LongOpenHashSet regions = new LongOpenHashSet();
        chunks.keySet().forEach(chunk -> regions.add(Node.columnKey((int) (long) chunk >> 5, (int) (chunk >> 32) >> 5)));
        return regions;
    }

    @Override
    public void stamps(int centerX, int centerZ, int radius, StampSink sink) {
        chunks.forEach((pos, chunk) -> {
            if (Math.abs(ChunkPos.getX(pos) - centerX) <= radius && Math.abs(ChunkPos.getZ(pos) - centerZ) <= radius) {
                sink.accept(pos, chunk.written);
            }
        });
    }

    @Override
    public CompletableFuture<Optional<CompoundTag>> read(long chunk) {
        if (!chunks.containsKey(chunk)) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
        CompoundTag tag = new CompoundTag();
        tag.putString("pos", Long.toString(chunk));
        return CompletableFuture.completedFuture(Optional.of(tag));
    }

    private Chunk saved(CompoundTag tag) {
        return chunks.get(Long.parseLong(Nbt.text(tag, "pos")));
    }

    @Override
    public CompoundTag upgraded(CompoundTag tag) {
        if (saved(tag).block == Blocks.BEDROCK) {
            throw new IllegalStateException("a data fixer that fails");
        }
        return tag;
    }

    @Override
    public Status check(CompoundTag tag) {
        return status;
    }

    @Override
    public boolean unlit() {
        return status == Status.NOT_LIT;
    }

    @Override
    public List<CapturedSection> decode(CompoundTag chunk, int chunkX, int chunkZ, int generation, int[] errors) {
        Block block = saved(chunk).block;
        CapturedSection section = TestStore.section(chunkX, 2, chunkZ, block, 1);
        if (block == Blocks.BARRIER) {
            section.indices[4000] = 99;
        }
        return List.of(section, TestStore.section(chunkX, 3, chunkZ, null, 0));
    }
}
