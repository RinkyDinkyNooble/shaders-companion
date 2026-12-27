package com.rinkynooble.shaderscompanion.client.far;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.Test;

/** When the far terrain's colours are worked out, how long they hold, and what is uploaded of them. */
class ColourTableTest {
    private static final Block[] STONES = {Blocks.STONE, Blocks.GRANITE, Blocks.DIORITE, Blocks.ANDESITE, Blocks.DEEPSLATE, Blocks.TUFF, Blocks.CALCITE};

    /** What every other state's model draws its faces with: light 15 on top and 3 below, sky light 7 to the east. */
    private static final int OWN_BLOCK_LIGHT = 0xF3;
    private static final int OWN_SKY_LIGHT = 0x700000;

    /** A game whose season, shader pack and clock the test moves. */
    private static final class Game implements ColourTable.Game {
        int season;
        int pack = 100;
        long now = 1;
        /** Nanoseconds a state takes, and a biome. */
        long stateTakes = 10;
        long biomeTakes = 10;
        final List<BlockState> asked = new ArrayList<>();
        final Map<BlockState, Integer> numbers = new HashMap<>();

        @Override
        public int[] faces(BlockState state) {
            asked.add(state);
            now += stateTakes;
            int colour = numbers.computeIfAbsent(state, s -> 1000 * (numbers.size() + 1));
            if (state.is(Blocks.BIRCH_LEAVES)) {
                // A tint of its own, which the season changes
                colour += season;
                return new int[]{colour, colour, colour, colour, colour, colour, 0, 0, 0, 0};
            }
            if (state.is(Blocks.LAVA)) {
                colour += pack;
            }
            return new int[]{colour, colour + 1, colour, colour, colour, colour, OWN_BLOCK_LIGHT, OWN_SKY_LIGHT, state.is(Blocks.GRASS_BLOCK) ? BlockTints.GRASS << 2 : 0};
        }

        @Override
        public int propertyId(BlockState state) {
            return pack;
        }

        @Override
        public int[] biome(String name) {
            now += biomeTakes;
            return new int[]{name.length() * 10 + season, 2, 3};
        }
    }

    private final Game game = new Game();
    private final ColourTable table = new ColourTable(game, () -> game.now);
    private final StateIds states = new StateIds();
    private final BiomeIds biomes = new BiomeIds();

    private int add(Block block) {
        return states.id(block.defaultBlockState());
    }

    private void frames(int count) {
        for (int i = 0; i < count; i++) {
            table.frame();
        }
    }

    private int colour(int id) {
        return table.colours()[id * ColourTable.STATE_INTS];
    }

    @Test
    void whatIsNewIsWorkedOutWithinTheBudgetAndUploadedOnce() {
        for (Block stone : STONES) {
            add(stone);
        }
        int count = states.size();
        table.begin(states, biomes);
        // Three states a frame
        game.stateTakes = ColourTable.BUDGET_NANOS / 3 + 1;
        table.frame();
        assertEquals(5, table.resolved(), "unknown, air and three stones");
        assertEquals(0, table.changedFrom());
        assertEquals(table.resolved(), table.changedTo());
        table.uploaded();
        assertEquals(0, table.changedTo() - table.changedFrom());
        int first = table.resolved();
        table.frame();
        assertEquals(first, table.changedFrom());
        frames(5);
        assertEquals(count, table.resolved());
        assertEquals(STONES.length, game.asked.size());
        long version = table.version();
        frames(5);
        assertEquals(version, table.version(), "nothing new, nothing changed");
        assertEquals(100 << 16, table.info()[2]);
        assertEquals(0, table.info()[StateIds.AIR]);
    }

    @Test
    void theFacesOwnLightStandsBehindTheirColours() {
        add(Blocks.STONE);
        int granite = add(Blocks.GRANITE);
        table.begin(states, biomes);
        frames(2);
        int at = granite * ColourTable.STATE_INTS;
        assertEquals(colour(granite) + 1, table.colours()[at + 1]);
        assertEquals(OWN_BLOCK_LIGHT, table.colours()[at + ColourTable.BLOCK_LIGHT]);
        assertEquals(OWN_SKY_LIGHT, table.colours()[at + ColourTable.SKY_LIGHT]);
        assertEquals(0, table.colours()[StateIds.AIR * ColourTable.STATE_INTS + ColourTable.BLOCK_LIGHT]);
    }

    @Test
    void theSeasonChangesBiomesAndTheStatesThatFollowIt() {
        biomes.load(List.of("#unknown", "a:birch_forest", "a:plains"));
        int birch = add(Blocks.BIRCH_LEAVES);
        int stone = add(Blocks.STONE);
        table.begin(states, biomes);
        frames(2);
        assertEquals(140, table.biomeColours()[4]);
        int autumn = colour(birch);

        game.season = 5;
        frames(3);
        assertEquals(autumn, colour(birch), "not asked yet");
        game.now += ColourTable.BIOMES_AGAIN_NANOS;
        frames(2);
        assertEquals(145, table.biomeColours()[4]);
        assertEquals(autumn + 5, colour(birch));
        assertEquals(1, game.asked.stream().filter(state -> state.is(Blocks.STONE)).count());
        assertEquals(game.numbers.get(Blocks.STONE.defaultBlockState()), colour(stone));
    }

    /** In the End in autumn, home again in winter. */
    @Test
    void aSeasonThatChangedWhileThePlayerWasAwayIsNoticed() {
        biomes.load(List.of("#unknown", "a:birch_forest"));
        int birch = add(Blocks.BIRCH_LEAVES);
        int stone = add(Blocks.STONE);
        table.begin(states, biomes);
        frames(2);
        int autumn = colour(birch);
        table.begin(new StateIds(), new BiomeIds());
        frames(2);
        game.season = 5;
        table.begin(states, biomes);
        assertEquals(0, table.resolved(), "the other world's numbers");
        frames(2);
        assertEquals(autumn + 5, colour(birch));
        assertEquals(145, table.biomeColours()[4]);
        assertTrue(colour(stone) > 0);
        assertEquals(1, game.asked.stream().filter(state -> state.is(Blocks.STONE)).count(), "stone has no season");
    }

    /** New states that come in while those of the old season are worked out again don't count these as done. */
    @Test
    void aSeasonIsFinishedThoughNewStatesAppear() {
        biomes.load(List.of("#unknown", "a:birch_forest"));
        int birch = add(Blocks.BIRCH_LEAVES);
        table.begin(states, biomes);
        frames(2);
        int autumn = colour(birch);
        game.season = 5;
        game.now += ColourTable.BIOMES_AGAIN_NANOS;
        // Too slow to do both in one frame
        game.stateTakes = ColourTable.BUDGET_NANOS;
        int other = states.id(Blocks.BIRCH_LEAVES.defaultBlockState().cycle(net.minecraft.world.level.block.LeavesBlock.PERSISTENT));
        frames(4);
        assertTrue(colour(other) > 0);
        assertEquals(autumn + 5, colour(birch));
    }

    @Test
    void askingAllBiomesAgainStaysWithinTheBudget() {
        List<String> names = new ArrayList<>(List.of("#unknown"));
        for (int i = 0; i < 300; i++) {
            names.add("a:biome" + i);
        }
        biomes.load(names);
        table.begin(states, biomes);
        frames(1);
        assertEquals(names.size() * 4, table.biomeColours().length, "new biomes at once");
        game.season = 1;
        game.biomeTakes = ColourTable.BUDGET_NANOS / 50;
        game.now += ColourTable.BIOMES_AGAIN_NANOS;
        int[] before = table.biomeColours();
        for (int frame = 0; before == table.biomeColours(); frame++) {
            long start = game.now;
            table.frame();
            assertTrue(game.now - start <= ColourTable.BUDGET_NANOS + game.biomeTakes, "frame " + frame + " took " + (game.now - start));
            assertTrue(frame < 20);
        }
        assertEquals(before[4] + 1, table.biomeColours()[4]);
        assertEquals(before[4 * 300] + 1, table.biomeColours()[4 * 300]);
    }

    @Test
    void anotherShaderPackBringsItsNumbersAndLiquids() {
        int lava = add(Blocks.LAVA);
        int grass = add(Blocks.GRASS_BLOCK);
        int water = add(Blocks.WATER);
        table.begin(states, biomes);
        frames(1);
        assertEquals(water, table.waterState());
        int before = colour(lava);
        int asked = game.asked.size();
        table.uploaded();
        game.pack = 120;
        table.propertiesChanged();
        assertEquals(before + 20, colour(lava));
        assertEquals(120 << 16 | BlockTints.GRASS << 2, table.info()[grass]);
        assertEquals(asked + 2, game.asked.size(), "only the liquids");
        assertEquals(states.size(), table.changedTo());
        table.forget();
        table.begin(states, biomes);
        assertEquals(-1, table.waterState());
        frames(1);
        assertEquals(asked + 2 + 3, game.asked.size(), "everything again after a resource reload");
    }
}
