package com.rinkynooble.shaderscompanion.client.material;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.client.game.ClientCalls;
import com.rinkynooble.shaderscompanion.client.liquid.Fluids;
import com.rinkynooble.shaderscompanion.client.pack.BlockIds;
import com.rinkynooble.shaderscompanion.client.settings.Config;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.shaderpack.ShaderPack;
import net.irisshaders.iris.shaderpack.materialmap.WorldRenderingSettings;
import net.irisshaders.iris.shaderpack.texture.CustomTextureData;
import net.minecraft.client.Minecraft;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Puts the mod's ids into the block ids of the pipeline in use: the material classes ({@link Materials}, with the items'
 * and entities'), the modded liquids' ids ({@link Fluids}) and that of foliage the pack doesn't list ({@link Foliage}), each when
 * the pack reads its table, foliage's when it reads the lamps' shadow maps without plants. Iris makes a
 * pipeline's block ids once, for the pipeline it is building or about to use ({@link #built}). The mod's go in there when the game has a world
 * and its tags; otherwise on the first tick that has both ({@link #clientTick}), as a server sends its tags a moment after
 * the world. They are worked out again, from the pack's own ids, when the tags change, the mod is turned back on, or the block
 * models change while the pack shows mirrors on blocks or asks for foliage, and the terrain is rebuilt only if that changed an id.
 * Main thread, but for {@link #tagsChanged} and {@link #modelsChanged}.
 */
public final class PipelineIds {
    /** Ticks in a world after which the ids are made without tags (a server sends them while the player joins). */
    static final int TAGS_WAIT = 100;
    private static final String WAITS = "waits for a world and its tags";
    private static final String NOT_READ = "the shader pack doesn't read it";

    /** The pack's own block ids, as Iris made them for the pipeline in use; null when the pack reads none of the three. */
    private static Object2IntMap<BlockState> packIds;
    private static boolean readsMaterials;
    private static boolean readsFluids;
    /** Whether the pack shows mirror views on blocks of the mirror class; the block models then have a say in who gets it. */
    private static boolean showsMirrors;
    private static boolean readsFoliage;
    /** How the ids were made: whether the mod was on, which tags the game had, and which block models and textures (0: no matter). */
    record Made(boolean on, int tags, int models) {
    }

    /** Null until they are made. */
    private static Made made;
    /** Ticks in a world without tags. */
    private static int waited;
    /** Counts the times the game's tags were replaced. */
    private static final AtomicInteger tags = new AtomicInteger();
    /** Counts the times the block models were baked again. */
    private static final AtomicInteger models = new AtomicInteger(1);

    private PipelineIds() {
    }

    /** Iris made the block ids of a new pipeline (for the pack in use). */
    public static void built(Object2IntMap<BlockState> ids) {
        ShaderPack pack = Iris.getCurrentPack().orElse(null);
        readsMaterials = reads(pack, Materials.TABLE_NAME);
        readsFluids = reads(pack, Fluids.TABLE_NAME);
        showsMirrors = readsMaterials && reads(pack, Materials.MIRRORS_NAME);
        readsFoliage = reads(pack, Foliage.TEXTURE_NAME);
        packIds = readsMaterials || readsFluids || readsFoliage ? new Object2IntOpenHashMap<>(ids) : null;
        made = null;
        waited = 0;
        BlockIds.foliageGiven(false);
        boolean ready = Minecraft.getInstance().level != null && tagsThere();
        if (!readsMaterials || !ready) {
            Materials.none(readsMaterials ? WAITS : NOT_READ);
        }
        if (!readsFluids || !ready) {
            Fluids.none(readsFluids ? WAITS : NOT_READ);
        }
        if (packIds != null && ready) {
            make(ids);
        }
    }

    /** The game's tags were replaced (any thread; in singleplayer the server's). */
    public static void tagsChanged() {
        tags.incrementAndGet();
    }

    /** Minecraft's block models were baked again, after a resource reload (any thread). */
    public static void modelsChanged() {
        models.incrementAndGet();
    }

    /** The block models in use, 0 while they don't matter to the ids. */
    private static int modelsNow() {
        return showsMirrors || readsFoliage ? models.get() : 0;
    }

    /** Every block state that is foliage; another set once the tags or the block models are others. */
    public static Set<BlockState> foliage() {
        return Foliage.states(tags.get(), models.get());
    }

    /** What the status command says of foliage. */
    public static String foliageStatus() {
        return Foliage.status;
    }

    /** The end of each client tick: makes the ids if they wait, and again if they are out of date. */
    public static void clientTick() {
        // An entity type's class is worked out once one is drawn
        InferredMaterials.save();
        Minecraft mc = Minecraft.getInstance();
        if (packIds == null || mc.level == null || !Iris.isPackInUseQuick()) {
            return;
        }
        boolean tagsThere = tagsThere();
        if (!tagsThere) {
            waited++;
        }
        if (!due(made, Config.ENABLED.get(), tags.get(), modelsNow(), tagsThere, waited, readsFluids && Fluids.due())) {
            return;
        }
        Object2IntMap<BlockState> ids = new Object2IntOpenHashMap<>(packIds);
        make(ids);
        // As Iris does for a new pipeline
        WorldRenderingSettings settings = WorldRenderingSettings.INSTANCE;
        settings.setBlockStateIds(ids);
        if (settings.isReloadRequired()) {
            settings.clearReloadRequired();
            ClientCalls.rebuildTerrain();
        }
    }

    /**
     * Whether the ids are to be made now.
     *
     * @param made      how they were made, or null if they aren't yet
     * @param on        whether the mod is on
     * @param tags      which tags the game has
     * @param models    which block models, 0 if they don't matter
     * @param tagsThere whether it has any
     * @param waited    ticks it was in a world without
     * @param again     the fluid table failed, and may be tried again
     */
    static boolean due(Made made, boolean on, int tags, int models, boolean tagsThere, int waited, boolean again) {
        if (made == null) {
            return tagsThere || waited >= TAGS_WAIT;
        }
        // Turned off, the ids stay as they are: the pack needn't have the terrain rebuilt for it
        return made.tags != tags || made.models != models || on && !made.on || again;
    }

    private static void make(Object2IntMap<BlockState> ids) {
        made = new Made(Config.ENABLED.get(), tags.get(), modelsNow());
        if (readsMaterials) {
            Materials.mergeInto(ids, tagsThere(), showsMirrors);
        }
        if (readsFluids) {
            Fluids.mergeInto(ids);
        }
        boolean givesFoliage = readsFoliage && Config.ENABLED.get();
        if (givesFoliage) {
            Foliage.mergeInto(ids, packIds, foliage(), Materials::named);
        }
        BlockIds.foliageGiven(givesFoliage);
    }

    /** Whether the game has tags: none until the first world, and none on a server until it has sent them. */
    private static boolean tagsThere() {
        return Blocks.STONE.defaultBlockState().is(BlockTags.MINEABLE_WITH_PICKAXE);
    }

    /** Whether a pack names one of the mod's textures as a custom texture. */
    private static boolean reads(ShaderPack pack, String texture) {
        return pack != null && (names(pack.getIrisCustomTextureDataMap(), texture)
                || pack.getCustomTextureDataMap().values().stream().anyMatch(stage -> names(stage, texture)));
    }

    private static boolean names(Map<String, CustomTextureData> textures, String texture) {
        return textures.values().stream().anyMatch(data -> data instanceof CustomTextureData.ResourceData resource
                && ShadersCompanion.MOD_ID.equals(resource.getNamespace()) && texture.equals(resource.getLocation()));
    }
}
