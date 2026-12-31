package com.rinkynooble.shaderscompanion.client.far;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.client.pack.BlockIds;
import com.rinkynooble.shaderscompanion.compat.LevelCalls;
import com.rinkynooble.shaderscompanion.platform.ClientPlatform;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import java.util.Arrays;
import net.irisshaders.iris.shaderpack.materialmap.WorldRenderingSettings;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The far terrain's colour table for the store's state and biome ids ({@link ColourTable}), filled on the render thread
 * (model and atlas access) as ids appear, within {@link ColourTable#BUDGET_NANOS} a frame.
 * <ul>
 * <li>{@link ColourTable#colours}: at {@code id * 8 + face} (Direction ordinal) the face's colour ({@link FaceColours}), RGBA8
 * with red in the low byte; at {@code id * 8 + 6} the faces' own block light, 4 bits a face, and after it their own sky
 * light: the least light the state's model draws them with, whatever the light in front of them.</li>
 * <li>{@link ColourTable#info}: per state id, bits 0 to 11 whose biome colour each face is multiplied by (2 bits a face,
 * {@link BlockTints#GRASS} and so on), bits 12 to 15 the state's own light emission, bits 16 to 31 the shader pack's
 * {@code block.properties} id plus one (0: none; the shader loader's table, read again when the pack reloads).</li>
 * <li>{@link ColourTable#biomeColours}: at {@code id * 4} the biome's grass, foliage and water colours, RGBA8.</li>
 * </ul>
 * The biomes come first: without them every tinted texture is grey. All are asked again every few seconds, since a
 * mod's seasons change them; the states with a tint baked in follow when they did. Other states' colours are kept for
 * other worlds and dimensions until the resources are loaded again.
 */
public final class StateColors {
    private static final int EMISSION_SHIFT = 12;
    private static final int KINDS_MASK = (1 << EMISSION_SHIFT) - 1;
    private static final int GREY = 0xFF808080;

    private static final ColourTable TABLE = new ColourTable(new Game(), System::nanoTime);
    private static volatile boolean modelsChanged;

    // Render thread: what the table was begun for
    private static StateIds ids;
    private static BiomeIds biomes;
    private static ClientLevel level;
    private static Object2IntMap<BlockState> propertyIds;
    private static boolean loggedFailure;

    private StateColors() {
    }

    /** The tables, for the GPU's copies of them ({@link FarGpuBuffers}; render thread). */
    static ColourTable table() {
        return TABLE;
    }

    /** Models were baked again (a resource reload): every colour is worked out again, and the far store's mesh classes. */
    public static void modelsChanged() {
        modelsChanged = true;
        FaceColours.resourcesChanged();
        FarStore.modelsChanged();
    }

    /** Works out what is new within the frame's budget (render thread; while the far terrain meshes). */
    static void frame(StateIds states, BiomeIds biomeIds, ClientLevel clientLevel) {
        if (modelsChanged) {
            modelsChanged = false;
            TABLE.forget();
            ids = null;
        }
        if (states != ids || biomeIds != biomes || clientLevel != level) {
            ids = states;
            biomes = biomeIds;
            level = clientLevel;
            TABLE.begin(states, biomeIds);
        }
        // A pack loaded again has a new table, and with it the fluid table was made again
        Object2IntMap<BlockState> properties = WorldRenderingSettings.INSTANCE.getBlockStateIds();
        if (properties != propertyIds) {
            propertyIds = properties;
            TABLE.propertiesChanged();
        }
        TABLE.frame();
    }

    /** The game's models, textures, tint providers and biomes, and the shader pack's ids. */
    private static final class Game implements ColourTable.Game {
        @Override
        public int[] faces(BlockState state) {
            int[] faces = new int[ColourTable.INFO + 1];
            boolean baked = false;
            try {
                faces[ColourTable.INFO] = FaceColours.of(state, faces, 0) & KINDS_MASK;
                faces[ColourTable.BLOCK_LIGHT] = FaceColours.blockLight();
                faces[ColourTable.SKY_LIGHT] = FaceColours.skyLight();
                baked = FaceColours.bakedTint();
            } catch (Throwable t) {
                // A model or tint provider that needs more than is at hand, or was made for another version of its mod: grey, untinted
                if (!loggedFailure) {
                    loggedFailure = true;
                    ShadersCompanion.LOGGER.warn("Shaders Companion far terrain: no colour for {}; grey instead (logged once)", state, t);
                }
                Arrays.fill(faces, 0);
                Arrays.fill(faces, 0, 6, GREY);
            }
            faces[ColourTable.INFO] |= emission(state) << EMISSION_SHIFT;
            return baked ? Arrays.copyOf(faces, faces.length + 1) : faces;
        }

        /** A state's own light emission, 0 to 15 (Forge's, which modded blocks may override; 0 if it needs more than is at hand). */
        private static int emission(BlockState state) {
            try {
                return Math.max(0, Math.min(15, ClientPlatform.INSTANCE.lightEmission(state, EmptyBlockGetter.INSTANCE, BlockPos.ZERO)));
            } catch (Throwable t) {
                return 0;
            }
        }

        @Override
        public int propertyId(BlockState state) {
            int id = propertyIds == null ? -1 : BlockIds.of(propertyIds, state);
            return id < 0 ? 0 : (id + 1) & 0xFFFF;
        }

        @Override
        public int[] biome(String name) {
            Holder<Biome> biome = name.isEmpty() ? null : LevelCalls.biome(level, name);
            int[] colours = BlockTints.of(biome == null ? null : biome.value());
            for (int i = 0; i < colours.length; i++) {
                colours[i] = swapped(colours[i]);
            }
            return colours;
        }
    }

    /** A colour with red and blue changed over (0xRRGGBB to RGBA8 with red in the low byte, and back), opaque. */
    private static int swapped(int rgb) {
        return rgb >> 16 & 0xFF | rgb & 0xFF00 | (rgb & 0xFF) << 16 | 0xFF000000;
    }

    /** The status line's part. */
    static String status() {
        return TABLE.status();
    }

    /**
     * A state's up face colour with its biome's tint, 0xRRGGBB, or -1 when it isn't worked out yet (any thread; the
     * mesh map).
     */
    static int upColour(int state, int biome) {
        if (state >= TABLE.resolved()) {
            return -1;
        }
        int rgba = TABLE.colours()[state * ColourTable.STATE_INTS + 1];
        int kind = TABLE.info()[state] >> 2 & 3;
        int[] b = TABLE.biomeColours();
        if (kind != BlockTints.NONE) {
            if (biome * 4 + 3 >= b.length) {
                return -1;
            }
            rgba = LinearLight.multiply(rgba, swapped(b[biome * 4 + kind - 1]));
        }
        return (rgba & 0xFF) << 16 | rgba & 0xFF00 | rgba >> 16 & 0xFF;
    }
}
