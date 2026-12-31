package com.rinkynooble.shaderscompanion.client.material;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.client.game.BlockModels;
import com.rinkynooble.shaderscompanion.client.pack.BlockIds;
import com.rinkynooble.shaderscompanion.compat.LevelCalls;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.AmethystClusterBlock;
import net.minecraft.world.level.block.AzaleaBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.GrowingPlantBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.MangroveRootsBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Foliage: grass, flowers, crops, vines and the like of any mod, whose shadows in a lamp's light fall on all but foliage
 * (API.md, "Lamps"). No list names it: it is what is drawn cut out and stops nobody, or what Minecraft itself takes for a plant.
 * That takes a torch or a rail as well, which does no harm; a plant left out would show the outlines of the others. Leaves,
 * azaleas, mangrove roots and whatever fills a side of its block are bodies, not foliage.
 * <p>
 * To a shader pack that reads {@code lamps_solid}, foliage it doesn't list comes with an id of its own ({@link BlockIds#FOLIAGE}).
 * Main thread.
 */
public final class Foliage {
    /** The texture by which a pack asks for it. */
    public static final String TEXTURE_NAME = "lamps_solid";

    /** What a block is in all of its states. */
    private record Kind(boolean body, boolean plant, boolean called) {
        static final Kind BODY = new Kind(true, false, false);

        static Kind of(Block block, String id) {
            BlockState state = block.defaultBlockState();
            if (block instanceof LeavesBlock || block instanceof AzaleaBlock || block instanceof MangroveRootsBlock || state.is(BlockTags.LEAVES)) {
                return BODY;
            }
            boolean plant = LevelCalls.isBush(state) || block instanceof GrowingPlantBlock || block instanceof AmethystClusterBlock
                    || state.is(BlockTags.FLOWERS) || state.is(BlockTags.SAPLINGS) || state.is(BlockTags.CROPS);
            return new Kind(false, plant, Materials.plantLike(block, id));
        }
    }

    private static final Direction[] SIDES = Direction.values();
    private static final RandomSource RANDOM = RandomSource.create();

    /** All of the game's, and the tags and block models it was found with. */
    private static Set<BlockState> found;
    private static int tags;
    private static int models;
    private static boolean loggedFailure;
    static String status = "";

    private Foliage() {
    }

    /** Every block state that is foliage, the same set until the tags or the models are others. */
    static Set<BlockState> states(int tagsNow, int modelsNow) {
        if (found == null || tags != tagsNow || models != modelsNow) {
            long start = System.nanoTime();
            found = find(Foliage::cutOut);
            tags = tagsNow;
            models = modelsNow;
            status = String.format("%d block states are foliage (%.0f ms)", found.size(), (System.nanoTime() - start) / 1.0e6);
        }
        return found;
    }

    static Set<BlockState> find(Predicate<BlockState> cutOut) {
        Set<BlockState> states = new ReferenceOpenHashSet<>();
        for (Map.Entry<ResourceKey<Block>, Block> entry : BuiltInRegistries.BLOCK.entrySet()) {
            Block block = entry.getValue();
            try {
                Kind kind = Kind.of(block, LevelCalls.id(entry.getKey()));
                for (BlockState state : block.getStateDefinition().getPossibleStates()) {
                    if (is(state, kind, cutOut)) {
                        states.add(state);
                    }
                }
            } catch (RuntimeException | LinkageError e) {
                // Its mod's fault: not told apart, as before there was foliage
                if (!loggedFailure) {
                    loggedFailure = true;
                    ShadersCompanion.LOGGER.warn("Shaders Companion: {} can't say whether it is a plant (logged once)", LevelCalls.id(entry.getKey()), e);
                }
            }
        }
        return states;
    }

    /** Whether a state of the block with this id is foliage; {@code cutOut}: how it is drawn, asked only where it matters. */
    static boolean is(BlockState state, String id, Predicate<BlockState> cutOut) {
        return is(state, Kind.of(state.getBlock(), id), cutOut);
    }

    private static boolean is(BlockState state, Kind kind, Predicate<BlockState> cutOut) {
        if (kind.body || state.getRenderShape() != RenderShape.MODEL) {
            return false;
        }
        VoxelShape collision;
        try {
            collision = state.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
        } catch (RuntimeException | LinkageError e) {
            // It asks the world (what has no collision needn't): a block that takes its shape from others or a block entity
            return kind.plant || kind.called && cutOut.test(state);
        }
        if (!collision.isEmpty() && (!kind.plant && !kind.called || fillsASide(collision))) {
            return false;
        }
        return kind.plant || cutOut.test(state);
    }

    /** A cube does, and so do slabs, stairs and layers of grass, which sound like plants and are the ground. */
    private static boolean fillsASide(VoxelShape shape) {
        for (Direction side : SIDES) {
            if (Block.isFaceFull(shape, side)) {
                return true;
            }
        }
        return false;
    }

    private static boolean cutOut(BlockState state) {
        try {
            return BlockModels.cutOut(state, RANDOM);
        } catch (RuntimeException | LinkageError e) {
            // No model yet, or one that needs more than is at hand
            return maybeCutOut(state);
        }
    }

    /** As {@link #cutOut}, for a block whose model can't say: whatever isn't solid. */
    static boolean maybeCutOut(BlockState state) {
        try {
            return !LevelCalls.isSolid(state);
        } catch (RuntimeException | LinkageError e) {
            return true;
        }
    }

    /**
     * Gives foliage its id in a pipeline's block ids, after the material classes: where the pack ({@code packIds}) lists nothing,
     * and no table or rule names a class ({@code named}). A class the mod worked out itself, and the id of what gives no light, give
     * way: with them the pack would take the block for no plant.
     */
    static void mergeInto(Object2IntMap<BlockState> ids, Object2IntMap<BlockState> packIds, Set<BlockState> foliage, Predicate<Block> named) {
        for (BlockState state : foliage) {
            if (packIds.containsKey(state)) {
                continue;
            }
            int id = ids.getOrDefault(state, -1);
            boolean classed = id > Materials.FLAG_RANGE && id <= Materials.FLAG_RANGE + Materials.CLASS_MASK;
            if (id < 0 || id == Materials.FLAG_RANGE || classed && !named.test(state.getBlock())) {
                ids.put(state, BlockIds.FOLIAGE);
            }
        }
    }
}
