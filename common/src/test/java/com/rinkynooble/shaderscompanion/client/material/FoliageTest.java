package com.rinkynooble.shaderscompanion.client.material;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.rinkynooble.shaderscompanion.client.pack.BlockIds;
import com.rinkynooble.shaderscompanion.compat.LevelCalls;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import java.util.List;
import java.util.Set;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** What counts as foliage. No block has a model here, so whatever isn't solid may be cut out. */
class FoliageTest {
    private static boolean foliage(Block block) {
        return Foliage.is(block.defaultBlockState(), LevelCalls.id(BuiltInRegistries.BLOCK.getResourceKey(block).orElseThrow()), Foliage::maybeCutOut);
    }

    private static Object2IntOpenHashMap<BlockState> ids(int unlisted) {
        Object2IntOpenHashMap<BlockState> ids = new Object2IntOpenHashMap<>();
        ids.defaultReturnValue(unlisted);
        return ids;
    }

    @AfterEach
    void noneGiven() {
        BlockIds.foliageGiven(false);
    }

    @Test
    void plantsAreFoliage() {
        for (Block block : List.of(Blocks.FERN, Blocks.TALL_GRASS, Blocks.POPPY, Blocks.WITHER_ROSE, Blocks.SUNFLOWER, Blocks.WHEAT, Blocks.BEETROOTS,
                Blocks.PUMPKIN_STEM, Blocks.ATTACHED_MELON_STEM, Blocks.NETHER_WART, Blocks.SWEET_BERRY_BUSH, Blocks.OAK_SAPLING, Blocks.BAMBOO_SAPLING,
                Blocks.MANGROVE_PROPAGULE, Blocks.PITCHER_CROP, Blocks.PINK_PETALS, Blocks.DEAD_BUSH, Blocks.BROWN_MUSHROOM, Blocks.CRIMSON_FUNGUS,
                Blocks.WARPED_ROOTS, Blocks.NETHER_SPROUTS, Blocks.SUGAR_CANE, Blocks.VINE, Blocks.CAVE_VINES, Blocks.CAVE_VINES_PLANT, Blocks.WEEPING_VINES,
                Blocks.TWISTING_VINES_PLANT, Blocks.KELP, Blocks.KELP_PLANT, Blocks.SEAGRASS, Blocks.TALL_SEAGRASS, Blocks.FIRE_CORAL, Blocks.DEAD_TUBE_CORAL,
                Blocks.HORN_CORAL_FAN, Blocks.BRAIN_CORAL_WALL_FAN, Blocks.HANGING_ROOTS, Blocks.BIG_DRIPLEAF, Blocks.BIG_DRIPLEAF_STEM, Blocks.SMALL_DRIPLEAF,
                Blocks.SPORE_BLOSSOM, Blocks.COBWEB, Blocks.AMETHYST_CLUSTER, Blocks.LILY_PAD, Blocks.SEA_PICKLE)) {
            assertTrue(foliage(block), block.toString());
        }
    }

    /** Taken with them, which does no harm: all are thin. */
    @Test
    void soIsWhatIsCutOutAndStopsNobody() {
        assertTrue(foliage(Blocks.TORCH));
        assertTrue(foliage(Blocks.RAIL));
        // Drawn solid
        assertFalse(Foliage.is(Blocks.OAK_BUTTON.defaultBlockState(), "minecraft:oak_button", state -> false));
    }

    @Test
    void whatHasABodyIsNone() {
        for (Block block : List.of(Blocks.STONE, Blocks.GRASS_BLOCK, Blocks.OAK_LEAVES, Blocks.AZALEA_LEAVES, Blocks.AZALEA, Blocks.FLOWERING_AZALEA,
                Blocks.MANGROVE_ROOTS, Blocks.FIRE_CORAL_BLOCK, Blocks.MOSS_BLOCK, Blocks.MOSS_CARPET, Blocks.HAY_BLOCK, Blocks.CACTUS, Blocks.BAMBOO,
                Blocks.CHORUS_FLOWER, Blocks.POTTED_POPPY, Blocks.OAK_DOOR, Blocks.OAK_FENCE, Blocks.LADDER, Blocks.OAK_SLAB,
                Blocks.GLASS_PANE, Blocks.CHEST)) {
            assertFalse(foliage(block), block.toString());
        }
    }

    @Test
    void whatIsNoModelOfABlockIsNone() {
        for (Block block : List.of(Blocks.AIR, Blocks.WATER, Blocks.LAVA, Blocks.STRUCTURE_VOID, Blocks.LIGHT, Blocks.END_PORTAL)) {
            assertFalse(foliage(block), block.toString());
        }
    }

    @Test
    void theSetHasEveryState() {
        Set<BlockState> found = Foliage.find(Foliage::maybeCutOut);
        assertTrue(found.containsAll(Blocks.BEETROOTS.getStateDefinition().getPossibleStates()));
        assertTrue(found.containsAll(Blocks.TALL_GRASS.getStateDefinition().getPossibleStates()));
        assertFalse(found.contains(Blocks.OAK_LEAVES.defaultBlockState()));
    }

    @Test
    void foliageThePackDoesntListGetsItsId() {
        BlockState listed = Blocks.FERN.defaultBlockState();
        BlockState bare = Blocks.BEETROOTS.defaultBlockState();
        BlockState unlit = Blocks.SEA_PICKLE.defaultBlockState();
        BlockState inferred = Blocks.AMETHYST_CLUSTER.defaultBlockState();
        BlockState ruled = Blocks.POPPY.defaultBlockState();
        BlockState liquid = Blocks.KELP.defaultBlockState();
        BlockState other = Blocks.OAK_LEAVES.defaultBlockState();
        Object2IntMap<BlockState> pack = ids(-1);
        pack.put(listed, 18432);
        Object2IntMap<BlockState> made = new Object2IntOpenHashMap<>(pack);
        made.put(unlit, Materials.FLAG_RANGE);
        made.put(inferred, Materials.FLAG_RANGE | 8);
        made.put(ruled, Materials.FLAG_RANGE | Materials.CLASS_MASK);
        made.put(liquid, 9475);
        Foliage.mergeInto(made, pack, Set.of(listed, bare, unlit, inferred, ruled, liquid), block -> block == Blocks.POPPY);
        assertEquals(18432, made.getInt(listed));
        assertEquals(BlockIds.FOLIAGE, made.getInt(bare));
        assertEquals(BlockIds.FOLIAGE, made.getInt(unlit));
        assertEquals(BlockIds.FOLIAGE, made.getInt(inferred));
        assertEquals(Materials.FLAG_RANGE | Materials.CLASS_MASK, made.getInt(ruled));
        assertEquals(9475, made.getInt(liquid));
        assertFalse(made.containsKey(other));
        // To the lattice and the mirrors it has no class, as without an id
        assertEquals(0, Materials.classOf(made, bare));
    }

    @Test
    void theFarTerrainSeesNoFoliage() {
        BlockState fern = Blocks.FERN.defaultBlockState();
        for (int unlisted : new int[]{0, -1}) {
            Object2IntOpenHashMap<BlockState> ids = ids(unlisted);
            ids.put(fern, BlockIds.FOLIAGE);
            BlockIds.foliageGiven(true);
            assertEquals(ids.getInt(Blocks.POPPY.defaultBlockState()), BlockIds.of(ids, fern));
            // A pack's own block of that number, while the mod gives none
            BlockIds.foliageGiven(false);
            assertEquals(BlockIds.FOLIAGE, BlockIds.of(ids, fern));
        }
    }
}
