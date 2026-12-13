package com.rinkynooble.shaderscompanion.client.far;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import java.util.Arrays;
import net.irisshaders.iris.shaderpack.materialmap.WorldRenderingSettings;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The far terrain's colour table for the store's state and biome ids, worked out on the render thread (model and atlas
 * access) as ids appear, within {@link #BUDGET_NANOS} a frame.
 * <ul>
 * <li>{@link #colours()}: at {@code id * 6 + face} (Direction ordinal) the face's colour ({@link FaceColours}), RGBA8
 * with red in the low byte.</li>
 * <li>{@link #info()}: per state id, bits 0 to 11 whose biome colour each face is multiplied by (2 bits a face,
 * {@link BlockTints#GRASS} and so on), bits 12 to 15 the state's own light emission, bits 16 to 31 the shader pack's
 * {@code block.properties} id plus one (0: none; Oculus's table, read again when the pack reloads).</li>
 * <li>{@link #biomeColours()}: at {@code id * 4} the biome's grass, foliage and water colours, RGBA8.</li>
 * </ul>
 * The biomes come first: without them every tinted texture is grey. They are few, and asked again every few seconds,
 * since a mod's seasons change them; the states with a tint baked in follow when they did. A state's colours are kept
 * for other worlds and dimensions until the resources are loaded again.
 * <p>
 * A table is replaced when it grows and written in place otherwise. Any thread may read the states up to
 * {@link #resolvedStates()} and the biome table as it finds it; {@link #version()} grows with every change.
 */
public final class StateColors {
    /** Most render-thread time a frame spent on colours, while there are states left. */
    static final long BUDGET_NANOS = 300_000L;
    private static final long BIOMES_AGAIN_NANOS = 5_000_000_000L;
    private static final int EMISSION_SHIFT = 12;
    private static final int PROPERTY_SHIFT = 16;
    private static final int KINDS_MASK = (1 << EMISSION_SHIFT) - 1;
    private static final int GREY = 0xFF808080;

    private static volatile int[] colours = new int[0];
    private static volatile int[] info = new int[0];
    private static volatile int[] biomeColours = new int[0];
    private static volatile int resolvedStates;
    private static volatile long version;
    private static volatile boolean modelsChanged;
    /** The state ids whose colours were written since the last upload (render thread; {@link FarGpuBuffers}): from, and up to. */
    private static int changedFrom = Integer.MAX_VALUE;
    private static int changedTo;

    // Render thread
    /** A state's six colours, then its info without the property id, as worked out since the resources were loaded. */
    private static final Reference2ObjectOpenHashMap<BlockState, int[]> known = new Reference2ObjectOpenHashMap<>();
    /** The id of still water (the far mesher's state for every water voxel), -1 until its colour is worked out. */
    private static int waterState = -1;
    private static StateIds ids;
    private static BiomeIds biomes;
    private static ClientLevel level;
    private static Object2IntMap<BlockState> propertyIds;
    private static long biomesAskedAt;
    /** Ids whose colours have a tint baked in, and how many of them are up to date with the biomes' colours. */
    private static final IntArrayList baked = new IntArrayList();
    private static int bakedDone;
    private static boolean loggedFailure;

    // Statistics
    private static long stateNanos;
    private static int statesTimed;
    private static long stateMaxNanos;
    private static long fillStart;

    private StateColors() {
    }

    public static int[] colours() {
        return colours;
    }

    public static int[] info() {
        return info;
    }

    public static int[] biomeColours() {
        return biomeColours;
    }

    /** The id of still water, the far mesher's state for every water voxel; -1 while unknown (render thread). */
    static int waterState() {
        return waterState;
    }

    /** State ids below this have their colours (any thread). */
    public static int resolvedStates() {
        return resolvedStates;
    }

    public static long version() {
        return version;
    }

    static int changedFrom() {
        return Math.min(changedFrom, changedTo);
    }

    static int changedTo() {
        return changedTo;
    }

    /** The GPU has the tables as they are now. */
    static void uploaded() {
        changedFrom = Integer.MAX_VALUE;
        changedTo = 0;
    }

    private static void changed(int id) {
        changedFrom = Math.min(changedFrom, id);
        changedTo = Math.max(changedTo, id + 1);
    }

    /** Models were baked again (a resource reload): every colour is worked out again, and the far store's mesh classes. */
    public static void modelsChanged() {
        modelsChanged = true;
        FaceColours.resourcesChanged();
        FarStore.modelsChanged();
    }

    /** Works out what is new within the frame's budget (render thread; while the far terrain meshes). */
    static void frame(StateIds states, BiomeIds biomeIds, ClientLevel clientLevel) {
        long start = System.nanoTime();
        if (modelsChanged) {
            modelsChanged = false;
            known.clear();
            ids = null;
        }
        if (states != ids || biomeIds != biomes || clientLevel != level) {
            // Another world's numbers mean other states and biomes: nothing of the old tables is read again
            ids = states;
            biomes = biomeIds;
            level = clientLevel;
            resolvedStates = 0;
            biomeColours = new int[0];
            waterState = -1;
            baked.clear();
            bakedDone = 0;
            fillStart = start;
            version++;
        }
        readPropertyIds();
        askBiomes(start);
        int size = states.size();
        if (resolvedStates >= size && bakedDone >= baked.size()) {
            return;
        }
        if (info.length < size) {
            int capacity = Math.max(size, info.length * 2);
            colours = Arrays.copyOf(colours, capacity * 6);
            info = Arrays.copyOf(info, capacity);
        }
        int before = resolvedStates;
        for (int id = before; id < size && (id == before || System.nanoTime() - start < BUDGET_NANOS); id++) {
            resolve(id);
            resolvedStates = id + 1;
        }
        while (bakedDone < baked.size() && System.nanoTime() - start < BUDGET_NANOS) {
            int id = baked.getInt(bakedDone++);
            known.remove(ids.state(id));
            write(id, workedOut(ids.state(id)));
        }
        version++;
        if (resolvedStates >= size && fillStart != 0) {
            ShadersCompanion.LOGGER.debug("Shaders Companion far terrain: colours of {} block states in {} ms", size, (System.nanoTime() - fillStart) / 1_000_000);
            fillStart = 0;
        }
    }

    /** Oculus's {@code block.properties} ids: a pack loaded again has a new table, and with it the fluid table was made again. */
    private static void readPropertyIds() {
        Object2IntMap<BlockState> properties = WorldRenderingSettings.INSTANCE.getBlockStateIds();
        if (properties == propertyIds) {
            return;
        }
        propertyIds = properties;
        for (int id = 0; id < resolvedStates; id++) {
            BlockState state = ids.state(id);
            if (state != null && state.getBlock() instanceof LiquidBlock) {
                write(id, workedOut(state));
            } else {
                info[id] = info[id] & (1 << PROPERTY_SHIFT) - 1 | propertyId(state) << PROPERTY_SHIFT;
                changed(id);
            }
        }
        version++;
    }

    private static int propertyId(BlockState state) {
        if (state == null || propertyIds == null) {
            return 0;
        }
        int id = propertyIds.getInt(state);
        return id < 0 ? 0 : (id + 1) & 0xFFFF;
    }

    /** The biomes' colours: at once for a new one, all of them again every few seconds. */
    private static void askBiomes(long now) {
        String[] names = biomes.published();
        boolean more = biomeColours.length < names.length * 4;
        if (!more && now - biomesAskedAt < BIOMES_AGAIN_NANOS) {
            return;
        }
        biomesAskedAt = now;
        var registry = level.registryAccess().registryOrThrow(Registries.BIOME);
        int[] table = new int[names.length * 4];
        for (int id = 0; id < names.length; id++) {
            ResourceLocation name = names[id].isEmpty() ? null : ResourceLocation.tryParse(names[id]);
            Biome biome = name == null ? null : registry.get(name);
            int[] tints = BlockTints.of(biome);
            for (int i = 0; i < 3; i++) {
                table[id * 4 + i] = swapped(tints[i]);
            }
        }
        if (Arrays.equals(table, biomeColours)) {
            return;
        }
        if (!more) {
            // The season changed, and a provider's own colours may have with it (birch and spruce leaves)
            bakedDone = 0;
        }
        biomeColours = table;
        version++;
    }

    /** A colour with red and blue changed over (0xRRGGBB to RGBA8 with red in the low byte, and back), opaque. */
    private static int swapped(int rgb) {
        return rgb >> 16 & 0xFF | rgb & 0xFF00 | (rgb & 0xFF) << 16 | 0xFF000000;
    }

    private static void resolve(int id) {
        BlockState state = ids.state(id);
        if (state == null || state.isAir()) {
            Arrays.fill(colours, id * 6, id * 6 + 6, 0);
            info[id] = 0;
            changed(id);
            return;
        }
        int[] faces = known.get(state);
        if (faces == null) {
            long start = System.nanoTime();
            faces = workedOut(state);
            long nanos = System.nanoTime() - start;
            stateNanos += nanos;
            statesTimed++;
            stateMaxNanos = Math.max(stateMaxNanos, nanos);
        }
        write(id, faces);
        if (faces.length > 7) {
            baked.add(id);
            bakedDone = baked.size();
        }
        if (state == Blocks.WATER.defaultBlockState()) {
            waterState = id;
        }
    }

    private static void write(int id, int[] faces) {
        System.arraycopy(faces, 0, colours, id * 6, 6);
        info[id] = faces[6] | propertyId(ids.state(id)) << PROPERTY_SHIFT;
        changed(id);
    }

    /**
     * A state's six colours and its info without the property id, and an eighth number when a tint is baked into them.
     * Kept for the next world, but for liquids, whose colours come from the fluid table of the shader pack in use.
     */
    private static int[] workedOut(BlockState state) {
        int[] faces = new int[7];
        boolean baked = false;
        try {
            faces[6] = FaceColours.of(state, faces, 0) & KINDS_MASK;
            baked = FaceColours.bakedTint();
        } catch (Throwable t) {
            // A model or tint provider that needs more than is at hand, or was made for another version of its mod: grey, untinted
            if (!loggedFailure) {
                loggedFailure = true;
                ShadersCompanion.LOGGER.warn("Shaders Companion far terrain: no colour for {}; grey instead (logged once)", state, t);
            }
            Arrays.fill(faces, 0, 6, GREY);
            faces[6] = 0;
        }
        faces[6] |= emission(state) << EMISSION_SHIFT;
        if (baked) {
            faces = Arrays.copyOf(faces, 8);
        }
        if (!(state.getBlock() instanceof LiquidBlock)) {
            known.put(state, faces);
        }
        return faces;
    }

    /** A state's own light emission, 0 to 15 (Forge's, which modded blocks may override; 0 if it needs more than is at hand). */
    private static int emission(BlockState state) {
        try {
            return Math.max(0, Math.min(15, state.getLightEmission(EmptyBlockGetter.INSTANCE, BlockPos.ZERO)));
        } catch (Throwable t) {
            return 0;
        }
    }

    /** The status line's part. */
    static String status() {
        StateIds s = ids;
        return String.format("colours of %d of %d block states, %.0f us a state (at most %.0f)", resolvedStates, s == null ? 0 : s.size(),
                statesTimed == 0 ? 0.0 : stateNanos / 1.0e3 / statesTimed, stateMaxNanos / 1.0e3);
    }

    /**
     * A state's up face colour with its biome's tint, 0xRRGGBB, or -1 when it isn't worked out yet (any thread; the
     * mesh map).
     */
    static int upColour(int state, int biome) {
        if (state >= resolvedStates) {
            return -1;
        }
        int rgba = colours[state * 6 + 1];
        int kind = info[state] >> 2 & 3;
        int[] b = biomeColours;
        if (kind != BlockTints.NONE) {
            if (biome * 4 + 3 >= b.length) {
                return -1;
            }
            rgba = LinearLight.multiply(rgba, swapped(b[biome * 4 + kind - 1]));
        }
        return (rgba & 0xFF) << 16 | rgba & 0xFF00 | rgba >> 16 & 0xFF;
    }
}
