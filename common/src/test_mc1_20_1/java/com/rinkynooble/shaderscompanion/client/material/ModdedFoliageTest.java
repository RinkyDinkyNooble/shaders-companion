package com.rinkynooble.shaderscompanion.client.material;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Foliage among blocks as mods make them, which no class, tag or list of Minecraft's names. */
class ModdedFoliageTest {
    private static final Predicate<BlockState> CUT_OUT = state -> true;
    private static final Predicate<BlockState> SOLID = state -> false;

    /** A block can be made only while the registry takes some. */
    @BeforeAll
    static void open() {
        ((MappedRegistry<Block>) BuiltInRegistries.BLOCK).unfreeze();
    }

    @AfterAll
    static void close() {
        try {
            BuiltInRegistries.BLOCK.freeze();
        } catch (IllegalStateException e) {
            // Frozen, but it misses the blocks made here, which nobody registered
        }
    }

    private static BlockBehaviour.Properties like(SoundType sound) {
        return BlockBehaviour.Properties.of().sound(sound).noOcclusion();
    }

    private static boolean foliage(Block block, String name, Predicate<BlockState> cutOut) {
        return Foliage.is(block.defaultBlockState(), "somemod:" + name, cutOut);
    }

    /** A block with this shape. */
    private static Block shaped(BlockBehaviour.Properties properties, VoxelShape shape) {
        return new Block(properties) {
            @Override
            public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
                return shape;
            }
        };
    }

    @Test
    void aPlainBlockThatIsCutOutAndStopsNobodyIsFoliage() {
        // As Phayriosis' bloodweed and Spore's rotten crops: a Block with the crop model, its planes along x and z
        Block crop = new Block(like(SoundType.SCULK).noCollission()) {
        };
        assertTrue(foliage(crop, "bloodweed", CUT_OUT));
        assertFalse(foliage(crop, "bloodweed", SOLID));
    }

    @Test
    void aBlockThatStopsOneIsFoliageOnlyIfItSoundsOrIsCalledLikeAPlant() {
        VoxelShape stalk = Block.box(5.0, 0.0, 5.0, 11.0, 12.0, 11.0);
        assertTrue(foliage(shaped(like(SoundType.GRASS), stalk), "cattail", CUT_OUT));
        assertTrue(foliage(shaped(like(SoundType.WOOD), stalk), "thorn_bush", CUT_OUT));
        assertFalse(foliage(shaped(like(SoundType.WOOD), stalk), "lamp_post", CUT_OUT));
        assertFalse(foliage(shaped(like(SoundType.GRASS), stalk), "straw_man", SOLID));
    }

    @Test
    void theGroundIsNoFoliageThoughItSoundsLikeGrass() {
        // The grown side of a grass block is cut out over its dirt
        assertFalse(foliage(new SlabBlock(like(SoundType.GRASS)), "grass_slab", CUT_OUT));
        assertFalse(foliage(shaped(like(SoundType.GRASS), Block.box(0.0, 0.0, 0.0, 16.0, 2.0, 16.0)), "grass_layer", CUT_OUT));
        assertFalse(foliage(new Block(like(SoundType.GRASS)), "thatch", CUT_OUT));
    }

    @Test
    void leavesOneCanWalkThroughAreLeaves() {
        assertFalse(foliage(new LeavesBlock(like(SoundType.GRASS).noCollission()), "maple_leaves", CUT_OUT));
    }

    @Test
    void aShapeThatNeedsTheWorldIsABodyUnlessItIsAPlant() {
        BlockBehaviour.Properties frame = like(SoundType.WOOD).dynamicShape();
        assertFalse(foliage(asksTheWorld(frame), "frame", CUT_OUT));
        assertTrue(foliage(asksTheWorld(like(SoundType.CROP).dynamicShape()), "gourd", CUT_OUT));
        // Without collision nothing asks for its shape
        assertTrue(foliage(asksTheWorld(like(SoundType.WOOD).dynamicShape().noCollission()), "weed", CUT_OUT));
    }

    private static Block asksTheWorld(BlockBehaviour.Properties properties) {
        return new Block(properties) {
            @Override
            public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
                throw new ClassCastException("no level");
            }
        };
    }
}
