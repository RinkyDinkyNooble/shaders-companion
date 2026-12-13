package com.rinkynooble.shaderscompanion.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.rinkynooble.shaderscompanion.TestGame;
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
        TestGame.start();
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

    @Test
    void anIngredientIsNeverAskedForItsItems() throws ReflectiveOperationException {
        Ingredient steel = Ingredient.of(steelTag);
        Reference2IntOpenHashMap<Item> tagged = new Reference2IntOpenHashMap<>();
        AtomicInteger made = new AtomicInteger();
        // The game has no tags yet: the ingredient isn't even made
        assertEquals(0, ItemMaterials.ingredientClass(() -> {
            made.incrementAndGet();
            return steel;
        }, tagged));
        assertEquals(0, made.get());
        // Some tags, not this one
        tagged.put(Items.DIAMOND, GEM);
        assertEquals(0, ItemMaterials.ingredientClass(() -> steel, tagged));
        assertNull(answer(steel));
        BuiltInRegistries.ITEM.bindTags(Map.of(steelTag, List.of(BuiltInRegistries.ITEM.wrapAsHolder(Items.IRON_INGOT), BuiltInRegistries.ITEM.wrapAsHolder(Items.NETHERITE_INGOT))));
        tagged.put(Items.IRON_INGOT, METAL);
        assertEquals(0, ItemMaterials.ingredientClass(() -> steel, tagged));
        tagged.put(Items.NETHERITE_INGOT, METAL);
        assertEquals(METAL, ItemMaterials.ingredientClass(() -> steel, tagged));
        assertNull(answer(steel));
    }

    @Test
    void nothingToRepairWithHasNoClass() {
        Reference2IntOpenHashMap<Item> tagged = new Reference2IntOpenHashMap<>();
        tagged.put(Items.DIAMOND, GEM);
        assertEquals(0, ItemMaterials.ingredientClass(() -> null, tagged));
        assertEquals(0, ItemMaterials.ingredientClass(() -> Ingredient.EMPTY, tagged));
    }
}
