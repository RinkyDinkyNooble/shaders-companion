package com.rinkynooble.shaderscompanion.client.material;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.client.gl.Shaders;
import com.rinkynooble.shaderscompanion.client.liquid.Fluids;
import com.rinkynooble.shaderscompanion.platform.Platform;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.AbstractFurnaceBlock;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.MagmaBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

/**
 * How much each block heats the air over it, 0 to 255 (lava): from the user's {@code config/shaderscompanion/heat.txt},
 * else from the mod's own list of machines ({@code heat/blocks.txt} in the jar), else from what it is (a fire, a lit
 * furnace) and the temperature of the liquid in it, else from another mod's settings ({@link HeatReader#blocks}). The
 * lattice asks once per block state and keeps the answer. Render thread, but for {@link #tagsChanged}.
 */
public final class BlockHeat {
    private static final String FILE = "heat.txt";
    private static final String HEADER = """
            # Shaders Companion: which blocks heat the air above them, for a shader pack that shows it (ABZA Shader's "Thermal Air Simulation").
            # One rule per line: how hot, from 0 (not at all) to 1 (like lava), then one or more blocks. Later lines win.
            #   A block is an id (minecraft:magma_block), an id with * wildcards (somemod:*_boiler) or a #tag (#minecraft:campfires).
            #   [name=value] after it means only while the block is in that state: minecraft:furnace[lit=true]
            # Lava, fire, campfires, magma, lit furnaces, hot modded liquids and the machines of the mods Shaders Companion knows are built in.
            # /shaderscompanion heat reload reads this file again.
            #
            # Examples (remove the # in front to use one):
            # 0.5 somemod:steam_engine[active=true]
            # 0 minecraft:magma_block
            """;
    /** A liquid heats the air from the first temperature (kelvin) on, as much as lava from the second. */
    private static final float WARM_LIQUID = 340.0F;
    private static final float HOT_LIQUID = 1200.0F;
    private static final float FIRE = 0.7F;
    private static final float CAMPFIRE = 0.6F;
    private static final float MAGMA = 0.45F;
    private static final float CAULDRON = 0.8F;
    private static final float FURNACE = 0.3F;

    /** A rule for one block: the states it means (property name to value), and their heat. */
    record Rule(Map<String, String> states, float heat) {
    }

    private static final List<HeatReader> readers = new ArrayList<>();
    /** The rules by block, the last one of a file first; the user's are null before they are read. */
    private static Map<Block, List<Rule>> rules;
    private static Map<Block, List<Rule>> builtIn = Map.of();
    private static Map<Block, List<Rule>> given = Map.of();
    private static String rulesStatus = "not read yet";
    private static volatile boolean changed;

    private BlockHeat() {
    }

    public static void add(HeatReader reader) {
        readers.add(reader);
    }

    /** The mods that are asked, at this moment. */
    public static List<HeatReader> readers() {
        return List.copyOf(readers);
    }

    /** A reader threw: it isn't asked again. */
    public static void drop(HeatReader reader, Throwable error) {
        if (readers.remove(reader)) {
            ShadersCompanion.LOGGER.warn("Shaders Companion: heat from {} is left out after an error", reader.name(), error);
        }
    }

    /** The game's tags were replaced (any thread): the user's rules may name other blocks now. */
    public static void tagsChanged() {
        changed = true;
    }

    /** Whether blocks may heat otherwise than when this was last asked: whoever kept answers asks again. */
    public static boolean changed() {
        boolean news = changed;
        if (news) {
            changed = false;
            rules = null;
        }
        return news;
    }

    /** Reads the user's file again; returns what to say. */
    public static String reload() {
        read();
        changed = false;
        return "Hot blocks: " + rulesStatus;
    }

    /** For the status line. */
    public static String status() {
        StringBuilder names = new StringBuilder();
        for (HeatReader reader : readers) {
            names.append(names.isEmpty() ? "" : ", ").append(reader.name());
        }
        return FILE + " " + rulesStatus + (names.isEmpty() ? "" : "; asks " + names);
    }

    /** How much a block heats the air, 0 to 255. */
    public static int of(BlockState state) {
        return Math.round(Mth.clamp(heat(state), 0.0F, 1.0F) * 255.0F);
    }

    private static float heat(BlockState state) {
        if (state.isAir()) {
            return 0.0F;
        }
        if (rules == null) {
            read();
        }
        float ruled = by(rules, state);
        if (ruled < 0.0F) {
            ruled = by(builtIn, state);
        }
        if (ruled >= 0.0F) {
            return ruled;
        }
        float liquid = state.getFluidState().isEmpty() ? -1.0F : liquid(Fluids.temperature(state.getFluidState()));
        float known = Math.max(liquid, own(state));
        return known >= 0.0F ? known : Math.max(by(given, state), 0.0F);
    }

    /** What the first rule that fits says, or -1. */
    static float by(Map<Block, List<Rule>> rules, BlockState state) {
        for (Rule rule : rules.getOrDefault(state.getBlock(), List.of())) {
            if (matches(state, rule.states())) {
                return rule.heat();
            }
        }
        return -1.0F;
    }

    /** What a liquid of this temperature (kelvin) gives the air. */
    static float liquid(float kelvin) {
        return Mth.clamp((kelvin - WARM_LIQUID) / (HOT_LIQUID - WARM_LIQUID), 0.0F, 1.0F);
    }

    /** What a block's kind says, mods' own fires, campfires and furnaces included; -1 for any other. */
    private static float own(BlockState state) {
        Block block = state.getBlock();
        if (block instanceof BaseFireBlock) {
            return FIRE;
        }
        if (block instanceof CampfireBlock) {
            return state.getValue(CampfireBlock.LIT) ? CAMPFIRE : 0.0F;
        }
        if (block instanceof AbstractFurnaceBlock) {
            return state.getValue(AbstractFurnaceBlock.LIT) ? FURNACE : 0.0F;
        }
        return block instanceof MagmaBlock ? MAGMA : block == Blocks.LAVA_CAULDRON ? CAULDRON : -1.0F;
    }

    private static boolean matches(BlockState state, Map<String, String> wanted) {
        int found = 0;
        for (Property<?> property : wanted.isEmpty() ? List.<Property<?>>of() : state.getProperties()) {
            String value = wanted.get(property.getName());
            if (value != null && value.equals(valueName(state, property))) {
                found++;
            }
        }
        return found == wanted.size();
    }

    private static <T extends Comparable<T>> String valueName(BlockState state, Property<T> property) {
        return property.getName(state.getValue(property));
    }

    private static void read() {
        Path file = Platform.INSTANCE.configDir().resolve(MaterialRules.RULES_FOLDER).resolve(FILE);
        List<String> problems = new ArrayList<>();
        List<String> lines = List.of();
        try {
            if (Files.isRegularFile(file)) {
                lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            } else {
                Files.createDirectories(file.getParent());
                Files.writeString(file, HEADER, StandardCharsets.UTF_8);
            }
        } catch (IOException e) {
            problems.add(FILE + " can't be read or written: " + e.getMessage());
        }
        rules = parse(lines, problems);
        builtIn = parse(Shaders.text("heat/blocks.txt").lines().toList(), problems);
        List<String> others = new ArrayList<>();
        for (HeatReader reader : readers()) {
            try {
                others.addAll(reader.blocks());
            } catch (RuntimeException | LinkageError e) {
                drop(reader, e);
            }
        }
        // (What is wrong with another mod's settings is for that mod to say)
        given = parse(others, new ArrayList<>());
        rulesStatus = rules.size() + " blocks" + (problems.isEmpty() ? "" : ", " + problems.size() + " problems (see the log)");
        for (String problem : problems) {
            ShadersCompanion.LOGGER.warn("Shaders Companion: {}", problem);
        }
    }

    /** The rules of the user's file by block, a later line before an earlier one; what is wrong goes into {@code problems}. */
    static Map<Block, List<Rule>> parse(List<String> lines, List<String> problems) {
        Map<Block, List<Rule>> found = new HashMap<>();
        for (int i = 0; i < lines.size(); i++) {
            String line = MaterialRules.COMMENT.matcher(lines.get(i)).replaceAll("").strip();
            if (line.isEmpty()) {
                continue;
            }
            String[] words = line.split("\\s+");
            String at = FILE + " line " + (i + 1) + ": ";
            float heat;
            try {
                heat = Float.parseFloat(words[0]);
            } catch (NumberFormatException e) {
                heat = Float.NaN;
            }
            if (!(heat >= 0.0F && heat <= 1.0F) || words.length < 2) {
                problems.add(at + "a rule is a number from 0 to 1, then blocks");
                continue;
            }
            for (int w = 1; w < words.length; w++) {
                String problem = add(found, words[w], heat);
                if (problem != null) {
                    problems.add(at + problem);
                }
            }
        }
        return found;
    }

    /** Adds one target's rule to its blocks; returns what is wrong with it, or null. */
    private static String add(Map<Block, List<Rule>> found, String target, float heat) {
        int bracket = target.indexOf('[');
        String name = bracket < 0 ? target : target.substring(0, bracket);
        Map<String, String> states = new HashMap<>();
        if (bracket >= 0) {
            if (!target.endsWith("]")) {
                return target + " lacks its ]";
            }
            for (String part : target.substring(bracket + 1, target.length() - 1).split(",")) {
                int equals = part.indexOf('=');
                if (equals <= 0) {
                    return target + ": " + part + " isn't name=value";
                }
                states.put(part.substring(0, equals), part.substring(equals + 1));
            }
        }
        try {
            List<Block> blocks = MaterialRules.entries(name, BuiltInRegistries.BLOCK);
            for (Block block : blocks) {
                found.computeIfAbsent(block, b -> new ArrayList<>()).add(0, new Rule(states, heat));
            }
            return blocks.isEmpty() && Platform.INSTANCE.isModLoaded(MaterialRules.mod(name)) ? name + " names no block" : null;
        } catch (RuntimeException e) {
            return name + " is not an id, pattern or #tag (" + e.getMessage() + ")";
        }
    }
}
