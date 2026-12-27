package com.rinkynooble.shaderscompanion.client.material;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.rinkynooble.shaderscompanion.compat.LevelCalls;
import com.rinkynooble.shaderscompanion.platform.Platform;
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.TagKey;

/**
 * The material class tables and the user's overrides, read as rules for blocks, items and entity types. A rule gives a
 * class (or none) to an id, every id a {@code *} pattern matches ({@code *} never crosses the {@code :}), or a
 * {@code #tag}. Later rules win: the jar's tables first, then {@code config/shaderscompanion-materials.json} (class name
 * -> targets; its "items" and "entities" objects for those), then {@code config/shaderscompanion/*.rules} in alphabetical
 * order, line by line, in the style of Scalpel's and Lathe's rules:
 * <pre>
 * metal betterblockz:ironslate_*
 * none #minecraft:ice
 * item gem minecraft:diamond_horse_armor
 * entity paint superbwarfare:*
 * </pre>
 */
final class MaterialRules {
    enum Kind {
        BLOCK("block"), ITEM("item"), ENTITY("entity");

        final String word;

        Kind(String word) {
            this.word = word;
        }
    }

    /** A rule: material -1 is "none" (the target keeps no class, whatever inference says). */
    record Rule(Kind kind, int material, String target, String source) {
    }

    private static final String JSON_FILE = "shaderscompanion-materials.json";
    /** In the config folder: the rules files, and {@link InferredMaterials}' list. */
    static final String RULES_FOLDER = "shaderscompanion";

    /** A comment in a rules file, and the byte order mark some editors put first. */
    static final Pattern COMMENT = Pattern.compile("^\\uFEFF?\\s*#.*|^\\uFEFF|\\s#(\\s.*)?$");

    private MaterialRules() {
    }

    /** A table in the jar: class name -> targets, of one kind. */
    static List<Rule> resource(String resource, Kind kind, String source, List<String> problems) {
        List<Rule> rules = new ArrayList<>();
        try (InputStream in = MaterialRules.class.getResourceAsStream(resource)) {
            if (in == null) {
                problems.add(source + " is missing from the jar");
                return rules;
            }
            readJson(JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject(), kind, source, false, rules, problems);
        } catch (Exception e) {
            problems.add(source + " can't be read: " + e.getMessage());
        }
        return rules;
    }

    /** The user's overrides: the JSON file, then the rules files (an example.rules is written while the folder has none). */
    static List<Rule> user(List<String> problems) {
        List<Rule> rules = new ArrayList<>();
        Path config = Platform.INSTANCE.configDir();
        Path json = config.resolve(JSON_FILE);
        if (Files.isRegularFile(json)) {
            try (Reader reader = Files.newBufferedReader(json, StandardCharsets.UTF_8)) {
                JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
                readJson(root, Kind.BLOCK, JSON_FILE, true, rules, problems);
                if (root.has("items") && root.get("items").isJsonObject()) {
                    readJson(root.getAsJsonObject("items"), Kind.ITEM, JSON_FILE + " (items)", false, rules, problems);
                }
                if (root.has("entities") && root.get("entities").isJsonObject()) {
                    readJson(root.getAsJsonObject("entities"), Kind.ENTITY, JSON_FILE + " (entities)", false, rules, problems);
                }
            } catch (Exception e) {
                problems.add(JSON_FILE + " can't be read: " + e.getMessage());
            }
        }
        Path folder = config.resolve(RULES_FOLDER);
        try {
            Files.createDirectories(folder);
            List<Path> found;
            try (Stream<Path> files = Files.list(folder)) {
                found = files.filter(f -> f.getFileName().toString().endsWith(".rules")).sorted().toList();
            }
            if (found.isEmpty()) {
                Files.writeString(folder.resolve("example.rules"), EXAMPLE.replace("#glass", "#" + LevelCalls.GLASS_TAG), StandardCharsets.UTF_8);
            }
            for (Path file : found) {
                try {
                    readRules(file.getFileName().toString(), Files.readAllLines(file, StandardCharsets.UTF_8), rules, problems);
                } catch (IOException e) {
                    problems.add(file.getFileName() + " can't be read: " + e.getMessage());
                }
            }
        } catch (IOException e) {
            problems.add("config/" + RULES_FOLDER + " can't be read: " + e.getMessage());
        }
        return rules;
    }

    /**
     * Reads class name -> targets: a list of ids, patterns and #tags, or one of them alone. Keys starting with _ are
     * comments; with {@code sections}, the "items" and "entities" objects are left to the caller. Each bad entry is
     * reported and skipped.
     */
    private static void readJson(JsonObject root, Kind kind, String source, boolean sections, List<Rule> rules, List<String> problems) {
        for (Map.Entry<String, JsonElement> entry : root.entrySet()) {
            String name = entry.getKey();
            JsonElement value = entry.getValue();
            if (name.startsWith("_")) {
                continue;
            }
            if (value.isJsonObject()) {
                if (!sections || !name.equals("items") && !name.equals("entities")) {
                    problems.add(source + ": " + name + " is an object; only \"items\" and \"entities\" may be, at the top");
                }
                continue;
            }
            int material = material(name);
            if (material == 0) {
                problems.add(source + ": no class named " + name);
                continue;
            }
            if (isString(value)) {
                rules.add(new Rule(kind, material, value.getAsString(), source));
            } else if (value.isJsonArray()) {
                for (JsonElement element : value.getAsJsonArray()) {
                    if (isString(element)) {
                        rules.add(new Rule(kind, material, element.getAsString(), source));
                    } else {
                        problems.add(source + ": " + name + " lists " + element + ", which isn't an id, pattern or #tag in quotes");
                    }
                }
            } else {
                problems.add(source + ": " + name + " is " + value + ", not a list of ids, patterns and #tags");
            }
        }
    }

    private static boolean isString(JsonElement element) {
        return element.isJsonPrimitive() && element.getAsJsonPrimitive().isString();
    }

    /** Reads a rules file's lines. A # at the start of a line or on its own starts a comment (one with a name on it is a tag). */
    static void readRules(String file, List<String> lines, List<Rule> rules, List<String> problems) {
        for (int i = 0; i < lines.size(); i++) {
            String line = COMMENT.matcher(lines.get(i)).replaceAll("").strip();
            if (line.isEmpty()) {
                continue;
            }
            String source = file + " line " + (i + 1);
            String[] words = line.split("\\s+");
            Kind kind = Kind.BLOCK;
            int at = 0;
            for (Kind candidate : Kind.values()) {
                if (words[0].equalsIgnoreCase(candidate.word)) {
                    kind = candidate;
                    at = 1;
                }
            }
            if (words.length < at + 2) {
                problems.add(source + ": a rule is [block|item|entity] <class or none> <id, pattern or #tag> ...");
                continue;
            }
            int material = material(words[at]);
            if (material == 0) {
                problems.add(source + ": no class named " + words[at]);
                continue;
            }
            for (int w = at + 1; w < words.length; w++) {
                rules.add(new Rule(kind, material, words[w], source));
            }
        }
    }

    /** A class name's number, -1 for none, 0 for no such class. */
    private static int material(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.equals("none")) {
            return -1;
        }
        try {
            return Materials.classNumber(lower);
        } catch (IllegalArgumentException e) {
            return 0;
        }
    }

    /**
     * Applies the rules of a kind to a registry: each target's entries get its class in fixed, except those {@code refusal}
     * gives a reason for. A rule that sets nothing is reported: its entries are all refused, or its mod is installed and it
     * names nothing there (tags only once the game has them). Returns the number of entries set.
     */
    static <T> int apply(List<Rule> rules, Kind kind, Registry<T> registry, Reference2IntOpenHashMap<T> fixed, Function<T, String> refusal,
                         boolean tagsThere, List<String> problems) {
        int set = 0;
        for (Rule rule : rules) {
            if (rule.kind() != kind) {
                continue;
            }
            String target = rule.target();
            try {
                List<T> entries = entries(target, registry);
                String refused = null;
                int before = set;
                for (T entry : entries) {
                    String why = refusal.apply(entry);
                    if (why == null) {
                        fixed.put(entry, rule.material());
                        set++;
                    } else {
                        refused = why;
                    }
                }
                if (set == before && refused != null) {
                    problems.add(rule.source() + ": " + target + " does nothing: " + refused);
                } else if (entries.isEmpty() && (tagsThere || !target.startsWith("#")) && installed(target)) {
                    problems.add(rule.source() + ": " + target + " names no " + kind.word);
                }
            } catch (RuntimeException e) {
                problems.add(rule.source() + ": " + target + " is not an id, pattern or #tag (" + e.getMessage() + ")");
            }
        }
        return set;
    }

    /** What a target names in a registry. */
    static <T> List<T> entries(String target, Registry<T> registry) {
        List<T> entries = new ArrayList<>();
        if (target.startsWith("#")) {
            TagKey<T> tag = LevelCalls.tag(registry.key(), target.substring(1));
            if (tag == null) {
                throw new IllegalArgumentException("letters an id can't have");
            }
            for (Holder<T> holder : registry.getTagOrEmpty(tag)) {
                entries.add(holder.value());
            }
        } else if (target.contains("*")) {
            Pattern pattern = pattern(target);
            for (Map.Entry<ResourceKey<T>, T> entry : registry.entrySet()) {
                if (pattern.matcher(LevelCalls.id(entry.getKey())).matches()) {
                    entries.add(entry.getValue());
                }
            }
        } else {
            T named = LevelCalls.named(registry, target);
            if (named != null) {
                entries.add(named);
            }
        }
        return entries;
    }

    /** A target with wildcards as a pattern for whole ids: * is any run of characters but the colon. */
    static Pattern pattern(String target) {
        String full = target.contains(":") ? target : "minecraft:" + target;
        return Pattern.compile(Pattern.quote(full).replace("*", "\\E[^:]*\\Q"));
    }

    /** Whether the mod a target names is installed (always, when the mod's own name has a wildcard). */
    private static boolean installed(String target) {
        String mod = mod(target);
        return mod.contains("*") || Platform.INSTANCE.isModLoaded(mod);
    }

    /** The mod a target names, minecraft when it names none. */
    static String mod(String target) {
        int colon = target.indexOf(':');
        return colon < 0 ? "minecraft" : target.substring(target.startsWith("#") ? 1 : 0, colon);
    }

    private static final String EXAMPLE = """
            # Shaders Companion material rules. Every *.rules file in this folder is read, in alphabetical order, after the
            # mod's own tables and config/shaderscompanion-materials.json; later rules win. Changes take effect when the
            # shader pack is next loaded (reload it from the shader pack menu, or press the reload shaders key).
            #
            # A rule: [block|item|entity] <class> <target> [more targets]
            #   block is the default. A target is an id (minecraft:iron_block), an id with * wildcards (mekanism:*_tank;
            #   * never crosses the :), or a #tag (#glass). A block entity takes its block's class; armour, tools
            #   and other items are items; mobs and vehicles are entities (with "Entity materials" on in the shader pack).
            #   A # on its own starts a comment. A rule that names nothing, though its mod is installed, is reported in the
            #   game's log.
            #
            # Classes: glass, ice, gel, polished, glazed, concrete, obsidian, gem, iron, gold, aluminum, chrome, copper,
            # exposed_copper, silver, metal, dark_metal, paint (a glossy coat over its colour), mirror (a block with a mirror
            # on it, which shows the mirror view if the shader pack has that on; of a texture with a LabPBR map only the
            # smooth silver pixels, else all of the block), and none (no class, even where the mod would infer one). What
            # the mod inferred is listed in inferred-materials.txt in this folder.
            #
            # Examples (remove the # in front to use one):
            # metal betterblockz:ironslate_*
            # none mdm:white_bathtub
            # mirror somemod:wall_mirror
            # glass #glass
            # item metal tacz:modern_kinetic_gun
            # entity paint superbwarfare:*
            """;
}
