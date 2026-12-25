package com.rinkynooble.shaderscompanion.client.material;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.rinkynooble.shaderscompanion.client.gl.Shaders;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FurnaceBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.Test;

/** The rules of heat.txt, and how hot liquids are. */
class BlockHeatTest {
    private static final BlockState FURNACE = Blocks.FURNACE.defaultBlockState().setValue(FurnaceBlock.LIT, false);
    private static final BlockState LIT_FURNACE = FURNACE.setValue(FurnaceBlock.LIT, true);

    private final List<String> problems = new ArrayList<>();

    private float heat(BlockState state, String... lines) {
        problems.clear();
        Map<Block, List<BlockHeat.Rule>> rules = BlockHeat.parse(List.of(lines), problems);
        return BlockHeat.by(rules, state);
    }

    @Test
    void aRuleGivesItsHeatToEveryBlockItNames() {
        assertEquals(0.5F, heat(Blocks.STONE.defaultBlockState(), "0.5 minecraft:dirt minecraft:stone # and no other"));
        assertEquals(0.4F, heat(Blocks.OAK_PLANKS.defaultBlockState(), "0.4 minecraft:*_planks"));
        assertEquals(-1.0F, heat(Blocks.OAK_LOG.defaultBlockState(), "0.4 minecraft:*_planks"));
        assertTrue(problems.isEmpty());
    }

    @Test
    void aStateNarrowsARule() {
        assertEquals(0.3F, heat(LIT_FURNACE, "0.3 minecraft:furnace[lit=true]"));
        assertEquals(-1.0F, heat(FURNACE, "0.3 minecraft:furnace[lit=true]"));
        assertEquals(-1.0F, heat(LIT_FURNACE, "0.3 minecraft:furnace[lit=true,facing=up]"));
        assertEquals(-1.0F, heat(LIT_FURNACE, "0.3 minecraft:furnace[burning=true]"));
    }

    @Test
    void theLastLineThatFitsWins() {
        assertEquals(0.0F, heat(LIT_FURNACE, "0.3 minecraft:furnace", "0 minecraft:furnace[lit=true]"));
        assertEquals(0.3F, heat(FURNACE, "0.3 minecraft:furnace", "0 minecraft:furnace[lit=true]"));
    }

    @Test
    void whatIsWrongIsSaid() {
        heat(FURNACE, "minecraft:furnace", "2 minecraft:furnace", "0.5", "0.5 minecraft:furnace[lit", "0.5 minecraft:furnace[lit]");
        assertEquals(5, problems.size(), problems.toString());
        assertTrue(problems.get(0).contains("line 1"));
    }

    @Test
    void blocksOfModsThatAreNotInstalledAreNoProblem() {
        BlockHeat.parse(Shaders.text("heat/blocks.txt").lines().toList(), problems);
        assertEquals(List.of(), problems);
    }

    @Test
    void lavaIsAsHotAsAirGetsAndWaterIsNot() {
        assertEquals(1.0F, BlockHeat.liquid(1300.0F));
        assertEquals(0.0F, BlockHeat.liquid(300.0F));
        float steam = BlockHeat.liquid(373.0F);
        assertTrue(steam > 0.0F && steam < 0.1F, "steam " + steam);
    }
}
