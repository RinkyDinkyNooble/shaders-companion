package com.rinkynooble.shaderscompanion.client.material;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.client.gl.PixelTransfer;
import com.rinkynooble.shaderscompanion.client.liquid.Fluids;
import com.rinkynooble.shaderscompanion.client.pack.CompanionTexture;
import com.rinkynooble.shaderscompanion.client.pack.TextureNames;
import com.rinkynooble.shaderscompanion.client.settings.Config;
import com.rinkynooble.shaderscompanion.compat.LevelCalls;
import it.unimi.dsi.fastutil.objects.Object2IntFunction;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.system.MemoryUtil;

/**
 * The material system: a LabPBR material class for every block that should look smooth or metallic (glass, ice,
 * polished stone, metals, gems ...), from the user's overrides ({@code config/shaderscompanion-materials.json} and the
 * {@code .rules} files in {@code config/shaderscompanion}, see {@link MaterialRules}), the tables in the jar (vanilla
 * blocks, tech mods' machines), or, for other modded blocks, inference from the block's sound
 * type, tags and name (sources that disagree give nothing). One class says more than a surface's values: a block of the mirror
 * class gets a mirror view of its own ({@link MirrorSurfaces}), if the pack shows it. The classes reach a shader pack that reads {@code shaderscompanion:material_table} through
 * Iris's block ids: when Iris builds a pipeline's block state to id map, each class goes into the free low bits
 * of Sundial's flag range (ids from 16384), so chunk meshes, the main view, the mod's views and the lattice all carry it.
 * The table holds each class's LabPBR bytes; the pack uses them where the resource pack has no PBR map of its own.
 */
public final class Materials {
    static final int PROTOCOL = 1;
    private static final int TABLE_WIDTH = 512;
    /** The table's name for shader packs: one that binds it reads the classes. */
    static final String TABLE_NAME = "material_table";
    /**
     * The table's second name. A pack that names it beside the first says that it shows the mirror views on blocks of the mirror
     * class too, not only on water and see-through blocks; without it no block gets that class.
     */
    static final String MIRRORS_NAME = "mirror_blocks";
    /** Each class's LabPBR values. */
    private static final CompanionTexture TABLE = new CompanionTexture(null, GL11C.GL_RGBA8, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, GL11C.GL_NEAREST);
    /** Sundial's flag range starts here (bit 14); bits 9-13 are its feature flags, bits 0-8 are free for the class. */
    static final int FLAG_RANGE = 1 << 14;
    static final int CLASS_MASK = 0x1FF;
    private static final String VANILLA = "/assets/shaderscompanion/materials/vanilla.json";
    /**
     * Blocks of tech mods inference can't read: Mekanism's machines sound like stone and have shaped models, Superb
     * Warfare's containers and radar are shaped and drawn by block entity renderers, and Ad Astra's metal blocks have
     * nothing but their sound to tell them from decorative blocks that sound like metal.
     * Blocks of mods that aren't installed are skipped.
     */
    private static final String MODS = "/assets/shaderscompanion/materials/mods.json";

    /** Classes in order (class number = index + 1): name, then LabPBR smoothness, F0 or metal id, porosity (bytes). */
    private static final Object[][] CLASSES = {
            // Perfectly smooth: vanilla glass stays the mirror it is without a specular map
            {"glass", 255, 10, 0},
            {"ice", 235, 5, 0},
            {"gel", 190, 5, 0},
            // Below 128 a dielectric gets a sun sheen but no traced reflection in Sundial-based packs (outside "full
            // reflection"): smooth stone and polished stone are common floors, and a whole floor tracing cost 9 ms of
            // GPU at 1080p in the dev client
            {"polished", 120, 10, 0},
            {"glazed", 200, 10, 0},
            {"concrete", 90, 10, 0},
            {"obsidian", 215, 10, 0},
            {"gem", 220, 43, 0},
            {"iron", 180, 230, 0},
            {"gold", 200, 231, 0},
            {"aluminum", 170, 232, 0},
            {"chrome", 210, 233, 0},
            {"copper", 165, 234, 0},
            {"exposed_copper", 120, 234, 0},
            {"silver", 190, 237, 0},
            {"metal", 140, 255, 0},
            {"dark_metal", 150, 255, 0},
            // Modded blocks that are metal by their sound type alone (no tag, name word or block entity), with the values
            // of the class that sound gives: a pack can tell them apart (Better Blockz gives nearly every block a metal
            // sound, painted tiles and walls included) and light them as something else
            {"sound_metal", 140, 255, 0},
            {"sound_copper", 165, 234, 0},
            {"sound_dark_metal", 150, 255, 0},
            // A glossy coat over its colour (painted vehicles): a dielectric, so the paint keeps its colour and gains a
            // sheen of the world
            {"paint", 170, 10, 0},
            // Blocks with a mirror on them, which the mirror view is drawn for ({@link MirrorSurfaces}): silver. Only tables and
            // rules give it, never inference: other smooth metal keeps the reflections it has
            {"mirror", 250, 237, 0},
    };

    /** The class of blocks with a mirror on them. */
    static final int MIRROR = classNumber("mirror");

    // Inference: names of the classes each source can give
    private static final int GLASS = classNumber("glass");
    private static final int ICE = classNumber("ice");
    private static final int METAL = classNumber("metal");
    private static final int GEM = classNumber("gem");
    private static final Set<Integer> METALS = Set.of(classNumber("iron"), classNumber("gold"), classNumber("aluminum"), classNumber("chrome"),
            classNumber("copper"), classNumber("exposed_copper"), classNumber("silver"), METAL, classNumber("dark_metal"));
    /** The class a metal sound type gives, and the class a block gets when that sound is its only evidence. */
    private static final Map<Integer, Integer> SOUND_CLASSES = Map.of(METAL, classNumber("sound_metal"), classNumber("copper"), classNumber("sound_copper"),
            classNumber("dark_metal"), classNumber("sound_dark_metal"));
    /** Storage block tags (storage_blocks/<name>, {@link LevelCalls#TAG_NAMESPACES}) and the class they give, in this order (the first a block is in wins). */
    static final Map<String, String> STORAGE_TAGS = ordered(
            Map.entry("iron", "iron"), Map.entry("gold", "gold"), Map.entry("copper", "copper"), Map.entry("netherite", "dark_metal"),
            Map.entry("aluminum", "aluminum"), Map.entry("aluminium", "aluminum"), Map.entry("silver", "silver"), Map.entry("platinum", "silver"),
            Map.entry("steel", "metal"), Map.entry("lead", "metal"), Map.entry("tin", "metal"), Map.entry("bronze", "metal"), Map.entry("brass", "metal"),
            Map.entry("nickel", "metal"), Map.entry("zinc", "metal"), Map.entry("osmium", "metal"), Map.entry("invar", "metal"),
            Map.entry("electrum", "gold"), Map.entry("constantan", "copper"), Map.entry("titanium", "metal"), Map.entry("chrome", "chrome"),
            Map.entry("uranium", "metal"), Map.entry("tungsten", "metal"),
            Map.entry("diamond", "gem"), Map.entry("emerald", "gem"), Map.entry("amethyst", "gem"), Map.entry("quartz", "glazed"));
    /** Name words that give a class on their own, and words that need a second source (sound type or tag) to agree. */
    private static final Map<String, String> STRONG_WORDS = Map.ofEntries(
            Map.entry("glass", "glass"), Map.entry("ice", "ice"), Map.entry("steel", "metal"), Map.entry("marble", "glazed"),
            Map.entry("glazed", "glazed"), Map.entry("quartz", "glazed"), Map.entry("polished", "polished"), Map.entry("obsidian", "obsidian"),
            Map.entry("chrome", "chrome"), Map.entry("aluminum", "aluminum"), Map.entry("aluminium", "aluminum"), Map.entry("titanium", "metal"));
    private static final Map<String, String> WEAK_WORDS = Map.ofEntries(
            Map.entry("iron", "iron"), Map.entry("gold", "gold"), Map.entry("golden", "gold"), Map.entry("copper", "copper"),
            Map.entry("silver", "silver"), Map.entry("platinum", "silver"), Map.entry("metal", "metal"), Map.entry("metallic", "metal"),
            Map.entry("lead", "metal"), Map.entry("tin", "metal"), Map.entry("bronze", "metal"), Map.entry("brass", "metal"), Map.entry("tungsten", "metal"),
            Map.entry("plate", "metal"), Map.entry("sheet", "metal"), Map.entry("tile", "glazed"), Map.entry("tiles", "glazed"),
            Map.entry("ceramic", "glazed"), Map.entry("porcelain", "glazed"), Map.entry("concrete", "concrete"), Map.entry("smooth", "polished"),
            Map.entry("exposed", "exposed_copper"));
    /**
     * Name words that rule a block out: ores and raw materials look like stone; plants and items are not surfaces;
     * weathered and oxidized copper are rough (the vanilla table leaves them out too).
     */
    private static final Set<String> EXCLUDED_WORDS = Set.of("ore", "raw", "sandstone", "nugget", "dust", "crop", "sapling", "leaves", "flower", "bush",
            "weathered", "oxidized");
    /**
     * Name words for rough materials, which overrule a block's sound type: a mod that gives all its blocks one sound
     * (Better Blockz: metal) names its stone ones stone. A strong name word or a tag still counts.
     */
    private static final Set<String> ROUGH_WORDS = Set.of("stone", "cobblestone", "cobble", "rock", "brick", "bricks", "plank", "planks", "wood", "log",
            "wool", "carpet", "dirt", "sand", "gravel", "clay", "terracotta", "mud", "moss");

    public static String status = "no shader pack has asked for it";
    /** The blocks that have their class from a table or a rule. */
    private static final Set<Block> named = Collections.newSetFromMap(new IdentityHashMap<>());
    /** The problems in the tables and rules the log has (null: none were looked for yet). */
    private static List<String> reported;

    private Materials() {
    }

    @SafeVarargs
    private static Map<String, String> ordered(Map.Entry<String, String>... entries) {
        Map<String, String> map = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : entries) {
            map.put(entry.getKey(), entry.getValue());
        }
        return Collections.unmodifiableMap(map);
    }

    /**
     * The class a block state carries in a pipeline's block state to id map (the block ids chunk meshes and the mod's
     * views are drawn with), 0 for none: what the lattice stores, so a pack reads the same class everywhere.
     */
    public static int classOf(Object2IntMap<BlockState> ids, BlockState state) {
        if (ids == null) {
            return 0;
        }
        int id = ids.getOrDefault(state, -1);
        return id >= FLAG_RANGE ? id & CLASS_MASK : 0;
    }

    /** Whether a block state has the mirror class in a pipeline's block state to id map. */
    public static boolean isMirror(Object2IntMap<BlockState> ids, BlockState state) {
        return classOf(ids, state) == MIRROR;
    }

    /** Whether a pack's id takes a class in its low bits: an id in the flag range that doesn't carry one yet. */
    static boolean takesClass(int id) {
        return id >= FLAG_RANGE && (id & CLASS_MASK) == 0;
    }

    /**
     * A pipeline's entity or item id map with classes in: a key with a class gets the pack's id with the class in its low
     * bits when the id {@link #takesClass}, the pack's other ids as they are, and {@code 16384 | class} when the pack
     * doesn't list the key; keys without a class read the pack's map.
     */
    static <K> Object2IntFunction<K> withClasses(Object2IntFunction<K> packIds, Object2IntFunction<K> classes) {
        Object2IntMap<K> listed = packIds instanceof Object2IntMap<K> map ? map : null;
        return new Object2IntFunction<>() {
            @Override
            public int getInt(Object key) {
                int material = classes.getInt(key);
                if (material <= 0) {
                    return packIds.getInt(key);
                }
                if (listed != null && listed.containsKey(key)) {
                    int id = listed.getInt(key);
                    return takesClass(id) ? id | material : id;
                }
                return FLAG_RANGE | material;
            }

            /** Iris asks whether the pack lists a converting zombie villager. */
            @Override
            public boolean containsKey(Object key) {
                return classes.getInt(key) > 0 || packIds.containsKey(key);
            }

            @Override
            public int defaultReturnValue() {
                return packIds.defaultReturnValue();
            }
        };
    }

    /** Whether a table or a rule gave this block its class in the pipeline's ids, not the mod's own inference. */
    static boolean named(Block block) {
        return named.contains(block);
    }

    static int classNumber(String name) {
        for (int i = 0; i < CLASSES.length; i++) {
            if (CLASSES[i][0].equals(name)) {
                return i + 1;
            }
        }
        throw new IllegalArgumentException("No material class " + name);
    }

    static String className(int material) {
        return (String) CLASSES[material - 1][0];
    }

    /** The table's texels: texel 0 the header (42, 42, protocol, 0), texel c class c's LabPBR bytes and 255. */
    private static ByteBuffer tableTexels() {
        ByteBuffer texels = MemoryUtil.memCalloc(TABLE_WIDTH * 4);
        texels.put(0, (byte) 42).put(1, (byte) 42).put(2, (byte) PROTOCOL);
        for (int i = 0; i < CLASSES.length; i++) {
            int at = (i + 1) * 4;
            texels.put(at, (byte) (int) (Integer) CLASSES[i][1]).put(at + 1, (byte) (int) (Integer) CLASSES[i][2])
                    .put(at + 2, (byte) (int) (Integer) CLASSES[i][3]).put(at + 3, (byte) 255);
        }
        return texels;
    }

    public static void name(TextureNames names) {
        names.flat(TABLE_NAME, TABLE);
        names.flat(MIRRORS_NAME, TABLE);
    }

    /** At startup (render thread): the table, which never changes. */
    public static void allocate() {
        TABLE.allocate(TABLE_WIDTH, 1);
        ByteBuffer texels = tableTexels();
        try (PixelTransfer transfer = PixelTransfer.bind2D(TABLE.glId())) {
            GL11C.glTexSubImage2D(GL11C.GL_TEXTURE_2D, 0, 0, 0, TABLE_WIDTH, 1, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, texels);
        } finally {
            MemoryUtil.memFree(texels);
        }
    }

    /** No classes for the pipeline in use, and why. */
    static void none(String why) {
        named.clear();
        ItemMaterials.clear();
        EntityMaterials.clear();
        status = why;
    }

    /**
     * Puts the classes into a pipeline's block ids, and works out the items' and entities' ({@link PipelineIds}). {@code mirrors}:
     * the pack names {@link #MIRRORS_NAME}.
     */
    static void mergeInto(Object2IntMap<BlockState> ids, boolean tagsThere, boolean mirrors) {
        none("turned off in the config");
        if (!Config.ENABLED.get() || !Config.MATERIALS.get()) {
            return;
        }
        try {
            merge(ids, tagsThere, mirrors);
        } catch (Throwable t) {
            status = "stopped after an error: " + t;
            ShadersCompanion.LOGGER.error("Shaders Companion couldn't give blocks their material classes", t);
        }
    }

    private static void merge(Object2IntMap<BlockState> ids, boolean tagsThere, boolean mirrors) {
        long start = System.nanoTime();
        List<String> problems = new ArrayList<>();
        List<MaterialRules.Rule> user = MaterialRules.user(problems);
        // Liquids take no class, whatever a rule says: the fluid table gives modded ones their ids
        Set<Block> liquids = liquidBlocks();
        Function<Block, String> refusal = block -> liquids.contains(block) ? "liquids take no class; fluids.txt says how they look" : null;
        Reference2IntOpenHashMap<Block> fixed = new Reference2IntOpenHashMap<>();
        MaterialRules.apply(MaterialRules.resource(VANILLA, MaterialRules.Kind.BLOCK, "the vanilla table", problems), MaterialRules.Kind.BLOCK,
                BuiltInRegistries.BLOCK, fixed, refusal, tagsThere, problems);
        // The mod table's mirrors are part of larger models (a wall unit), so they count only where LabPBR maps tell mirror from
        // frame; a rule of the user's is taken at its word
        List<MaterialRules.Rule> mods = withoutMirrors(MaterialRules.resource(MODS, MaterialRules.Kind.BLOCK, "the mod table", problems),
                block -> mirrors && MirrorSurfaces.marked(block));
        int fromMods = MaterialRules.apply(mods, MaterialRules.Kind.BLOCK, BuiltInRegistries.BLOCK, fixed, refusal, tagsThere, problems);
        int overrides = MaterialRules.apply(withoutMirrors(user, block -> mirrors), MaterialRules.Kind.BLOCK, BuiltInRegistries.BLOCK, fixed, refusal,
                tagsThere, problems);
        Given given = giveClasses(ids, fixed, liquids);
        int unlit = markUnlit(ids);
        status = String.format("%d blocks (%d block states) given a class: %d from the tables (%d from the mod table%s), %d inferred (%d by their sound alone)%s; %d states kept the pack's own id; %d other unlisted states marked as giving no light; %.0f ms",
                given.fixed + given.inferred, given.states, given.fixed, fromMods, overrides > 0 ? ", " + overrides + " overrides" : "", given.inferred, given.soundOnly,
                given.mirrors > 0 ? ", " + given.mirrors + " with mirrors" : "", given.skipped, unlit, (System.nanoTime() - start) / 1.0e6);
        try {
            ItemMaterials.build(problems, user, tagsThere);
            status += "; " + ItemMaterials.status;
        } catch (Throwable t) {
            status += "; items stopped after an error: " + t;
            ShadersCompanion.LOGGER.error("Shaders Companion couldn't give items their material classes", t);
        }
        try {
            EntityMaterials.build(problems, user, tagsThere);
            status += "; " + EntityMaterials.status;
        } catch (Throwable t) {
            status += "; entities stopped after an error: " + t;
            ShadersCompanion.LOGGER.error("Shaders Companion couldn't give entities their material classes", t);
        }
        status += problems.isEmpty() ? "" : "; " + problems.size() + " problems in the tables and rules (see the log)";
        report(problems);
    }

    /**
     * Block rules without those that give the mirror class to blocks {@code allowed} leaves out: such a rule counts as if it
     * weren't there, and says nothing of other classes.
     */
    static List<MaterialRules.Rule> withoutMirrors(List<MaterialRules.Rule> rules, Predicate<Block> allowed) {
        List<MaterialRules.Rule> kept = new ArrayList<>(rules.size());
        for (MaterialRules.Rule rule : rules) {
            if (rule.kind() != MaterialRules.Kind.BLOCK || rule.material() != MIRROR || allowed(rule.target(), allowed)) {
                kept.add(rule);
            }
        }
        return kept;
    }

    /** Whether every block a rule names may have the mirror class; a name that can't be read is left for the rules to report. */
    private static boolean allowed(String target, Predicate<Block> allowed) {
        try {
            return MaterialRules.entries(target, BuiltInRegistries.BLOCK).stream().allMatch(allowed);
        } catch (RuntimeException e) {
            return true;
        }
    }

    /** What {@link #giveClasses} counts, for the status. */
    private static final class Given {
        /** Blocks whose class a table or rule says, and blocks whose class was inferred (of those, by their sound alone). */
        private int fixed;
        private int inferred;
        private int soundOnly;
        /** Blocks of the mirror class. */
        private int mirrors;
        /** Block states with a class, and those that kept an id of the pack's that takes none. */
        private int states;
        private int skipped;
    }

    /** Gives every block its class: the {@code fixed} one, or for a mod's block the one its look and sound say. */
    private static Given giveClasses(Object2IntMap<BlockState> ids, Reference2IntOpenHashMap<Block> fixed, Set<Block> liquids) {
        Given given = new Given();
        InferredMaterials.clear(MaterialRules.Kind.BLOCK);
        for (Map.Entry<ResourceKey<Block>, Block> entry : BuiltInRegistries.BLOCK.entrySet()) {
            Block block = entry.getValue();
            String key = LevelCalls.id(entry.getKey());
            if (liquids.contains(block)) {
                continue;
            }
            boolean isFixed = fixed.containsKey(block);
            int material = isFixed ? fixed.getInt(block) : key.startsWith("minecraft:") ? 0 : infer(block, key);
            int states = material <= 0 ? 0 : giveClass(ids, block, material, isFixed, given);
            if (states == 0) {
                continue;
            }
            given.states += states;
            given.mirrors += material == MIRROR ? 1 : 0;
            if (isFixed) {
                named.add(block);
                given.fixed++;
            } else {
                given.inferred++;
                given.soundOnly += SOUND_CLASSES.containsValue(material) ? 1 : 0;
                InferredMaterials.add(MaterialRules.Kind.BLOCK, key, material);
            }
        }
        return given;
    }

    /** Gives a block's states a class; returns how many took it. */
    private static int giveClass(Object2IntMap<BlockState> ids, Block block, int material, boolean isFixed, Given given) {
        int states = 0;
        for (BlockState state : block.getStateDefinition().getPossibleStates()) {
            int id = ids.getOrDefault(state, -1);
            if (id < 0) {
                // Unlisted blocks without collision are left to the pack's own plant detection
                if (isFixed || !hasNoCollision(state)) {
                    ids.put(state, FLAG_RANGE | material);
                    states++;
                }
            } else if (takesClass(id)) {
                ids.put(state, id | material);
                states++;
            } else {
                given.skipped++;
            }
        }
        return states;
    }

    /**
     * Gives the other block states the pack doesn't list {@link #FLAG_RANGE} (no class, no flags) when they give no light;
     * returns how many. Sundial's modded light detection makes an unlisted block glow where a pixel has full block light,
     * and a face pointing at a light-15 block (a lamp beside a glass pane: the pane's far face, seen through it) samples
     * the lamp's cell and has it too. With an id these faces stay unlit by it; real modded lights stay unlisted and glow.
     * Plants stay unlisted for the pack's plant detection.
     */
    private static int markUnlit(Object2IntMap<BlockState> ids) {
        int unlit = 0;
        for (Map.Entry<ResourceKey<Block>, Block> entry : BuiltInRegistries.BLOCK.entrySet()) {
            Block block = entry.getValue();
            if (plantLike(block, LevelCalls.id(entry.getKey()))) {
                continue;
            }
            for (BlockState state : block.getStateDefinition().getPossibleStates()) {
                if (ids.getOrDefault(state, -1) < 0 && state.getLightEmission() == 0 && !hasNoCollision(state)) {
                    ids.put(state, FLAG_RANGE);
                    unlit++;
                }
            }
        }
        return unlit;
    }

    /**
     * Every new pipeline comes through here (a dimension change, a change in the pack's menu): the log has the numbers once
     * and when something changed, the lists are in a file of their own.
     */
    private static void report(List<String> problems) {
        boolean news = !problems.equals(reported);
        if (InferredMaterials.save() || news) {
            ShadersCompanion.LOGGER.info("Shaders Companion materials: {}; what was inferred is listed in config/{}/{}", status, MaterialRules.RULES_FOLDER, InferredMaterials.FILE);
        } else {
            ShadersCompanion.LOGGER.debug("Shaders Companion materials: {}", status);
        }
        if (news) {
            reported = problems;
            for (String problem : problems) {
                ShadersCompanion.LOGGER.warn("Shaders Companion materials: {}", problem);
            }
        }
    }

    /** Every liquid's block (the block its fluid places), as {@link Fluids} finds them. */
    private static Set<Block> liquidBlocks() {
        Set<Block> blocks = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Fluid fluid : BuiltInRegistries.FLUID) {
            try {
                Block block = fluid.defaultFluidState().createLegacyBlock().getBlock();
                if (block != Blocks.AIR) {
                    blocks.add(block);
                }
            } catch (RuntimeException | LinkageError t) {
                // A fluid without a block that can be made here: nothing to leave out
            }
        }
        return blocks;
    }

    /** A modded block's class from its sound type, tags and name, or 0 when they say too little or disagree. */
    static int infer(Block block, String key) {
        String[] words = words(key);
        for (String word : words) {
            if (EXCLUDED_WORDS.contains(word)) {
                return 0;
            }
        }
        BlockState state = block.defaultBlockState();
        int sound = soundClass(state.getSoundType());
        // A block that gives light is a lamp, whatever it sounds like (glowstone, sea lanterns and modded light panels
        // sound like glass); and a rough material's name overrules the sound
        boolean rough = false;
        for (String word : words) {
            rough |= ROUGH_WORDS.contains(word);
        }
        if (rough || state.getLightEmission() > 0) {
            sound = 0;
        }
        int tag = tagClass(state);
        int strongName = 0;
        int weakName = 0;
        for (String word : words) {
            if (strongName == 0 && STRONG_WORDS.containsKey(word)) {
                strongName = classNumber(STRONG_WORDS.get(word));
            }
            if (weakName == 0 && WEAK_WORDS.containsKey(word)) {
                weakName = classNumber(WEAK_WORDS.get(word));
            }
        }
        int name = strongName != 0 ? strongName : weakName;
        // Every source that speaks must agree on the family (glass and ice, the metals, the rest one by one)
        int[] sources = {sound, tag, name};
        int chosen = 0;
        for (int source : sources) {
            if (source == 0) {
                continue;
            }
            if (chosen != 0 && family(chosen) != family(source)) {
                return 0;
            }
            // The most specific source wins inside a family: name over tag over sound
            chosen = source;
        }
        if (chosen == 0) {
            return 0;
        }
        // A full cube is one material: its sound type, a tag or a strong name word is enough. A shaped block (furniture,
        // lamps, fittings) mixes materials in one model, and its sound names only one of them (Modern Furniture's desk
        // lamps sound like glass, its bathtub and whiteboard like metal): it needs a tag, or its sound and name to agree.
        boolean enough = isFullCube(state) ? sound != 0 || tag != 0 || strongName != 0 : tag != 0 || sound != 0 && name != 0;
        if (!enough) {
            return 0;
        }
        // Metal by its sound alone gets that sound's own class, which a pack may light as something else; a block with a
        // block entity (a machine, a charging station) keeps the metal class
        if (tag == 0 && name == 0 && family(sound) == METAL && !(block instanceof EntityBlock)) {
            return SOUND_CLASSES.getOrDefault(sound, chosen);
        }
        return chosen;
    }

    private static boolean isFullCube(BlockState state) {
        try {
            return Block.isShapeFullBlock(state.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO));
        } catch (Throwable t) {
            // A block whose shape needs a real world: not known to be a full cube
            return false;
        }
    }

    private static int family(int material) {
        if (material == GLASS || material == ICE) {
            return GLASS;
        }
        return METALS.contains(material) ? METAL : material;
    }

    private static int soundClass(SoundType sound) {
        if (sound == SoundType.GLASS) {
            return GLASS;
        }
        if (sound == SoundType.METAL || sound == SoundType.ANVIL || sound == SoundType.CHAIN || sound == SoundType.LANTERN) {
            return METAL;
        }
        if (sound == SoundType.COPPER) {
            return classNumber("copper");
        }
        if (sound == SoundType.NETHERITE_BLOCK) {
            return classNumber("dark_metal");
        }
        if (sound == SoundType.AMETHYST) {
            return GEM;
        }
        return 0;
    }

    private static int tagClass(BlockState state) {
        if (tagged(state, "glass") || tagged(state, "glass_blocks") || tagged(state, "glass_panes")) {
            return GLASS;
        }
        if (state.is(BlockTags.ICE)) {
            return ICE;
        }
        for (Map.Entry<String, String> entry : STORAGE_TAGS.entrySet()) {
            if (tagged(state, "storage_blocks/" + entry.getKey())) {
                return classNumber(entry.getValue());
            }
        }
        return 0;
    }

    /** Whether a block is in one of the tags mods share ({@link LevelCalls#TAG_NAMESPACES}). */
    private static boolean tagged(BlockState state, String path) {
        for (String namespace : LevelCalls.TAG_NAMESPACES) {
            if (state.is(LevelCalls.tag(Registries.BLOCK, namespace + ":" + path))) {
                return true;
            }
        }
        return false;
    }

    /** The words of an id's name (without its mod). */
    private static String[] words(String id) {
        return id.substring(id.indexOf(':') + 1).toLowerCase(Locale.ROOT).split("_");
    }

    /** Plants by sound or name (some have collision, and the pack's plant detection needs them unlisted). */
    static boolean plantLike(Block block, String key) {
        SoundType sound = block.defaultBlockState().getSoundType();
        if (sound == SoundType.GRASS || sound == SoundType.CROP || sound == SoundType.SWEET_BERRY_BUSH || sound == SoundType.VINE
                || sound == SoundType.CAVE_VINES || sound == SoundType.HANGING_ROOTS || sound == SoundType.ROOTS || sound == SoundType.NETHER_SPROUTS
                || sound == SoundType.AZALEA || sound == SoundType.FLOWERING_AZALEA || sound == SoundType.SPORE_BLOSSOM || sound == SoundType.SMALL_DRIPLEAF
                || sound == SoundType.BIG_DRIPLEAF || sound == SoundType.PINK_PETALS || sound == SoundType.BAMBOO_SAPLING || sound == SoundType.CHERRY_SAPLING
                || sound == SoundType.WET_GRASS || sound == SoundType.LILY_PAD) {
            return true;
        }
        for (String word : words(key)) {
            if (word.equals("sapling") || word.equals("crop") || word.equals("crops") || word.equals("flower") || word.equals("bush") || word.equals("leaves")
                    || word.equals("plant") || word.equals("vine") || word.equals("vines") || word.equals("grass")) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasNoCollision(BlockState state) {
        try {
            return state.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty();
        } catch (Throwable t) {
            // A block whose shape needs a real world: leave it alone
            return true;
        }
    }
}
