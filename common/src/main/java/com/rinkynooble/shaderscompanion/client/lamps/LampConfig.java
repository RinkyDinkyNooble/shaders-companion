package com.rinkynooble.shaderscompanion.client.lamps;

import com.rinkynooble.shaderscompanion.compat.LevelCalls;
import com.rinkynooble.shaderscompanion.config.JsonEntry;
import com.rinkynooble.shaderscompanion.config.JsonSettings;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.Level;

/**
 * The lights file ({@link JsonSettings}, {@code config/shaderscompanion-lights.json}): lights by name, and which items and
 * which of TaCZ's attachments shine with one of them while a player holds them.
 *
 * @param items       the look by the item's id
 * @param attachments the look by the attachment's id
 */
record LampConfig(Map<String, LampLook> items, Map<String, LampLook> attachments) {
    static final JsonSettings<LampConfig> FILE = new JsonSettings<>("lights", 1, LampConfig::read);

    static LampConfig read(JsonEntry builtIn, JsonEntry own) {
        Map<String, LampLook> looks = new HashMap<>();
        builtIn.group("lights").groups(false, (name, entry) -> looks.put(name, LampLook.read(entry, LampLook.PLAIN)));
        own.group("lights").groups(false, (name, entry) -> looks.put(name, LampLook.read(entry, looks.getOrDefault(name, LampLook.PLAIN))));
        return new LampConfig(shining(own.group("items"), looks), shining(own.group("taczAttachments"), looks));
    }

    /** What shines, by its full id: each name in the group with the name of its light. */
    private static Map<String, LampLook> shining(JsonEntry group, Map<String, LampLook> looks) {
        Map<String, LampLook> shining = new TreeMap<>();
        for (String name : group.names()) {
            String light = group.text(name, null);
            String id = LevelCalls.fullId(name);
            if (light == null) {
                continue;
            }
            if (id == null) {
                group.problem(name + " isn't an id; left out");
            } else if (!looks.containsKey(light)) {
                group.problem(name + ": there is no light " + light + " in lights; left out");
            } else {
                shining.put(id, looks.get(light));
            }
        }
        return shining;
    }

    /** Whether nothing shines. */
    boolean isEmpty() {
        return this.items.isEmpty() && this.attachments.isEmpty();
    }

    /** The items the file names that the game doesn't have. */
    List<String> notHere(Level level) {
        if (this.items.isEmpty()) {
            return List.of();
        }
        Set<String> there = BuiltInRegistries.ITEM.keySet().stream().map(Object::toString).collect(Collectors.toSet());
        return this.items.keySet().stream().filter(id -> !there.contains(id)).map(id -> "items: there is no item " + id).toList();
    }
}
