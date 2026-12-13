package com.rinkynooble.shaderscompanion.client;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.platform.Platform;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import net.minecraft.resources.ResourceLocation;

/**
 * What the mod's inference gave a class, listed in {@code config/shaderscompanion/inferred-materials.txt} as rules
 * ({@link MaterialRules}), so a player can check them and copy a line into a rules file to change it. The file is written
 * only when the list changed. Main thread.
 */
final class InferredMaterials {
    static final String FILE = "inferred-materials.txt";
    private static final String HEADER = """
            # Shaders Companion: the material classes the mod worked out by itself, for the blocks, items and entities that neither
            # its own tables nor your rules name: from a block's sound, tags and name, an item's tags and what it is made of,
            # and the kind of an entity (listed once one has been drawn). The mod writes this file whenever the list changes
            # and never reads it. To change a class, copy its line into a .rules file in this folder and put another class
            # (or none) in it; example.rules lists them.
            """;

    /** Class names by id, per kind. */
    private static final Map<MaterialRules.Kind, Map<String, String>> found = new EnumMap<>(MaterialRules.Kind.class);
    /** The file's text as it was last read or written (null: not read yet). */
    private static String written;
    private static boolean changed;

    static {
        for (MaterialRules.Kind kind : MaterialRules.Kind.values()) {
            found.put(kind, new TreeMap<>());
        }
    }

    private InferredMaterials() {
    }

    static void clear(MaterialRules.Kind kind) {
        found.get(kind).clear();
        changed = true;
    }

    static void add(MaterialRules.Kind kind, ResourceLocation id, int material) {
        found.get(kind).put(id.toString(), Materials.className(material));
        changed = true;
    }

    /** A table or rule names it now. */
    static void remove(MaterialRules.Kind kind, ResourceLocation id) {
        found.get(kind).remove(id.toString());
        changed = true;
    }

    static int count(MaterialRules.Kind kind) {
        return found.get(kind).size();
    }

    /** The list as rules: blocks, items, then entities, each by class and id. */
    static String text() {
        StringBuilder out = new StringBuilder(HEADER);
        found.forEach((kind, classes) -> {
            TreeSet<String> lines = new TreeSet<>();
            classes.forEach((id, name) -> lines.add(kind.word + " " + name + " " + id));
            if (!lines.isEmpty()) {
                out.append('\n');
                lines.forEach(line -> out.append(line).append('\n'));
            }
        });
        return out.toString();
    }

    /** Writes the file if the list isn't what it holds; returns whether it wasn't. */
    static boolean save() {
        if (!changed) {
            return false;
        }
        changed = false;
        Path file = Platform.INSTANCE.configDir().resolve(MaterialRules.RULES_FOLDER).resolve(FILE);
        String text = text();
        try {
            if (written == null && Files.isRegularFile(file)) {
                written = Files.readString(file, StandardCharsets.UTF_8);
            }
            if (text.equals(written)) {
                return false;
            }
            written = text;
            Files.createDirectories(file.getParent());
            Files.writeString(file, text, StandardCharsets.UTF_8);
        } catch (IOException e) {
            written = text;
            ShadersCompanion.LOGGER.warn("Shaders Companion materials: couldn't write {}: {}", file, e.toString());
        }
        return true;
    }
}
