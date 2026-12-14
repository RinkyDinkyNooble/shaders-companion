package com.rinkynooble.shaderscompanion.client.light;

import com.rinkynooble.shaderscompanion.client.game.ClientCalls;
import com.rinkynooble.shaderscompanion.client.game.LightCalls;
import com.rinkynooble.shaderscompanion.client.pack.Feature;
import com.rinkynooble.shaderscompanion.client.pack.PackOptions;
import com.rinkynooble.shaderscompanion.compat.ChunkCoords;
import com.rinkynooble.shaderscompanion.platform.ClientPlatform;
import it.unimi.dsi.fastutil.longs.Long2ByteMap;
import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

/**
 * Closed doors and trapdoors keep the light out of the rooms they close. Minecraft's light engine lets light through them,
 * as through every block that isn't a full one (vanilla looks the same), so a closed room with a door is lit from outside:
 * by the sky in the day, by a lamp outside the door at night. While the light leak fix is on ({@link LightLeaks}) and the
 * shader pack's {@link #OPTION} is on (off by default: the room's light changes at once when a door opens or closes), the
 * client works out near each closed door the light as it would be with the door solid, and chunk meshes
 * ({@code LightDataAccessMixin}), entities, block entities and the shader pack's eye brightness ({@code LightEngineMixin})
 * take that light. The server's light, and so mob spawning, is untouched.
 * <p>
 * How: {@link DoorFlood}, a chunk at a time. A change of light or blocks can change the corrected light of its own chunk and
 * the eight around it; those are worked out again once the light has settled, a few milliseconds' worth a tick, and shown
 * together. Only cells that end up darker are kept.
 */
public final class DoorLight {
    /** Told of a section whose light changed, by its section coordinates. */
    @FunctionalInterface
    public interface Listener {
        void sectionChanged(int x, int y, int z);
    }

    /** Time a tick spent on working chunks out (at least one a tick). */
    private static final long BUDGET_NANOS = 2_000_000L;

    /** A chunk's corrected light: packed block position -> sky << 4 | block (only cells darker than the engine's), and the sections with such cells. */
    private record ChunkLight(Long2ByteOpenHashMap cells, LongOpenHashSet sections) {
        static final ChunkLight NONE = new ChunkLight(new Long2ByteOpenHashMap(), new LongOpenHashSet());

        ChunkLight {
            cells.defaultReturnValue((byte) -1);
        }
    }

    /** The chunks with corrected light, by packed chunk position: a new map whenever one changes. Read anywhere. */
    private static volatile Long2ObjectOpenHashMap<ChunkLight> chunks = new Long2ObjectOpenHashMap<>();
    /** The closed doors worked out (packed block positions), published with {@link #chunks}. Read anywhere. */
    private static volatile LongOpenHashSet closedDoors = new LongOpenHashSet();

    /** The shader pack's on/off option that turns this on (off by default: rooms darken at once when a door closes). */
    static final String OPTION = "COMPANION_DOOR_LIGHT";

    /** While a chunk is worked out, the main thread's light lookups give the engine's own light. */
    private static boolean raw;

    // Main thread from here
    private static final Feature feature = new Feature("Door Light Sealing", DoorLight::unlink);
    private static ClientLevel level;
    /** The client level's light engines, told from the integrated server's (it runs the same classes). */
    private static Object blockEngine;
    private static Object skyEngine;
    /** Closed doors per section (packed section position -> packed block positions). */
    private static final Long2ObjectOpenHashMap<LongOpenHashSet> doorsBySection = new Long2ObjectOpenHashMap<>();
    private static final LongLinkedOpenHashSet toScan = new LongLinkedOpenHashSet();
    /** Chunks whose light or blocks changed since the last pass began (packed). */
    private static final LongOpenHashSet changed = new LongOpenHashSet();
    /** The pass under way: every closed door, the same per chunk, the chunks still to work out, and those done. */
    private static LongOpenHashSet passDoors = new LongOpenHashSet();
    private static final Long2ObjectOpenHashMap<LongArrayList> passDoorsByChunk = new Long2ObjectOpenHashMap<>();
    private static final LongLinkedOpenHashSet todo = new LongLinkedOpenHashSet();
    private static final Long2ObjectOpenHashMap<ChunkLight> done = new Long2ObjectOpenHashMap<>();
    private static long passNanos;
    private static long ticks;
    private static long firstChange = -1;
    private static long lastChange = -1;
    private static final Map<Block, Boolean> doorBlocks = new IdentityHashMap<>();
    private static final BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
    private static String lastPass = "no closed doors";
    private static Listener listener = (x, y, z) -> {
    };

    private DoorLight() {
    }

    /** Whether any cell is corrected: a quick test before a lookup. */
    public static boolean any() {
        return !chunks.isEmpty();
    }

    /** The published light, for callers that cache {@link #hasSection} per section. */
    public static Object snapshot() {
        return chunks;
    }

    /** Whether the section (packed) holds corrected cells. */
    public static boolean hasSection(long section) {
        ChunkLight chunk = chunks.get(ChunkCoords.pack(SectionPos.x(section), SectionPos.z(section)));
        return chunk != null && chunk.sections.contains(section);
    }

    /** Whether a closed door worked out stands at the position (packed): chunk mesh builds, any thread. */
    public static boolean closedDoorAt(long pos) {
        return closedDoors.contains(pos);
    }

    /** The light of a cell on a layer, given the light engine's. */
    public static int light(LightLayer layer, long pos, int value) {
        ChunkLight chunk = chunks.get(chunkOf(pos));
        byte packed = chunk == null ? -1 : chunk.cells.get(pos);
        if (packed == -1) {
            return value;
        }
        return Math.min(value, layer == LightLayer.SKY ? (packed >> 4) & 15 : packed & 15);
    }

    /** A light engine's answer for a cell: the client level's engines give the corrected light. */
    public static int engineLight(Object engine, BlockPos pos, int value) {
        if (chunks.isEmpty() || raw && Minecraft.getInstance().isSameThread()) {
            return value;
        }
        if (engine == blockEngine) {
            return light(LightLayer.BLOCK, pos.asLong(), value);
        }
        if (engine == skyEngine) {
            return light(LightLayer.SKY, pos.asLong(), value);
        }
        return value;
    }

    /** New chunk data or light in a section (the client level's and light engine's hooks). */
    public static void sectionChanged(int x, int y, int z) {
        if (level != null) {
            toScan.add(SectionPos.asLong(x, y, z));
            noteChange(ChunkCoords.pack(x, z));
        }
    }

    /** A block changed on the client. */
    public static void blockChanged(BlockPos pos, BlockState before, BlockState now) {
        if (level != null) {
            if (isDoor(before) || isDoor(now)) {
                toScan.add(SectionPos.asLong(pos));
            }
            noteChange(chunkOf(pos.asLong()));
        }
    }

    private static void noteChange(long chunk) {
        changed.add(chunk);
        if (firstChange < 0) {
            firstChange = ticks;
        }
        lastChange = ticks;
    }

    /** Every client tick, after {@link LightLeaks#tick}. */
    public static void tick(Minecraft mc) {
        feature.run(() -> work(mc));
    }

    private static void work(Minecraft mc) {
        ticks++;
        String off = mc.level == null ? "no world loaded" : !LightLeaks.active ? "off (light leak fix off)"
                : !PackOptions.on(OPTION) ? "off (the shader pack's " + OPTION + " is off)" : null;
        if (off != null) {
            feature.stop(off);
            return;
        }
        if (level != mc.level) {
            level = mc.level;
            blockEngine = level.getLightEngine().getLayerListener(LightLayer.BLOCK);
            skyEngine = level.getLightEngine().getLayerListener(LightLayer.SKY);
            scanLoaded(mc);
            feature.link();
            return;
        }
        for (int budget = 512; budget > 0 && !toScan.isEmpty(); budget--) {
            scan(toScan.removeFirstLong());
        }
        if (todo.isEmpty()) {
            // Light settles a few ticks after a change (the client's light engine, then the server's update): wait until
            // nothing has changed for 3 ticks, at most a second
            if (firstChange < 0 || !toScan.isEmpty() || ticks - lastChange < 3 && ticks - firstChange < 20) {
                return;
            }
            beginPass();
        }
        long start = System.nanoTime();
        while (!todo.isEmpty()) {
            long chunk = todo.removeFirstLong();
            done.put(chunk, workOut(chunk));
            if (System.nanoTime() - start > BUDGET_NANOS) {
                break;
            }
        }
        passNanos += System.nanoTime() - start;
        if (todo.isEmpty()) {
            publish();
        }
    }

    /** Every cell has the engine's light again, and the meshes that hold corrected light are built again. */
    private static void unlink() {
        LongOpenHashSet rebuild = new LongOpenHashSet();
        for (ChunkLight chunk : chunks.values()) {
            for (long cell : chunk.cells.keySet()) {
                markAround(rebuild, cell);
            }
            tell(chunk.sections);
        }
        for (long door : closedDoors) {
            markAround(rebuild, door);
        }
        level = null;
        blockEngine = skyEngine = null;
        doorsBySection.clear();
        toScan.clear();
        changed.clear();
        todo.clear();
        done.clear();
        firstChange = lastChange = -1;
        lastPass = "no closed doors";
        chunks = new Long2ObjectOpenHashMap<>();
        closedDoors = new LongOpenHashSet();
        rebuild(rebuild);
    }

    private static void rebuild(LongOpenHashSet sections) {
        for (long section : sections) {
            ClientCalls.rebuildSection(SectionPos.x(section), SectionPos.y(section), SectionPos.z(section));
        }
    }

    /** Every loaded section near the camera, when the fix starts in a world already loaded. */
    private static void scanLoaded(Minecraft mc) {
        int radius = mc.options.getEffectiveRenderDistance() + 1;
        SectionPos centre = SectionPos.of(mc.player != null ? mc.player.blockPosition() : ClientCalls.block(ClientCalls.camera()));
        for (int x = centre.x() - radius; x <= centre.x() + radius; x++) {
            for (int z = centre.z() - radius; z <= centre.z() + radius; z++) {
                LevelChunk chunk = level.getChunkSource().getChunk(x, z, false);
                if (chunk == null) {
                    continue;
                }
                LevelChunkSection[] sections = chunk.getSections();
                for (int i = 0; i < sections.length; i++) {
                    if (!sections[i].hasOnlyAir()) {
                        toScan.add(SectionPos.asLong(x, level.getSectionYFromSectionIndex(i), z));
                    }
                }
            }
        }
    }

    /** The closed doors in a section. */
    private static void scan(long key) {
        int sx = SectionPos.x(key);
        int sy = SectionPos.y(key);
        int sz = SectionPos.z(key);
        LongOpenHashSet found = null;
        LevelChunk chunk = level.getChunkSource().getChunk(sx, sz, false);
        int index = level.getSectionIndexFromSectionY(sy);
        if (chunk != null && index >= 0 && index < chunk.getSections().length) {
            LevelChunkSection section = chunk.getSection(index);
            if (!section.hasOnlyAir() && section.maybeHas(DoorLight::isDoor)) {
                for (int i = 0; i < 4096; i++) {
                    int x = i & 15;
                    int z = (i >> 4) & 15;
                    int y = i >> 8;
                    if (isClosedDoor(section.getBlockState(x, y, z))) {
                        if (found == null) {
                            found = new LongOpenHashSet();
                        }
                        found.add(BlockPos.asLong((sx << 4) + x, (sy << 4) + y, (sz << 4) + z));
                    }
                }
            }
        }
        LongOpenHashSet before = found == null ? doorsBySection.remove(key) : doorsBySection.put(key, found);
        if (before == null ? found != null : !before.equals(found)) {
            noteChange(ChunkCoords.pack(sx, sz));
        }
    }

    /** A door or trapdoor (open or closed): vanilla's and modded ones built on them or named so, glass doors left out. */
    public static boolean isDoor(BlockState state) {
        return doorBlocks.computeIfAbsent(state.getBlock(), DoorLight::isDoorBlock);
    }

    private static boolean isDoorBlock(Block block) {
        BlockState state = block.defaultBlockState();
        if (!state.hasProperty(BlockStateProperties.OPEN)) {
            return false;
        }
        String path = BuiltInRegistries.BLOCK.getKey(block).getPath();
        if (!(block instanceof DoorBlock || block instanceof TrapDoorBlock || path.contains("door"))) {
            return false;
        }
        // Doors one sees through let the light in
        @SuppressWarnings("deprecation")
        SoundType sound = state.getSoundType();
        return sound != SoundType.GLASS && !path.contains("glass") && !path.contains("window") && !path.contains("screen")
                && !path.contains("bars") && !path.contains("mesh");
    }

    private static boolean isClosedDoor(BlockState state) {
        return isDoor(state) && !state.getValue(BlockStateProperties.OPEN);
    }

    /** What has settled since the last pass: the chunks to work out again, those that changed and the ones around them. */
    private static void beginPass() {
        // Doors in chunks that have unloaded since are forgotten (their chunks are scanned again when they come back)
        doorsBySection.keySet().removeIf((long section) -> {
            boolean gone = !level.hasChunk(SectionPos.x(section), SectionPos.z(section));
            if (gone) {
                changed.add(ChunkCoords.pack(SectionPos.x(section), SectionPos.z(section)));
            }
            return gone;
        });
        passDoors = new LongOpenHashSet();
        passDoorsByChunk.clear();
        for (LongOpenHashSet doors : doorsBySection.values()) {
            for (long door : doors) {
                passDoors.add(door);
                passDoorsByChunk.computeIfAbsent(chunkOf(door), chunk -> new LongArrayList()).add(door);
            }
        }
        for (long chunk : changed) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    long near = ChunkCoords.pack(ChunkPos.getX(chunk) + dx, ChunkPos.getZ(chunk) + dz);
                    if (chunks.containsKey(near) || !doorsNear(near).isEmpty()) {
                        todo.add(near);
                    }
                }
            }
        }
        changed.clear();
        firstChange = lastChange = -1;
        passNanos = 0;
    }

    /** The closed doors in a chunk and the eight around it: every door whose light can reach it. */
    private static LongArrayList doorsNear(long chunk) {
        LongArrayList near = new LongArrayList();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                LongArrayList doors = passDoorsByChunk.get(ChunkCoords.pack(ChunkPos.getX(chunk) + dx, ChunkPos.getZ(chunk) + dz));
                if (doors != null) {
                    near.addAll(doors);
                }
            }
        }
        return near;
    }

    /** Shows a finished pass: the chunks worked out, and the meshes and the lattice's sections whose light changed made again. */
    private static void publish() {
        LongOpenHashSet rebuild = new LongOpenHashSet();
        Long2ObjectOpenHashMap<ChunkLight> next = new Long2ObjectOpenHashMap<>(chunks);
        for (Long2ObjectMap.Entry<ChunkLight> entry : done.long2ObjectEntrySet()) {
            ChunkLight before = chunks.getOrDefault(entry.getLongKey(), ChunkLight.NONE);
            ChunkLight now = entry.getValue();
            if (now.cells.isEmpty()) {
                next.remove(entry.getLongKey());
            } else {
                next.put(entry.getLongKey(), now);
            }
            if (before.cells.equals(now.cells)) {
                continue;
            }
            // Meshes read a cell's light for the faces around it, so a changed cell rebuilds the sections it touches
            for (Long2ByteMap.Entry cell : now.cells.long2ByteEntrySet()) {
                if (before.cells.get(cell.getLongKey()) != cell.getByteValue()) {
                    markAround(rebuild, cell.getLongKey());
                }
            }
            for (long cell : before.cells.keySet()) {
                if (!now.cells.containsKey(cell)) {
                    markAround(rebuild, cell);
                }
            }
            tell(before.sections);
            tell(now.sections);
        }
        // The faces around a doorway take their light by whether the door is closed (AoFaceDataMixin)
        for (long door : passDoors) {
            if (!closedDoors.contains(door)) {
                markAround(rebuild, door);
            }
        }
        for (long door : closedDoors) {
            if (!passDoors.contains(door)) {
                markAround(rebuild, door);
            }
        }
        closedDoors = passDoors;
        chunks = next;
        rebuild(rebuild);
        lastPass = String.format("%d closed doors, %d chunks kept darker near them; last pass %d chunks worked out in %.1f ms, %d sections rebuilt",
                passDoors.size(), next.size(), done.size(), passNanos / 1e6, rebuild.size());
        done.clear();
    }

    /** Whoever holds the light too ({@link #listen}) reads these sections again. */
    private static void tell(LongOpenHashSet sections) {
        for (long section : sections) {
            listener.sectionChanged(SectionPos.x(section), SectionPos.y(section), SectionPos.z(section));
        }
    }

    /** The lattice wants to know of sections whose corrected light changed. */
    public static void listen(Listener told) {
        listener = told;
    }

    private static long chunkOf(long pos) {
        return ChunkCoords.pack(BlockPos.getX(pos) >> 4, BlockPos.getZ(pos) >> 4);
    }

    private static void markAround(LongOpenHashSet sections, long pos) {
        int x = BlockPos.getX(pos);
        int y = BlockPos.getY(pos);
        int z = BlockPos.getZ(pos);
        for (int dx = -1; dx <= 1; dx += 2) {
            for (int dy = -1; dy <= 1; dy += 2) {
                for (int dz = -1; dz <= 1; dz += 2) {
                    sections.add(SectionPos.asLong((x + dx) >> 4, (y + dy) >> 4, (z + dz) >> 4));
                }
            }
        }
    }

    /** A chunk's corrected cells: sky and block light with the closed doors solid, where darker than the engine's. */
    private static ChunkLight workOut(long chunk) {
        LongArrayList doors = doorsNear(chunk);
        if (doors.isEmpty()) {
            return ChunkLight.NONE;
        }
        int chunkX = ChunkPos.getX(chunk);
        int chunkZ = ChunkPos.getZ(chunk);
        raw = true;
        try {
            DoorFlood block = new DoorFlood(new LevelLight(level, LightLayer.BLOCK), passDoors, doors, chunkX, chunkZ);
            DoorFlood sky = level.dimensionType().hasSkyLight() ? new DoorFlood(new LevelLight(level, LightLayer.SKY), passDoors, doors, chunkX, chunkZ) : null;
            LongOpenHashSet touched = new LongOpenHashSet(block.changed());
            if (sky != null) {
                touched.addAll(sky.changed());
            }
            touched.addAll(passDoorsByChunk.getOrDefault(chunk, new LongArrayList()));
            ChunkLight result = new ChunkLight(new Long2ByteOpenHashMap(), new LongOpenHashSet());
            for (long pos : touched) {
                if (chunkOf(pos) != chunk) {
                    continue;
                }
                long shown = passDoors.contains(pos) ? openSide(pos) : pos;
                int baseBlock = level.getBrightness(LightLayer.BLOCK, at.set(pos));
                int baseSky = sky == null ? 0 : level.getBrightness(LightLayer.SKY, at);
                int newBlock = Math.min(baseBlock, block.light(shown));
                int newSky = sky == null ? 0 : Math.min(baseSky, sky.light(shown));
                if (newBlock < baseBlock || newSky < baseSky) {
                    result.cells.put(pos, (byte) (newSky << 4 | newBlock));
                    result.sections.add(SectionPos.blockToSection(pos));
                }
            }
            return result;
        } finally {
            raw = false;
        }
    }

    /**
     * Where a closed door's own cell takes its light from: the door fills the side of its cell away from its open part, and
     * the faces Minecraft draws inside the cell (the door's inner face) take the cell's light, so that is the light of the
     * space on the open side. The door's own cell (the engine's light) where there is no such side.
     */
    private static long openSide(long door) {
        BlockState state = level.getBlockState(at.set(door));
        Direction open = null;
        if (state.getBlock() instanceof DoorBlock) {
            open = state.getValue(DoorBlock.FACING);
        } else if (state.getBlock() instanceof TrapDoorBlock) {
            open = state.getValue(TrapDoorBlock.HALF) == Half.BOTTOM ? Direction.UP : Direction.DOWN;
        }
        long side = open == null ? door : BlockPos.offset(door, open);
        return passDoors.contains(side) ? door : side;
    }

    /**
     * The corrected light for one chunk mesh build, which reads a section's cells in a row: remembers whether the last section
     * asked for has any. Not shared between threads.
     */
    public static final class Lookup {
        private long section = Long.MIN_VALUE;
        private Object snapshot;
        private boolean corrected;

        /** Whether the cell's section holds corrected cells ({@link DoorLight#light} says which). */
        public boolean covers(int x, int y, int z) {
            if (!any()) {
                return false;
            }
            long asked = SectionPos.asLong(x >> 4, y >> 4, z >> 4);
            Object now = DoorLight.snapshot();
            if (asked != this.section || now != this.snapshot) {
                this.section = asked;
                this.snapshot = now;
                this.corrected = hasSection(asked);
            }
            return this.corrected;
        }
    }

    /** The client's level and one layer of its light, for {@link DoorFlood} (while {@link #raw} is set). */
    private record LevelLight(ClientLevel level, LightLayer layer, BlockPos.MutableBlockPos from, BlockPos.MutableBlockPos to) implements DoorFlood.World {
        LevelLight(ClientLevel level, LightLayer layer) {
            this(level, layer, new BlockPos.MutableBlockPos(), new BlockPos.MutableBlockPos());
        }

        @Override
        public boolean sky() {
            return this.layer == LightLayer.SKY;
        }

        @Override
        public boolean loaded(long pos) {
            return !this.level.isOutsideBuildHeight(BlockPos.getY(pos)) && this.level.hasChunk(BlockPos.getX(pos) >> 4, BlockPos.getZ(pos) >> 4);
        }

        @Override
        public int light(long pos) {
            return this.level.getBrightness(this.layer, this.to.set(pos));
        }

        @Override
        public int emission(long pos) {
            return this.sky() ? 0 : ClientPlatform.INSTANCE.lightEmission(this.level.getBlockState(this.to.set(pos)), this.level, this.to);
        }

        @Override
        public int opacity(long pos) {
            return LightCalls.opacity(this.level.getBlockState(this.to.set(pos)), this.level, this.to);
        }

        @Override
        public boolean passes(long start, long end, Direction direction) {
            BlockState fromState = this.level.getBlockState(this.from.set(start));
            BlockState toState = this.level.getBlockState(this.to.set(end));
            return LightCalls.passes(this.level, this.from, fromState, this.to, toState, direction);
        }
    }

    public static String status() {
        return feature.off() != null ? feature.off() : lastPass;
    }
}
