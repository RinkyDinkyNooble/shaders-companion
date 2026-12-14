package com.rinkynooble.shaderscompanion.client.settings;

import com.rinkynooble.shaderscompanion.compat.LevelCalls;
import com.rinkynooble.shaderscompanion.config.JsonEntry;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.biome.Biome;

/** The biomes a rule is for: the {@code match} list of the fog's and the clouds' settings, of biome ids, #tags and namespace:*. */
public record BiomeMatch(List<String> ids, List<String> namespaces, List<Tag> tags) {
    record Tag(String id, TagKey<Biome> key) {
    }

    /** A rule's match list; null (reported) when there is nothing in it to match. */
    public static BiomeMatch of(JsonEntry rule) {
        List<String> targets = rule.texts("match");
        List<String> ids = new ArrayList<>();
        List<String> namespaces = new ArrayList<>();
        List<Tag> tags = new ArrayList<>();
        for (String target : targets == null ? List.<String>of() : targets) {
            boolean tag = target.startsWith("#");
            String id = LevelCalls.fullId(tag ? target.substring(1) : target);
            if (target.endsWith(":*") && target.indexOf(':') == target.length() - 2) {
                namespaces.add(target.substring(0, target.length() - 2));
            } else if (id == null) {
                rule.problem(target + " isn't a biome id, #tag or namespace:*");
            } else if (tag) {
                tags.add(new Tag(id, LevelCalls.tag(Registries.BIOME, id)));
            } else {
                ids.add(id);
            }
        }
        if (ids.isEmpty() && namespaces.isEmpty() && tags.isEmpty()) {
            rule.problem("needs a match list of biome ids, #tags and namespace:*; left out");
            return null;
        }
        return new BiomeMatch(List.copyOf(ids), List.copyOf(namespaces), List.copyOf(tags));
    }

    public boolean matches(Holder<Biome> biome) {
        String id = LevelCalls.id(biome);
        if (id != null && (this.ids.contains(id) || this.namespaces.contains(id.substring(0, id.indexOf(':'))))) {
            return true;
        }
        for (Tag tag : this.tags) {
            if (LevelCalls.isIn(biome, tag.key)) {
                return true;
            }
        }
        return false;
    }
}
