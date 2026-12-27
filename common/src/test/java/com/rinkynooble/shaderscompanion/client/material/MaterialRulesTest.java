package com.rinkynooble.shaderscompanion.client.material;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.rinkynooble.shaderscompanion.compat.LevelCalls;
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.Test;

/** Rules files, line by line, and the list of what was inferred, which reads as one. */
class MaterialRulesTest {
    /** What some editors put first in a file. */
    private static final String BYTE_ORDER_MARK = String.valueOf((char) 0xFEFF);

    private final List<MaterialRules.Rule> rules = new ArrayList<>();
    private final List<String> problems = new ArrayList<>();

    private List<String> read(String... lines) {
        rules.clear();
        problems.clear();
        MaterialRules.readRules("my.rules", List.of(lines), rules, problems);
        return rules.stream().map(rule -> rule.kind().word + " " + rule.material() + " " + rule.target()).toList();
    }

    @Test
    void aRuleGivesItsClassToEveryTarget() {
        int metal = Materials.classNumber("metal");
        assertEquals(List.of("block " + metal + " a:b", "block " + metal + " #forge:glass", "block " + metal + " c:d_*"), read("metal a:b #forge:glass\tc:d_*"));
        assertEquals(List.of("item " + Materials.classNumber("gem") + " minecraft:stick", "entity -1 a:*"), read("ITEM gem minecraft:stick", "  entity None a:*"));
        assertTrue(problems.isEmpty());
        assertEquals("my.rules line 2", rules.get(1).source());
    }

    @Test
    void aCommentEndsTheLine() {
        assertEquals(read("metal a:b"), read("metal a:b # not the stone ones"));
        assertEquals(read("metal a:b"), read("metal a:b #"));
        assertEquals(read("metal #a:b"), read(BYTE_ORDER_MARK + "metal #a:b # one # two"));
        assertEquals(List.of(), read("# metal a:b", "#metal a:b", "  # metal a:b", "", BYTE_ORDER_MARK + "# metal a:b", "\t"));
        assertTrue(problems.isEmpty());
    }

    @Test
    void whatIsWrongIsSaid() {
        assertEquals(List.of(), read("metal", "item metal", "shiny a:b", "metal # a:b"));
        assertEquals(4, problems.size());
        assertTrue(problems.get(2).contains("line 3") && problems.get(2).contains("shiny"));
    }

    @Test
    void aStarStaysWithinAName() {
        assertTrue(MaterialRules.pattern("mekanism:*_tank").matcher("mekanism:basic_tank").matches());
        assertFalse(MaterialRules.pattern("mekanism:*_tank").matcher("mekanism:basic_tank_valve").matches());
        assertFalse(MaterialRules.pattern("mek*").matcher("mekanism:tank").matches());
        assertTrue(MaterialRules.pattern("iron_*").matcher("minecraft:iron_block").matches());
        assertFalse(MaterialRules.pattern("a:b.*").matcher("a:bc").matches());
    }

    @Test
    void aTargetNamesItsMod() {
        assertEquals("forge", MaterialRules.mod("#forge:ingots/iron"));
        assertEquals("minecraft", MaterialRules.mod("#logs"));
        assertEquals("minecraft", MaterialRules.mod("stone"));
        assertEquals("mek*", MaterialRules.mod("mek*:tank"));
    }

    @Test
    void theVanillaTableNamesOnlyBlocksOfThisVersion() {
        List<MaterialRules.Rule> vanilla = MaterialRules.resource("/assets/shaderscompanion/materials/vanilla.json", MaterialRules.Kind.BLOCK, "the vanilla table", problems);
        assertFalse(vanilla.isEmpty());
        assertEquals(List.of(), problems);
        for (MaterialRules.Rule rule : vanilla) {
            assertTrue(rule.target().startsWith("#") || BuiltInRegistries.BLOCK.containsKey(LevelCalls.location(rule.target())), rule.target());
        }
    }

    @Test
    void laterRulesWinAndOneThatDoesNothingIsReported() {
        read("metal iron_* gold_block", "none minecraft:iron_bars", "glass water", "glass somemod:block");
        Reference2IntOpenHashMap<Block> classes = new Reference2IntOpenHashMap<>();
        MaterialRules.apply(rules, MaterialRules.Kind.BLOCK, BuiltInRegistries.BLOCK, classes, block -> block == Blocks.WATER ? "it is a liquid" : null, true, problems);
        int metal = Materials.classNumber("metal");
        assertEquals(List.of(metal, metal, -1), List.of(classes.getInt(Blocks.IRON_BLOCK), classes.getInt(Blocks.GOLD_BLOCK), classes.getInt(Blocks.IRON_BARS)));
        assertFalse(classes.containsKey(Blocks.WATER));
        // The block of a mod that isn't installed is no mistake
        assertEquals(List.of("my.rules line 3: water does nothing: it is a liquid"), problems);
    }

    @Test
    void aMirrorIsNamedNeverInferred() {
        for (Block block : BuiltInRegistries.BLOCK) {
            assertNotEquals(Materials.MIRROR, Materials.infer(block, "somemod:silver_chrome_mirror"));
        }
        read("mirror iron_block", "iron iron_block", "mirror gold_*", "item mirror stick");
        // Left out where the pack shows none, as if the rule weren't there
        assertEquals(List.of("iron", "mirror"), Materials.withoutMirrors(rules, block -> false).stream().map(rule -> Materials.className(rule.material())).toList());
        assertEquals(rules, Materials.withoutMirrors(rules, block -> true));
        assertEquals(List.of("iron_block", "iron_block", "stick"),
                Materials.withoutMirrors(rules, block -> block == Blocks.IRON_BLOCK).stream().map(MaterialRules.Rule::target).toList());
    }

    @Test
    void theInferredListReadsAsRules() {
        InferredMaterials.add(MaterialRules.Kind.ENTITY, "w:tank", Materials.classNumber("paint"));
        InferredMaterials.add(MaterialRules.Kind.BLOCK, "m:steel", Materials.classNumber("metal"));
        InferredMaterials.add(MaterialRules.Kind.BLOCK, "m:pane", Materials.classNumber("glass"));
        assertEquals(read("block glass m:pane", "block metal m:steel", "entity paint w:tank"), read(InferredMaterials.text().split("\n")));
        assertTrue(problems.isEmpty());
        InferredMaterials.remove(MaterialRules.Kind.ENTITY, "w:tank");
        InferredMaterials.clear(MaterialRules.Kind.BLOCK);
        assertEquals(List.of(), read(InferredMaterials.text().split("\n")));
    }
}
