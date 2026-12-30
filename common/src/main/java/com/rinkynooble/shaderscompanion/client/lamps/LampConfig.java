package com.rinkynooble.shaderscompanion.client.lamps;

import com.rinkynooble.shaderscompanion.compat.LevelCalls;
import com.rinkynooble.shaderscompanion.config.JsonEntry;
import com.rinkynooble.shaderscompanion.config.JsonSettings;
import java.util.ArrayList;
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
 * which of TaCZ's attachments shine with one of them while a player holds them, and which light the shots of TaCZ's guns give.
 *
 * @param items       the look by the item's id
 * @param attachments the look by the attachment's id
 * @param flashes     the look of a muzzle flash by the gun's id, null for a gun without one; {@link #ANY} for all others
 */
record LampConfig(Map<String, LampLook> items, Map<String, LampLook> attachments, Map<String, LampLook> flashes) {
    /** In taczMuzzleFlashes: every gun that isn't named. */
    static final String ANY = "*";
    /** In taczMuzzleFlashes, in place of a light's name: these shots give no light. */
    private static final String NONE = "none";
    static final JsonSettings<LampConfig> FILE = new JsonSettings<>("lights", 1, LampConfig::read);

    static LampConfig read(JsonEntry builtIn, JsonEntry own) {
        Map<String, LampLook> looks = new HashMap<>();
        builtIn.group("lights").groups(false, (name, entry) -> looks.put(name, LampLook.read(entry, LampLook.PLAIN)));
        own.group("lights").groups(false, (name, entry) -> looks.put(name, LampLook.read(entry, looks.getOrDefault(name, LampLook.PLAIN))));
        Map<String, LampLook> flashes = shining(builtIn.group("taczMuzzleFlashes"), looks, true);
        flashes.putAll(shining(own.group("taczMuzzleFlashes"), looks, true));
        return new LampConfig(shining(own.group("items"), looks, false), shining(own.group("taczAttachments"), looks, false), flashes);
    }

    /** How the shots of this gun light what is around, or null. */
    LampLook flash(String gun) {
        return this.flashes.containsKey(gun) ? this.flashes.get(gun) : this.flashes.get(ANY);
    }

    /** What shines, by its full id: each name in the group with the name of its light. {@code flashes}: {@link #ANY} and {@link #NONE} count. */
    private static Map<String, LampLook> shining(JsonEntry group, Map<String, LampLook> looks, boolean flashes) {
        Map<String, LampLook> shining = new TreeMap<>();
        for (String name : group.names()) {
            String light = group.text(name, null);
            String id = flashes && name.equals(ANY) ? ANY : LevelCalls.fullId(name);
            if (light == null) {
                continue;
            }
            if (id == null) {
                group.problem(name + " isn't an id; left out");
            } else if (flashes && light.equals(NONE)) {
                shining.put(id, null);
            } else if (!looks.containsKey(light)) {
                group.problem(name + ": there is no light " + light + " in lights; left out");
            } else if (looks.get(light).strength() > 0.0F) {
                shining.put(id, looks.get(light));
            } else if (flashes) {
                shining.put(id, null);
            }
        }
        return shining;
    }

    /** Whether nothing shines that a player holds. */
    boolean isEmpty() {
        return this.items.isEmpty() && this.attachments.isEmpty();
    }

    /** The items and the attachments the file names that the game doesn't have. */
    List<String> notHere(Level level) {
        List<String> missing = new ArrayList<>();
        if (!this.items.isEmpty()) {
            Set<String> there = BuiltInRegistries.ITEM.keySet().stream().map(Object::toString).collect(Collectors.toSet());
            this.items.keySet().stream().filter(id -> !there.contains(id)).forEach(id -> missing.add("items: there is no item " + id));
        }
        this.attachments.keySet().stream().filter(id -> !HeldLamps.knownAttachment.test(id)).forEach(id -> missing.add("taczAttachments: TaCZ has no attachment " + id));
        return missing;
    }
}
