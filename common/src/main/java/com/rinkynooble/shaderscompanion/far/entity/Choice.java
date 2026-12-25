package com.rinkynooble.shaderscompanion.far.entity;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/**
 * The entity types a list of texts chooses: {@code minecraft:boat} one type ({@code boat} means the same),
 * {@code minecraft:*} every type of a mod, {@code #minecraft:raiders} a tag, {@code @superbwarfare_vehicles} a group a mod's
 * {@link EntityParts} knows, and any of them with a {@code !} in front leaves out what the others choose.
 */
public final class Choice {
    private final Rules chosen = new Rules();
    private final Rules leftOut = new Rules();
    /** Entries that mean nothing. */
    public final List<String> unknown = new ArrayList<>();

    private static final class Rules {
        final Set<String> ids = new HashSet<>();
        final Set<String> namespaces = new HashSet<>();
        final Set<String> tags = new HashSet<>();
        final Set<String> groups = new HashSet<>();

        boolean match(String id, String group, Predicate<String> hasTag) {
            return this.ids.contains(id) || this.namespaces.contains(id.substring(0, id.indexOf(':'))) || group != null && this.groups.contains(group)
                    || this.tags.stream().anyMatch(hasTag);
        }
    }

    public Choice(List<? extends String> entries) {
        for (String written : entries) {
            String entry = written.trim();
            Rules rules = entry.startsWith("!") ? this.leftOut : this.chosen;
            entry = entry.startsWith("!") ? entry.substring(1).trim() : entry;
            boolean tag = entry.startsWith("#");
            if (entry.matches("@[a-z0-9_]+")) {
                rules.groups.add(entry.substring(1));
            } else if (entry.matches("[a-z0-9_.-]+:\\*")) {
                rules.namespaces.add(entry.substring(0, entry.length() - 2));
            } else if (entry.matches("#?([a-z0-9_.-]+:)?[a-z0-9_./-]+")) {
                String id = tag ? entry.substring(1) : entry;
                (tag ? rules.tags : rules.ids).add(id.indexOf(':') < 0 ? "minecraft:" + id : id);
            } else {
                this.unknown.add(written);
            }
        }
    }

    /**
     * Whether an entity type is chosen.
     *
     * @param id     its id with the namespace
     * @param group  the group it belongs to, or null
     * @param hasTag whether it has a tag, by the tag's id
     */
    public boolean has(String id, String group, Predicate<String> hasTag) {
        return this.chosen.match(id, group, hasTag) && !this.leftOut.match(id, group, hasTag);
    }
}
