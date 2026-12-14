package com.rinkynooble.shaderscompanion.client.material;

import java.util.List;
import java.util.function.Supplier;
import net.minecraft.world.item.Item;
import org.jetbrains.annotations.Nullable;

/**
 * What a tool, a weapon or a piece of armour is made of ({@link ItemCalls#making}).
 *
 * @param vanilla      for one of Minecraft's own materials its material class ({@link Materials}), "" for those that have
 *                     none (wood, stone, leather, turtle scute); null for a mod's
 * @param repairedWith for a mod's the items that repair it, with null for something that names no item; to be asked only
 *                     once the game has its tags
 */
record ItemMaking(@Nullable String vanilla, Supplier<List<Item>> repairedWith) {
    static ItemMaking vanilla(String materialClass) {
        return new ItemMaking(materialClass, List::of);
    }

    static ItemMaking modded(Supplier<List<Item>> repairedWith) {
        return new ItemMaking(null, repairedWith);
    }
}
