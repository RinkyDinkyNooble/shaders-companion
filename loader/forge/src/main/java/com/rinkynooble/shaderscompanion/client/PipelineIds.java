package com.rinkynooble.shaderscompanion.client;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import java.util.Map;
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
 * and entities') and the modded liquids' ids ({@link Fluids}), each when the pack reads its table. Oculus makes a
 * pipeline's block ids once, as it builds the pipeline ({@link #built}). The mod's go in there when the game has a world
 * and its tags; otherwise on the first tick that has both ({@link #clientTick}), as a server sends its tags a moment after
 * the world. They are worked out again, from the pack's own ids, when the tags change or the mod is turned back on, and
 * the terrain is rebuilt only if that changed an id. Main thread, but for {@link #tagsChanged}.
 */
public final class PipelineIds {
    /** Ticks in a world after which the ids are made without tags (a server sends them while the player joins). */
    private static final int TAGS_WAIT = 100;
    private static final String WAITS = "waits for a world and its tags";
    private static final String NOT_READ = "the shader pack doesn't read it";

    /** The pack's own block ids, as Oculus made them for the pipeline in use; null when the pack reads neither table. */
    private static Object2IntMap<BlockState> packIds;
    private static boolean readsMaterials;
    private static boolean readsFluids;
    private static boolean made;
    /** Whether the mod was on, and which tags the game had, when the ids were made. */
    private static boolean madeOn;
    private static int madeWithTags;
    private static int waited;
    /** Counts the times the game's tags were replaced. */
    private static final AtomicInteger tags = new AtomicInteger();

    private PipelineIds() {
    }

    /** Oculus made the block ids of the pipeline it is building (for the pack in use). */
    public static void built(Object2IntMap<BlockState> ids) {
        ShaderPack pack = Iris.getCurrentPack().orElse(null);
        readsMaterials = reads(pack, Materials.TABLE);
        readsFluids = reads(pack, Fluids.TABLE);
        packIds = readsMaterials || readsFluids ? new Object2IntOpenHashMap<>(ids) : null;
        made = false;
        waited = 0;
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

    /** Whether the pack of the pipeline in use reads the material table (its entity and item ids then carry classes). */
    static boolean readsMaterials() {
        return readsMaterials;
    }

    /** The game's tags were replaced (any thread; in singleplayer the server's). */
    public static void tagsChanged() {
        tags.incrementAndGet();
    }

    /** The end of each client tick: makes the ids if they wait, and again if they are out of date. */
    public static void clientTick() {
        // An entity type's class is worked out once one is drawn
        InferredMaterials.save();
        Minecraft mc = Minecraft.getInstance();
        if (packIds == null || mc.level == null || !Iris.isPackInUseQuick()) {
            return;
        }
        if (made ? madeWithTags == tags.get() && (madeOn || !Config.ENABLED.get()) && !(readsFluids && Fluids.due()) : !tagsThere() && ++waited < TAGS_WAIT) {
            return;
        }
        Object2IntMap<BlockState> ids = new Object2IntOpenHashMap<>(packIds);
        make(ids);
        // As Oculus does for a new pipeline
        WorldRenderingSettings settings = WorldRenderingSettings.INSTANCE;
        settings.setBlockStateIds(ids);
        if (settings.isReloadRequired()) {
            settings.clearReloadRequired();
            mc.levelRenderer.allChanged();
        }
    }

    private static void make(Object2IntMap<BlockState> ids) {
        made = true;
        madeOn = Config.ENABLED.get();
        madeWithTags = tags.get();
        if (readsMaterials) {
            Materials.mergeInto(ids, tagsThere());
        }
        if (readsFluids) {
            Fluids.mergeInto(ids);
        }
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
