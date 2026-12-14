package com.rinkynooble.shaderscompanion.client.material;

import com.google.gson.JsonElement;
import com.mojang.serialization.JsonOps;
import com.rinkynooble.shaderscompanion.compat.LevelCalls;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArmorMaterial;
import net.minecraft.world.item.ArmorMaterials;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Tier;
import net.minecraft.world.item.TieredItem;
import net.minecraft.world.item.Tiers;
import net.minecraft.world.item.crafting.Ingredient;
import org.jetbrains.annotations.Nullable;

/** What the shared code asks of items, in the words of Minecraft 1.21.1. */
final class ItemCalls {
    private ItemCalls() {
    }

    static boolean edible(Item item) {
        return item.components().has(DataComponents.FOOD);
    }

    /** What a tool, a weapon or a piece of armour is made of; null for other items. */
    static @Nullable ItemMaking making(Item item) {
        if (item instanceof TieredItem tiered) {
            return of(tiered.getTier());
        }
        return item instanceof ArmorItem armor ? of(armor.getMaterial()) : null;
    }

    private static ItemMaking of(Tier tier) {
        if (tier instanceof Tiers vanilla) {
            return ItemMaking.vanilla(switch (vanilla) {
                case WOOD, STONE -> "";
                case IRON -> "iron";
                case GOLD -> "gold";
                case DIAMOND -> "gem";
                case NETHERITE -> "dark_metal";
            });
        }
        return ItemMaking.modded(() -> items(tier.getRepairIngredient()));
    }

    private static ItemMaking of(Holder<ArmorMaterial> material) {
        if (material == ArmorMaterials.LEATHER || material == ArmorMaterials.TURTLE) {
            return ItemMaking.vanilla("");
        }
        if (material == ArmorMaterials.IRON || material == ArmorMaterials.CHAIN) {
            return ItemMaking.vanilla("iron");
        }
        if (material == ArmorMaterials.GOLD) {
            return ItemMaking.vanilla("gold");
        }
        if (material == ArmorMaterials.DIAMOND) {
            return ItemMaking.vanilla("gem");
        }
        if (material == ArmorMaterials.NETHERITE) {
            return ItemMaking.vanilla("dark_metal");
        }
        return ItemMaking.modded(() -> items(material.value().repairIngredient().get()));
    }

    /**
     * The items an ingredient names, with null for a part that names none. It is read through its JSON form, never asked for
     * its items: it keeps the first answer for good, and one asked before the game has its tags would turn down its own
     * repair material from then on.
     */
    static List<Item> items(@Nullable Ingredient ingredient) {
        List<Item> items = new ArrayList<>();
        if (ingredient != null) {
            add(Ingredient.CODEC.encodeStart(JsonOps.INSTANCE, ingredient).getOrThrow(), items);
        }
        return items;
    }

    private static void add(JsonElement json, List<Item> items) {
        if (json.isJsonArray()) {
            for (JsonElement element : json.getAsJsonArray()) {
                add(element, items);
            }
            return;
        }
        int before = items.size();
        if (json.isJsonObject() && json.getAsJsonObject().has("tag")) {
            for (Holder<Item> holder : BuiltInRegistries.ITEM.getTagOrEmpty(LevelCalls.tag(Registries.ITEM, json.getAsJsonObject().get("tag").getAsString()))) {
                items.add(holder.value());
            }
        } else if (json.isJsonObject() && json.getAsJsonObject().has("item")) {
            items.add(LevelCalls.named(BuiltInRegistries.ITEM, json.getAsJsonObject().get("item").getAsString()));
        }
        if (items.size() == before) {
            items.add(null);
        }
    }
}
