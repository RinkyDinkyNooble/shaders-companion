package com.rinkynooble.shaderscompanion.client.material;

import com.rinkynooble.shaderscompanion.compat.LevelCalls;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.objects.Object2IntFunction;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import java.util.List;
import java.util.Map;
import net.irisshaders.iris.shaderpack.materialmap.NamespacedId;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.SolidBucketItem;

/**
 * Material classes for items (held items, and every other item Iris draws with an item id). Iris gives an item it
 * draws the id the shader pack's item.properties lists for it ({@code currentRenderedItemId}); a block item takes its
 * block's default state id from the block map instead, so held blocks already carry their block's class. Every other
 * item with a class gets {@code 16384 | class} here (or the pack's flag-range id with the class in its low bits), from
 * the user's overrides ({@link MaterialRules}), the jar's item table (vanilla items), then inference: a tool's tier or
 * an armour piece's material (iron, gold, diamond, netherite; a modded one by its repair ingredient's ingot or gem tag),
 * metal ingots, nuggets, plates, gears and rods and gems by the tags mods share, and guns (an item class named ...GunItem: Superb Warfare, TaCZ). Names are not read,
 * so golden apples and other food named after a metal stay out.
 */
public final class ItemMaterials {
    private static final String TABLE = "/assets/shaderscompanion/materials/items.json";
    /** Item tag folders whose metal (ingots/iron ...) names the item's class. */
    private static final String[] METAL_TAG_FOLDERS = {"ingots", "nuggets", "plates", "gears", "rods"};
    private static final String[] GEM_TAGS = {"diamond", "emerald", "amethyst"};

    /** Classes by item id, replaced as a whole. */
    private static volatile Object2IntOpenHashMap<NamespacedId> classes = new Object2IntOpenHashMap<>();
    static String status = "";

    private ItemMaterials() {
    }

    /** Items get no classes. */
    static void clear() {
        classes = new Object2IntOpenHashMap<>();
        status = "";
    }

    /**
     * Iris is setting a pipeline's item id map: returns it with the item classes in, as they are when an item is looked up
     * (there are none while the pipeline's pack doesn't read the material table). Iris sets it before the block map the
     * classes are worked out with, Oculus after.
     */
    public static Object2IntFunction<NamespacedId> wrap(Object2IntFunction<NamespacedId> packIds) {
        return packIds == null ? null : Materials.withClasses(packIds, key -> classes.getInt(key));
    }

    /** Works out every item's class (after the blocks'). */
    static void build(List<String> problems, List<MaterialRules.Rule> user, boolean tagsThere) {
        long start = System.nanoTime();
        Reference2IntOpenHashMap<Item> tagged = taggedItems();
        Reference2IntOpenHashMap<Item> fixed = new Reference2IntOpenHashMap<>();
        int fromTable = MaterialRules.apply(MaterialRules.resource(TABLE, MaterialRules.Kind.ITEM, "the item table", problems), MaterialRules.Kind.ITEM,
                BuiltInRegistries.ITEM, fixed, ItemMaterials::refusal, tagsThere, problems);
        int overrides = MaterialRules.apply(user, MaterialRules.Kind.ITEM, BuiltInRegistries.ITEM, fixed, ItemMaterials::refusal, tagsThere, problems);
        Object2IntOpenHashMap<NamespacedId> built = new Object2IntOpenHashMap<>();
        built.defaultReturnValue(0);
        int itemsFixed = 0;
        InferredMaterials.clear(MaterialRules.Kind.ITEM);
        for (Map.Entry<ResourceKey<Item>, Item> entry : BuiltInRegistries.ITEM.entrySet()) {
            Item item = entry.getValue();
            String key = LevelCalls.id(entry.getKey());
            if (drawnAsBlock(item)) {
                continue;
            }
            boolean isFixed = fixed.containsKey(item);
            int material = isFixed ? fixed.getInt(item) : infer(item, tagged);
            if (material <= 0) {
                continue;
            }
            built.put(new NamespacedId(key), material);
            if (isFixed) {
                itemsFixed++;
            } else {
                InferredMaterials.add(MaterialRules.Kind.ITEM, key, material);
            }
        }
        classes = built;
        status = String.format("%d items given a class: %d from the item table (%d entries%s), %d inferred; %.0f ms",
                built.size(), itemsFixed, fromTable, overrides > 0 ? ", " + overrides + " overrides" : "", InferredMaterials.count(MaterialRules.Kind.ITEM),
                (System.nanoTime() - start) / 1.0e6);
    }

    /** Whether Iris draws an item with its block's id: a block item (the powder snow bucket aside). */
    private static boolean drawnAsBlock(Item item) {
        return item instanceof BlockItem && !(item instanceof SolidBucketItem);
    }

    private static String refusal(Item item) {
        return drawnAsBlock(item) ? "a block held in the hand takes its block's class, so the rule has to be one for the block" : null;
    }

    /** An item's class from what it is made of, its class name or its tags (tagged); 0 when none says. */
    static int infer(Item item, Reference2IntOpenHashMap<Item> tagged) {
        if (ItemCalls.edible(item)) {
            return 0;
        }
        try {
            ItemMaking making = ItemCalls.making(item);
            if (making != null) {
                return classOf(making, tagged);
            }
        } catch (Throwable t) {
            // A modded tier or material that can't be read here
            return 0;
        }
        for (Class<?> type = item.getClass(); type != null && type != Item.class; type = type.getSuperclass()) {
            if (type.getSimpleName().endsWith("GunItem")) {
                return Materials.classNumber("metal");
            }
        }
        return tagged.getInt(item);
    }

    /** A modded tool's or armour's class is the one its repair items' ingot or gem tags name, when all of them agree. */
    static int classOf(ItemMaking making, Reference2IntOpenHashMap<Item> tagged) {
        if (making.vanilla() != null) {
            return making.vanilla().isEmpty() ? 0 : Materials.classNumber(making.vanilla());
        }
        if (tagged.isEmpty()) {
            return 0;
        }
        IntSet found = new IntOpenHashSet();
        for (Item item : making.repairedWith().get()) {
            found.add(item == null ? 0 : tagged.getInt(item));
        }
        return found.size() == 1 ? found.iterator().nextInt() : 0;
    }

    /** Items in the metal and gem tags, with the class each tag names (ingots/iron -> iron ...). */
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

    private static void addTagged(Reference2IntOpenHashMap<Item> tagged, String path, int material) {
        for (String namespace : LevelCalls.TAG_NAMESPACES) {
            for (Holder<Item> holder : BuiltInRegistries.ITEM.getTagOrEmpty(LevelCalls.tag(Registries.ITEM, namespace + ":" + path))) {
                tagged.putIfAbsent(holder.value(), material);
            }
        }
    }
}
