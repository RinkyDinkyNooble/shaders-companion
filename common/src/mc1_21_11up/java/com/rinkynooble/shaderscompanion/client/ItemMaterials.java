package com.rinkynooble.shaderscompanion.client;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import it.unimi.dsi.fastutil.objects.Object2IntFunction;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.irisshaders.iris.shaderpack.materialmap.NamespacedId;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.HolderSet;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.SolidBucketItem;
import net.minecraft.world.item.enchantment.Repairable;
import net.minecraft.world.item.equipment.EquipmentAsset;
import net.minecraft.world.item.equipment.EquipmentAssets;
import net.minecraft.world.item.equipment.Equippable;

/**
 * Material classes for items (held items, and every other item Iris draws with an item id). Iris gives an item it
 * draws the id the shader pack's item.properties lists for it ({@code currentRenderedItemId}); a block item takes its
 * block's default state id from the block map instead, so held blocks already carry their block's class. Every other
 * item with a class gets {@code 16384 | class} here (or the pack's flag-range id with the class in its low bits), from
 * the user's overrides ({@link MaterialRules}), the jar's item table
 * (vanilla items and tech mods'), then inference: a tool's or an armour piece's material (iron, gold, diamond,
 * netherite; a modded one by its repair ingredient's ingot or gem tag), metal ingots, nuggets, plates, gears and rods by
 * their tags (c:, and forge: as before), and guns (an item class named ...GunItem: Superb Warfare, TaCZ). Names are not read, so golden apples
 * and other food named after a metal stay out.
 */
public final class ItemMaterials {
    private static final String TABLE = "/assets/shaderscompanion/materials/items.json";
    /** Item tag folders whose metal (c:ingots/iron, forge:ingots/iron ...) names the item's class. */
    private static final String[] METAL_TAG_FOLDERS = {"ingots", "nuggets", "plates", "gears", "rods"};
    private static final String[] GEM_TAGS = {"diamond", "emerald", "amethyst"};

    private static volatile Object2IntOpenHashMap<NamespacedId> classes = new Object2IntOpenHashMap<>();
    private static volatile boolean active;
    static String status = "";

    private ItemMaterials() {
    }

    /** The block merge didn't run for this pipeline: items get no classes. */
    static void clear() {
        active = false;
        classes = new Object2IntOpenHashMap<>();
        status = "";
    }

    /**
     * Iris is setting a pipeline's item id map: returns it with the item classes in when this pipeline's pack reads the
     * material table, as it is otherwise.
     */
    public static Object2IntFunction<NamespacedId> wrap(Object2IntFunction<NamespacedId> packIds) {
        if (packIds == null) {
            return null;
        }
        // Read at each lookup: Iris 1.8 sets a pipeline's item ids before it builds its block map (the block merge
        // that works the item classes out runs then), Oculus 1.8.0 after
        Object2IntFunction<NamespacedId> live = key -> active ? classes.getInt(key) : 0;
        return Materials.withClasses(packIds, live);
    }

    /** Works out every item's class (called from the block merge, which runs first in the same pipeline). */
    static void build(List<String> problems, List<MaterialRules.Rule> user) {
        long start = System.nanoTime();
        Reference2IntOpenHashMap<Item> tagged = taggedItems();
        Reference2IntOpenHashMap<Item> fixed = new Reference2IntOpenHashMap<>();
        int fromTable = MaterialRules.apply(MaterialRules.resource(TABLE, MaterialRules.Kind.ITEM, "the item table", problems), MaterialRules.Kind.ITEM,
                BuiltInRegistries.ITEM, fixed, true, problems);
        int overrides = MaterialRules.apply(user, MaterialRules.Kind.ITEM, BuiltInRegistries.ITEM, fixed, false, problems);
        Object2IntOpenHashMap<NamespacedId> built = new Object2IntOpenHashMap<>();
        built.defaultReturnValue(0);
        int itemsFixed = 0;
        Map<String, List<String>> inferred = new java.util.TreeMap<>();
        for (Map.Entry<net.minecraft.resources.ResourceKey<Item>, Item> entry : BuiltInRegistries.ITEM.entrySet()) {
            Item item = entry.getValue();
            Identifier key = entry.getKey().identifier();
            // Iris draws a block item with its block's id (the powder snow bucket aside)
            if (item instanceof BlockItem && !(item instanceof SolidBucketItem)) {
                continue;
            }
            boolean isFixed = fixed.containsKey(item);
            int material = isFixed ? fixed.getInt(item) : infer(item, tagged);
            if (material <= 0) {
                continue;
            }
            built.put(Materials.namespacedId(key), material);
            if (isFixed) {
                itemsFixed++;
            } else {
                inferred.computeIfAbsent(Materials.className(material), k -> new ArrayList<>()).add(key.toString());
            }
        }
        int itemsInferred = 0;
        for (List<String> names : inferred.values()) {
            itemsInferred += names.size();
        }
        classes = built;
        active = true;
        status = String.format("%d items given a class: %d from the item table (%d entries%s), %d inferred; %.0f ms",
                built.size(), itemsFixed, fromTable, overrides > 0 ? ", " + overrides + " overrides" : "", itemsInferred, (System.nanoTime() - start) / 1.0e6);
        ShadersCompanion.LOGGER.info("Shaders Companion materials: {}", status);
        for (Map.Entry<String, List<String>> entry : inferred.entrySet()) {
            ShadersCompanion.LOGGER.info("Shaders Companion materials: inferred item {} ({}): {}", entry.getKey(), entry.getValue().size(), String.join(", ", entry.getValue()));
        }
    }

    /**
     * An item's class from its tool material, armour material, class name or tags (tagged); 0 when none says. Since
     * 1.21.2 tools and armour are plain items with components: a tool (or weapon) says its material by the tag it is
     * repaired with, a piece of armour (horse and wolf armour too, as 1.21.1's ArmorItem did) by its equipment asset.
     */
    static int infer(Item item, Reference2IntOpenHashMap<Item> tagged) {
        if (item.components().has(DataComponents.FOOD)) {
            return 0;
        }
        try {
            Equippable equippable = item.components().get(DataComponents.EQUIPPABLE);
            Repairable repairable = item.components().get(DataComponents.REPAIRABLE);
            if (equippable != null && (equippable.slot().getType() == EquipmentSlot.Type.HUMANOID_ARMOR
                    || equippable.slot().getType() == EquipmentSlot.Type.ANIMAL_ARMOR && equippable.slot() == EquipmentSlot.BODY)
                    && equippable.assetId().isPresent()) {
                return armorClass(equippable.assetId().get(), repairable, tagged);
            }
            if ((item.components().has(DataComponents.TOOL) || item.components().has(DataComponents.WEAPON)) && repairable != null) {
                return toolClass(repairable.items(), tagged);
            }
        } catch (Throwable t) {
            // A modded material that can't be read here
            return 0;
        }
        for (Class<?> type = item.getClass(); type != null && type != Item.class; type = type.getSuperclass()) {
            if (type.getSimpleName().endsWith("GunItem")) {
                return Materials.classNumber("metal");
            }
        }
        return tagged.getInt(item);
    }

    /** A tool's class from the items that repair it: vanilla's tool material tags, else (modded) what those items' tags say. */
    private static int toolClass(HolderSet<Item> repairItems, Reference2IntOpenHashMap<Item> tagged) {
        TagKey<Item> tag = repairItems.unwrapKey().orElse(null);
        if (tag != null) {
            if (tag.equals(ItemTags.WOODEN_TOOL_MATERIALS) || tag.equals(ItemTags.STONE_TOOL_MATERIALS)) {
                return 0;
            }
            if (tag.equals(ItemTags.IRON_TOOL_MATERIALS)) {
                return Materials.classNumber("iron");
            }
            if (tag.equals(ItemTags.GOLD_TOOL_MATERIALS)) {
                return Materials.classNumber("gold");
            }
            if (tag.equals(ItemTags.DIAMOND_TOOL_MATERIALS)) {
                return Materials.classNumber("gem");
            }
            if (tag.equals(ItemTags.NETHERITE_TOOL_MATERIALS)) {
                return Materials.classNumber("dark_metal");
            }
        }
        return ingredientClass(repairItems, tagged);
    }

    private static int armorClass(ResourceKey<EquipmentAsset> asset, Repairable repairable, Reference2IntOpenHashMap<Item> tagged) {
        if (asset == EquipmentAssets.LEATHER || asset == EquipmentAssets.TURTLE_SCUTE) {
            return 0;
        }
        if (asset == EquipmentAssets.IRON || asset == EquipmentAssets.CHAINMAIL) {
            return Materials.classNumber("iron");
        }
        if (asset == EquipmentAssets.GOLD) {
            return Materials.classNumber("gold");
        }
        if (asset == EquipmentAssets.DIAMOND) {
            return Materials.classNumber("gem");
        }
        if (asset == EquipmentAssets.NETHERITE) {
            return Materials.classNumber("dark_metal");
        }
        return repairable == null ? 0 : ingredientClass(repairable.items(), tagged);
    }

    /** A modded tool or armour material: the class its repair items' ingot or gem tag names, when all agree. */
    private static int ingredientClass(HolderSet<Item> items, Reference2IntOpenHashMap<Item> tagged) {
        if (items == null) {
            return 0;
        }
        int chosen = 0;
        for (Holder<Item> holder : items) {
            int material = tagged.getInt(holder.value());
            if (material == 0 || chosen != 0 && material != chosen) {
                return 0;
            }
            chosen = material;
        }
        return chosen;
    }

    /** Items in the metal and gem tags, with the class each tag names (c:ingots/iron -> iron ...). */
    private static Reference2IntOpenHashMap<Item> taggedItems() {
        Reference2IntOpenHashMap<Item> tagged = new Reference2IntOpenHashMap<>();
        tagged.defaultReturnValue(0);
        for (Map.Entry<String, String> entry : Materials.STORAGE_TAGS.entrySet()) {
            String material = entry.getValue();
            if (material.equals("gem") || material.equals("glazed")) {
                continue;
            }
            for (String folder : METAL_TAG_FOLDERS) {
                addTagged(tagged, folder + "/" + entry.getKey(), Materials.classNumber(material));
            }
        }
        for (String gem : GEM_TAGS) {
            addTagged(tagged, "gems/" + gem, Materials.classNumber("gem"));
        }
        return tagged;
    }

    /** The conventional tag (c:, both loaders since 1.21) and Forge's older one, which some mods still add. */
    private static void addTagged(Reference2IntOpenHashMap<Item> tagged, String path, int material) {
        for (String namespace : new String[]{"c", "forge"}) {
            for (Holder<Item> holder : BuiltInRegistries.ITEM.getTagOrEmpty(TagKey.create(Registries.ITEM, Identifier.fromNamespaceAndPath(namespace, path)))) {
                tagged.putIfAbsent(holder.value(), material);
            }
        }
    }
}
