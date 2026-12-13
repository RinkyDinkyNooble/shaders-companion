package com.rinkynooble.shaderscompanion.client;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.enchantment.Repairable;
import net.minecraft.world.item.equipment.EquipmentAsset;
import net.minecraft.world.item.equipment.EquipmentAssets;
import net.minecraft.world.item.equipment.Equippable;
import org.jetbrains.annotations.Nullable;

/** What the shared code asks of items, in the words of Minecraft 1.21.11 and later. */
final class ItemCalls {
    private ItemCalls() {
    }

    static boolean edible(Item item) {
        return item.components().has(DataComponents.FOOD);
    }

    /** What a tool, a weapon or a piece of armour is made of; null for other items. Since 1.21.2 tools and
     * armour are plain items with components: a piece of armour (horse and wolf armour too) says its material by its
     * equipment asset, a tool (or weapon) by the tag it is repaired with.
     */
    static @Nullable ItemMaking making(Item item) {
        Equippable equippable = item.components().get(DataComponents.EQUIPPABLE);
        Repairable repairable = item.components().get(DataComponents.REPAIRABLE);
        if (equippable != null && (equippable.slot().getType() == EquipmentSlot.Type.HUMANOID_ARMOR
                || equippable.slot().getType() == EquipmentSlot.Type.ANIMAL_ARMOR && equippable.slot() == EquipmentSlot.BODY)
                && equippable.assetId().isPresent()) {
            return armor(equippable.assetId().get(), repairable);
        }
        return repairable != null && (item.components().has(DataComponents.TOOL) || item.components().has(DataComponents.WEAPON)) ? tool(repairable) : null;
    }

    private static ItemMaking tool(Repairable repairable) {
        TagKey<Item> tag = repairable.items().unwrapKey().orElse(null);
        if (ItemTags.WOODEN_TOOL_MATERIALS.equals(tag) || ItemTags.STONE_TOOL_MATERIALS.equals(tag)) {
            return ItemMaking.vanilla("");
        }
        if (ItemTags.IRON_TOOL_MATERIALS.equals(tag)) {
            return ItemMaking.vanilla("iron");
        }
        if (ItemTags.GOLD_TOOL_MATERIALS.equals(tag)) {
            return ItemMaking.vanilla("gold");
        }
        if (ItemTags.DIAMOND_TOOL_MATERIALS.equals(tag)) {
            return ItemMaking.vanilla("gem");
        }
        if (ItemTags.NETHERITE_TOOL_MATERIALS.equals(tag)) {
            return ItemMaking.vanilla("dark_metal");
        }
        return ItemMaking.modded(() -> items(repairable));
    }

    private static ItemMaking armor(ResourceKey<EquipmentAsset> asset, @Nullable Repairable repairable) {
        if (asset == EquipmentAssets.LEATHER || asset == EquipmentAssets.TURTLE_SCUTE) {
            return ItemMaking.vanilla("");
        }
        if (asset == EquipmentAssets.IRON || asset == EquipmentAssets.CHAINMAIL) {
            return ItemMaking.vanilla("iron");
        }
        if (asset == EquipmentAssets.GOLD) {
            return ItemMaking.vanilla("gold");
        }
        if (asset == EquipmentAssets.DIAMOND) {
            return ItemMaking.vanilla("gem");
        }
        if (asset == EquipmentAssets.NETHERITE) {
            return ItemMaking.vanilla("dark_metal");
        }
        return ItemMaking.modded(() -> items(repairable));
    }

    private static List<Item> items(@Nullable Repairable repairable) {
        List<Item> items = new ArrayList<>();
        if (repairable != null) {
            for (Holder<Item> holder : repairable.items()) {
                items.add(holder.value());
            }
        }
        return items;
    }
}
