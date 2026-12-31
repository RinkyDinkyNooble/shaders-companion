package com.rinkynooble.shaderscompanion.client.view;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.rinkynooble.shaderscompanion.client.gl.Shaders;
import com.rinkynooble.shaderscompanion.client.pack.BlockIds;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import java.util.BitSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Vector3f;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Which block ids cast no lamp's shadow on plants. */
class LampPlantsTest {
    private static final Set<BlockState> FOLIAGE = Stream.of(Blocks.FERN, Blocks.TALL_GRASS, Blocks.POPPY, Blocks.WHEAT, Blocks.VINE, Blocks.COBWEB, Blocks.OAK_SAPLING,
            Blocks.LILY_PAD, Blocks.SEA_PICKLE, Blocks.AMETHYST_CLUSTER, Blocks.TORCH, Blocks.BEETROOTS)
            .flatMap(block -> block.getStateDefinition().getPossibleStates().stream()).collect(Collectors.toSet());

    private final Object2IntOpenHashMap<BlockState> ids = new Object2IntOpenHashMap<>();

    @BeforeEach
    void unlistedIsMinusOne() {
        ids.defaultReturnValue(-1);
    }

    private void list(int id, Block... blocks) {
        for (Block block : blocks) {
            for (BlockState state : block.getStateDefinition().getPossibleStates()) {
                ids.put(state, id);
            }
        }
    }

    private static BitSet set(int... ids) {
        BitSet set = new BitSet();
        for (int id : ids) {
            set.set(id);
        }
        return set;
    }

    /** ABZA Shader's ids, in part. */
    @Test
    void theirIdsAreInTheTable() {
        list(18432, Blocks.FERN, Blocks.POPPY, Blocks.WHEAT);
        list(8210, Blocks.VINE);
        list(16896, Blocks.OAK_LEAVES);
        list(8209, Blocks.AZALEA);
        list(1, Blocks.STONE);
        list(BlockIds.FOLIAGE, Blocks.BEETROOTS);
        assertEquals(set(18432, 8210, BlockIds.FOLIAGE), LampPlants.ids(ids, FOLIAGE));
    }

    @Test
    void anIdThatFullCubesHaveTooIsNone() {
        list(24576, Blocks.SEA_PICKLE, Blocks.TORCH, Blocks.MAGMA_BLOCK);
        list(16384, Blocks.LILY_PAD, Blocks.STONE, Blocks.DIRT);
        // As the mod marks what a pack doesn't list, here with a class
        list(16384 | 8, Blocks.AMETHYST_CLUSTER, Blocks.AMETHYST_BLOCK);
        assertEquals(set(), LampPlants.ids(ids, FOLIAGE));
    }

    @Test
    void aShapedBlockAmongPlantsChangesNothing() {
        // The spikes of dripstone, on no plant's side
        list(19968, Blocks.COBWEB, Blocks.OAK_SAPLING, Blocks.POINTED_DRIPSTONE);
        assertEquals(set(19968), LampPlants.ids(ids, FOLIAGE));
    }

    @Test
    void aStateHasItsOwnId() {
        list(5, Blocks.FERN);
        list(6, Blocks.OAK_LEAVES);
        ids.put(Blocks.TALL_GRASS.defaultBlockState(), 7);
        assertEquals(set(5, 7), LampPlants.ids(ids, FOLIAGE));
    }

    @Test
    void idsTheTableHasNoRoomForAreLeftOut() {
        list(-1, Blocks.FERN);
        list(LampPlants.IDS, Blocks.POPPY);
        list(LampPlants.IDS - 1, Blocks.VINE);
        assertEquals(set(LampPlants.IDS - 1), LampPlants.ids(ids, FOLIAGE));
        assertEquals(set(), LampPlants.ids(new Object2IntOpenHashMap<>(), FOLIAGE));
    }

    /** What lamp_plants.glsl says of the face normal of a quad with these three corners, as Oculus's chunk meshes hold it. */
    private static boolean crossed(Vector3f a, Vector3f b, Vector3f c) {
        Vector3f normal = new Vector3f(b).sub(a).cross(new Vector3f(c).sub(a)).normalize();
        float x = Math.abs((int) (normal.x * 127.0F) / 127.0F);
        float y = Math.abs((int) (normal.y * 127.0F) / 127.0F);
        float z = Math.abs((int) (normal.z * 127.0F) / 127.0F);
        Matcher rule = Pattern.compile("bool crossed\\(vec3 normal\\) \\{\\s+vec3 n = abs\\(normal\\);\\s+return (.+);").matcher(Shaders.source("lamp_plants.glsl"));
        assertTrue(rule.find());
        for (String part : rule.group(1).split(" && ")) {
            Matcher term = Pattern.compile("(.+) ([<>]) ([0-9.]+)").matcher(part);
            assertTrue(term.matches(), part);
            float value = switch (term.group(1)) {
                case "n.x" -> x;
                case "n.y" -> y;
                case "abs(n.x - n.z)" -> Math.abs(x - z);
                default -> throw new AssertionError(part);
            };
            float limit = Float.parseFloat(term.group(3));
            if (term.group(2).equals("<") ? value >= limit : value <= limit) {
                return false;
            }
        }
        return true;
    }

    /** An upright quad through a block's middle, turned by an angle in degrees. */
    private static boolean upright(double degrees) {
        float x = (float) Math.cos(Math.toRadians(degrees)) * 0.45F;
        float z = (float) Math.sin(Math.toRadians(degrees)) * 0.45F;
        return crossed(new Vector3f(0.5F - x, 0.0F, 0.5F - z), new Vector3f(0.5F + x, 0.0F, 0.5F + z), new Vector3f(0.5F + x, 1.0F, 0.5F + z));
    }

    @Test
    void crossedPlanesStandDiagonally() {
        for (int turn = 45; turn < 360; turn += 90) {
            assertTrue(upright(turn), "" + turn);
            assertTrue(upright(turn + 3), "" + (turn + 3));
        }
        for (int turn = 0; turn < 360; turn += 90) {
            assertFalse(upright(turn), "" + turn);
            // The other angles a block model can turn a part by
            assertFalse(upright(turn + 22.5), "" + (turn + 22.5));
            assertFalse(upright(turn - 22.5), "" + (turn - 22.5));
        }
    }

    @Test
    void floorsAndSlopesDoNot() {
        assertFalse(crossed(new Vector3f(0, 0, 0), new Vector3f(0, 0, 1), new Vector3f(1, 0, 1)));
        assertFalse(crossed(new Vector3f(0, 0, 0), new Vector3f(0, 0, 1), new Vector3f(1, 1, 1)));
        // A corner of a roof: as far from x as from z, but leaning
        assertFalse(crossed(new Vector3f(1, 0, 0), new Vector3f(0, 1, 0), new Vector3f(0, 0, 1)));
    }
}
