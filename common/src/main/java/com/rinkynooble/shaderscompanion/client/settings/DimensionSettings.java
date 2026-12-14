package com.rinkynooble.shaderscompanion.client.settings;

import com.rinkynooble.shaderscompanion.client.game.ClientCalls;
import com.rinkynooble.shaderscompanion.compat.LevelCalls;
import com.rinkynooble.shaderscompanion.config.JsonEntry;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.UnaryOperator;
import net.minecraft.world.level.Level;

/**
 * The settings per dimension of a file with a {@code dimensions} group (the fog's, the clouds'): the built-in ones with
 * the file's over them, setting by setting. Every dimension starts from the built-in overworld's without its biome rules;
 * one the file gives {@code false} has none.
 *
 * @param byDimension by full id
 * @param named the dimensions the file itself names
 */
public record DimensionSettings<P>(Map<String, P> byDimension, List<String> named) {
    private static final String OVERWORLD = "minecraft:overworld";

    /**
     * @param over settings with an entry's over them (null at first: the entry then has every one)
     * @param withoutRules the same settings without biome rules
     */
    public static <P> DimensionSettings<P> read(JsonEntry builtIn, JsonEntry own, BiFunction<P, JsonEntry, P> over, UnaryOperator<P> withoutRules) {
        Map<String, P> dimensions = new LinkedHashMap<>();
        List<String> named = new ArrayList<>();
        JsonEntry ready = builtIn.group("dimensions");
        dimensions.put(OVERWORLD, over.apply(null, ready.group(OVERWORLD)));
        P start = withoutRules.apply(dimensions.get(OVERWORLD));
        ready.groups(false, (name, entry) -> {
            if (!name.equals(OVERWORLD)) {
                dimensions.put(name, over.apply(start, entry));
            }
        });
        JsonEntry changes = own.group("dimensions");
        changes.groups(true, (name, entry) -> {
            String id = LevelCalls.fullId(name);
            if (id == null) {
                changes.problem(name + " isn't a dimension's id; left out");
                return;
            }
            named.add(id);
            if (entry == null) {
                dimensions.remove(id);
            } else {
                dimensions.put(id, over.apply(dimensions.getOrDefault(id, start), entry));
            }
        });
        return new DimensionSettings<>(Collections.unmodifiableMap(dimensions), List.copyOf(named));
    }

    public P of(String dimension) {
        return this.byDimension.get(dimension);
    }

    /** The dimensions and biomes the settings name that the world the player is in doesn't have. */
    public List<String> notHere(Level level, Collection<BiomeMatch> matches) {
        List<String> missing = new ArrayList<>();
        Set<String> dimensions = ClientCalls.dimensions();
        this.named.stream().filter(id -> !dimensions.contains(id)).forEach(id -> missing.add("this world has no dimension " + id));
        Set<String> biomes = LevelCalls.biomeIds(level);
        for (BiomeMatch match : matches) {
            match.ids().stream().filter(id -> !biomes.contains(id)).forEach(id -> missing.add("this world has no biome " + id));
            match.namespaces().stream().filter(name -> biomes.stream().noneMatch(id -> id.startsWith(name + ":"))).forEach(name -> missing.add("this world has no biome " + name + ":*"));
            match.tags().stream().filter(tag -> !LevelCalls.hasTag(level, tag.key())).forEach(tag -> missing.add("this world has no biome tag #" + tag.id()));
        }
        return missing.stream().distinct().toList();
    }
}
