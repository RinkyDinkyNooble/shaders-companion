package com.rinkynooble.shaderscompanion.client.material;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** The class of a modded tool or armour piece by what repairs it, read without changing how it is repaired. */
class ItemMaterialsTest {
    private static TagKey<Item> steelTag;
    private static final int METAL = Materials.classNumber("metal");
    private static final int GEM = Materials.classNumber("gem");

    @BeforeAll
    static void game() {
        steelTag = TagKey.create(Registries.ITEM, new ResourceLocation("forge", "ingots/steel"));
    }

    @AfterAll
    static void untag() {
        BuiltInRegistries.ITEM.resetTags();
    }

    /** What Minecraft's ingredient found when it was first asked for its items; null when it wasn't. */
    private static Object answer(Ingredient ingredient) throws ReflectiveOperationException {
        Field field = Ingredient.class.getDeclaredField("itemStacks");
        field.setAccessible(true);
        return field.get(ingredient);
    }

    private static int classOf(Ingredient ingredient, Reference2IntOpenHashMap<Item> tagged) {
        return ItemMaterials.classOf(ItemMaking.modded(() -> ItemCalls.items(ingredient)), tagged);
    }

    @Test
    void anIngredientIsNeverAskedForItsItems() throws ReflectiveOperationException {
        Ingredient steel = Ingredient.of(steelTag);
        Reference2IntOpenHashMap<Item> tagged = new Reference2IntOpenHashMap<>();
        AtomicInteger made = new AtomicInteger();
        // The game has no tags yet: the ingredient isn't even made
        assertEquals(0, ItemMaterials.classOf(ItemMaking.modded(() -> {
            made.incrementAndGet();
            return ItemCalls.items(steel);
        }), tagged));
        assertEquals(0, made.get());
        // Some tags, not this one
        tagged.put(Items.DIAMOND, GEM);
        assertEquals(0, classOf(steel, tagged));
        assertNull(answer(steel));
        BuiltInRegistries.ITEM.bindTags(Map.of(steelTag, List.of(BuiltInRegistries.ITEM.wrapAsHolder(Items.IRON_INGOT), BuiltInRegistries.ITEM.wrapAsHolder(Items.NETHERITE_INGOT))));
        tagged.put(Items.IRON_INGOT, METAL);
        assertEquals(0, classOf(steel, tagged));
        tagged.put(Items.NETHERITE_INGOT, METAL);
        assertEquals(METAL, classOf(steel, tagged));
        assertNull(answer(steel));
    }

    @Test
    void nothingToRepairWithHasNoClass() {
        Reference2IntOpenHashMap<Item> tagged = new Reference2IntOpenHashMap<>();
        tagged.put(Items.DIAMOND, GEM);
        assertEquals(0, classOf(null, tagged));
        assertEquals(0, classOf(Ingredient.EMPTY, tagged));
        // Part of what repairs it has no class: no class either
        tagged.put(Items.EMERALD, GEM);
        assertEquals(GEM, classOf(Ingredient.of(Items.DIAMOND, Items.EMERALD), tagged));
        assertEquals(0, classOf(Ingredient.of(Items.DIAMOND, Items.STICK), tagged));
    }

    @Test
    void vanillaMaterialsHaveTheirOwnClasses() {
        Reference2IntOpenHashMap<Item> none = new Reference2IntOpenHashMap<>();
        assertEquals(Materials.classNumber("iron"), ItemMaterials.infer(Items.CHAINMAIL_BOOTS, none));
        assertEquals(Materials.classNumber("gold"), ItemMaterials.infer(Items.GOLDEN_AXE, none));
        assertEquals(GEM, ItemMaterials.infer(Items.DIAMOND_HELMET, none));
        assertEquals(Materials.classNumber("dark_metal"), ItemMaterials.infer(Items.NETHERITE_SWORD, none));
        assertEquals(0, ItemMaterials.infer(Items.STONE_PICKAXE, none));
        assertEquals(0, ItemMaterials.infer(Items.TURTLE_HELMET, none));
        assertEquals(0, ItemMaterials.infer(Items.GOLDEN_APPLE, none));
    }
}
