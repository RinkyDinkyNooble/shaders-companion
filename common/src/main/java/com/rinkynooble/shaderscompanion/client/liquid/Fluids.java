package com.rinkynooble.shaderscompanion.client.liquid;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.client.game.BlockModels;
import com.rinkynooble.shaderscompanion.client.game.ClientCalls;
import com.rinkynooble.shaderscompanion.client.gl.PixelTransfer;
import com.rinkynooble.shaderscompanion.client.pack.CompanionTexture;
import com.rinkynooble.shaderscompanion.client.pack.Feature;
import com.rinkynooble.shaderscompanion.client.pack.PackOptions;
import com.rinkynooble.shaderscompanion.client.pack.TextureDemand;
import com.rinkynooble.shaderscompanion.client.pack.TextureNames;
import com.rinkynooble.shaderscompanion.client.settings.Config;
import com.rinkynooble.shaderscompanion.platform.ClientPlatform;
import com.rinkynooble.shaderscompanion.platform.Liquid;
import com.rinkynooble.shaderscompanion.platform.Platform;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import java.io.IOException;
import java.nio.FloatBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.system.MemoryUtil;

/**
 * Liquids for shader packs (API.md, "Fluid table"): every liquid gets a slot, and the table texture holds each slot's
 * look (colour, fog seen from inside, glow, heat, thickness, waves, drops on the screen) and which liquid the camera is
 * in or last left. The values come from the liquid itself (its viscosity, density, temperature and light,
 * its texture's colour and tint, the fog colour and distance it gives the game: {@link Liquid}) and from the user's
 * {@code config/shaderscompanion/fluids.txt}. When Iris makes a pipeline's block state to id map and its pack reads
 * the table, the liquid blocks the pack doesn't list get {@link #ID_BASE} plus their slot, so a pack can tell modded
 * liquids apart, where Iris would give them all -1 and its {@code isEyeInWater} 0 (air).
 */
public final class Fluids {
    private static final int PROTOCOL = 1;
    /** The table's name for shader packs: one that binds it reads the liquids. */
    public static final String TABLE_NAME = "fluid_table";
    /** Slots, 0 meaning none: the table's width. */
    static final int SLOTS = 256;
    /** The camera row, four rows of values per slot, and the drops on the lens ({@link LensDrops}, rows 5 to 31). */
    static final int ROWS = 32;
    static final int SLOT_ROWS = 4;
    /** Block ids of unlisted liquid blocks: this plus the slot, in Sundial's special range (8192-9999), which leaves it unused. */
    public static final int ID_BASE = 9472;
    static final int WATER = 1;
    static final int LAVA = 2;
    private static final Fluid WATER_FLUID = net.minecraft.world.level.material.Fluids.WATER;
    private static final Fluid LAVA_FLUID = net.minecraft.world.level.material.Fluids.LAVA;
    /** Looks: clear like water, molten (a glowing crust), thick (opaque and glossy). */
    static final int LOOK_WATER = 0;
    static final int LOOK_MOLTEN = 1;
    static final int LOOK_THICK = 2;
    private static final String[] LOOKS = {"water", "molten", "thick"};
    /**
     * From this temperature (kelvin) a liquid that gives light looks molten unless told otherwise. Heat alone isn't
     * enough: mods give acids and fuels any temperature. A molten one without light is told by its name.
     */
    private static final float MOLTEN_HEAT = 900.0F;
    /** Where the loader's liquids aren't read. */
    private static final float LAVA_KELVIN = 1300.0F;
    private static final float WATER_KELVIN = 300.0F;
    private static final List<String> MOLTEN_NAMES = List.of("lava", "magma", "molten");
    private static final String FILE = "fluids.txt";
    /** The pack's drops on the screen and its _AMOUNT and _SIZE sliders: the mod simulates drops while it is on. */
    private static final String DROPS_OPTION = "LENS_DROPS";
    private static final String HEADER = """
            # Shaders Companion: how liquids look in a shader pack that reads the mod's fluid table (ABZA Shader's "Modded liquids").
            # One liquid per line: its id, then any of these settings. Settings left out keep the values the mod reads from the liquid itself.
            #   tint=#rrggbb    colour of its surface and of its drops on the screen
            #   fog=#rrggbb     colour you see while inside it
            #   sight=8         how far you see while inside it, in blocks
            #   glow=0.0        how much it glows, 0 to 1
            #   heat=300        temperature in kelvin; from 900 a liquid that glows looks molten, and its drops glow and cool
            #   viscosity=1.0   how thick it is, times water: thicker liquids have slower, smaller waves, and drops that slide slower and stay longer
            #   waves=1.0       wave height, 0 (still) to 2
            #   drops=on        drops on the screen after you leave it (on or off)
            #   look=auto       water (clear, reflects like water), molten (a glowing crust), thick (opaque and glossy), or auto (by its heat, its glow and whether you can see through it)
            # Water and lava are set in the shader pack's own menu. Changes take effect when the shader pack is next loaded (Apply in its menu).
            # Each liquid the mod finds is added below once, commented out, with the values it read: remove the # to change them.
            """;

    private static final TextureDemand demand = new TextureDemand();
    /** Each liquid's look and the camera's liquid. */
    private static final CompanionTexture TABLE = new CompanionTexture(demand, GL30C.GL_RGBA32F, GL11C.GL_RGBA, GL11C.GL_FLOAT, GL11C.GL_NEAREST);
    private static final Feature feature = new Feature("Adaptive Fluids", null, demand, Fluids::unlink);
    /** The slots' values (rows 1 to 4), set when a pipeline is built and uploaded on the next frame. */
    private static float[] tableRows;
    private static boolean uploadPending;
    /** The last build threw, so there is no table until another one works ({@link #due}). */
    private static boolean buildFailed;
    /** The liquids' own fog couldn't be read when the table was built. */
    private static boolean fogsUnread;
    /** The liquids the mod loader knows (none where it doesn't say), and which one each fluid belongs to; null before they are first asked for. */
    private static List<Liquid> liquids;
    private static final Map<Fluid, Liquid> byFluid = new LinkedHashMap<>();
    private static final Map<Liquid, Integer> slots = new IdentityHashMap<>();
    private static final List<Entry> entries = new ArrayList<>();
    private static FloatBuffer cameraRow;
    private static int frame;
    private static int cameraSlot;
    private static long enteredNanos;
    private static int lastSlot;
    private static long leftNanos;
    private static float lastSeconds;
    static String status = "no shader pack has asked for it";
    /** What the log has (null: nothing yet), and the liquids it names as unreadable. */
    private static String reported;
    private static final Set<String> unreadable = new HashSet<>();

    private Fluids() {
    }

    public static void name(TextureNames names) {
        names.flat(TABLE_NAME, TABLE);
    }

    public static void allocate() {
        TABLE.allocate(SLOTS, ROWS);
    }

    /** One liquid's slot and look. Colours are linear. */
    static final class Entry {
        final int slot;
        final String id;
        final float[] tint = new float[3];
        float opacity;
        final float[] fog = new float[3];
        float sight;
        float glow;
        float heat;
        float viscosity;
        float density;
        float waves = 1.0F;
        boolean drops = true;
        /** -1: decided by heat and opacity. */
        int look = -1;

        Entry(int slot, String id) {
            this.slot = slot;
            this.id = id;
        }

        int resolvedLook() {
            if (this.look >= 0) {
                return this.look;
            }
            boolean molten = this.heat >= MOLTEN_HEAT && (this.glow > 0.0F || MOLTEN_NAMES.stream().anyMatch(name(this.id)::contains));
            return molten ? LOOK_MOLTEN : this.opacity < 0.95F ? LOOK_WATER : LOOK_THICK;
        }

        boolean molten() {
            return this.resolvedLook() == LOOK_MOLTEN;
        }

        /** The table's temperature: packs take a liquid (and its drops) from MOLTEN_HEAT on for a glowing one. */
        float shownHeat() {
            return this.molten() ? this.heat : Math.min(this.heat, MOLTEN_HEAT - 1.0F);
        }

        String line() {
            return String.format(Locale.ROOT, "%s tint=%s fog=%s sight=%s glow=%s heat=%d viscosity=%s waves=%s drops=%s look=%s", this.id, hex(this.tint),
                    hex(this.fog), number(this.sight), number(this.glow), Math.round(this.heat), number(this.viscosity), number(this.waves), this.drops ? "on" : "off",
                    this.look < 0 ? "auto" : LOOKS[this.look]);
        }
    }

    /** Gives liquids their slots, and their ids in a pipeline's block ids. */
    public static void mergeInto(Object2IntMap<BlockState> ids) {
        if (!Config.ENABLED.get() || !Config.FLUIDS.get()) {
            none("turned off in the config");
            return;
        }
        if (!feature.run(() -> build(ids))) {
            none("no table");
            buildFailed = true;
        }
    }

    /** Whether the table couldn't be built and may be tried again now. */
    public static boolean due() {
        return buildFailed && !feature.failing();
    }

    /** No table for the pipeline in use, and why: no slots, nothing to upload (the next frame unlinks it), no liquid the camera is in or left. */
    public static void none(String why) {
        status = why;
        buildFailed = false;
        slots.clear();
        entries.clear();
        tableRows = null;
        uploadPending = false;
        cameraSlot = 0;
        lastSlot = 0;
    }

    private static void build(Object2IntMap<BlockState> ids) {
        long start = System.nanoTime();
        buildFailed = false;
        slots.clear();
        entries.clear();
        if (liquids().isEmpty()) {
            none("liquids aren't read on this version of Minecraft yet");
            return;
        }
        add(liquid(WATER_FLUID));
        add(liquid(LAVA_FLUID));
        int skipped = 0;
        int broken = 0;
        for (Liquid liquid : otherLiquids()) {
            if (entries.size() >= SLOTS - 1) {
                skipped++;
                continue;
            }
            try {
                add(liquid);
            } catch (RuntimeException | LinkageError t) {
                broken++;
                warn("left out of the table after an error:", liquid.id(), t);
            }
        }
        List<String> problems = new ArrayList<>();
        readUserFile(problems);
        String given = giveIds(ids);
        tableRows = rows();
        uploadPending = true;
        status = String.format("%d liquids in the table, %s%s%s", entries.size(), given,
                skipped > 0 ? ", " + skipped + " left out (the table is full)" : "", broken > 0 ? ", " + broken + " left out after an error (see the log)" : "")
                + (problems.isEmpty() ? "" : "; " + problems.size() + " problems in " + FILE + " (see the log)");
        // Every new pipeline comes through here: the log has it once, and again when it changed
        String report = status + problems;
        if (!report.equals(reported)) {
            reported = report;
            ShadersCompanion.LOGGER.info("Shaders Companion fluids: {}", status);
            for (String problem : problems) {
                ShadersCompanion.LOGGER.warn("Shaders Companion fluids: {}", problem);
            }
        }
        status += String.format("; %.0f ms", (System.nanoTime() - start) / 1.0e6);
    }

    /**
     * The liquids but water and lava, by name, so slots stay put between runs with the same mods; those that can lie in the
     * world before those that are only ever in tanks, in case there are more than slots.
     */
    private static List<Liquid> otherLiquids() {
        Liquid water = liquid(WATER_FLUID);
        Liquid lava = liquid(LAVA_FLUID);
        Set<Liquid> placeable = new HashSet<>();
        List<Liquid> others = new ArrayList<>();
        for (Liquid liquid : liquids()) {
            if (liquid != water && liquid != lava) {
                others.add(liquid);
                if (placeable(liquid)) {
                    placeable.add(liquid);
                }
            }
        }
        others.sort(Comparator.comparing((Liquid liquid) -> !placeable.contains(liquid)).thenComparing(liquid -> name(liquid.id())).thenComparing(Liquid::id));
        return others;
    }

    /** Gives every state of a modded liquid's block that the pack doesn't list its slot's id; how many, for the status. */
    private static String giveIds(Object2IntMap<BlockState> ids) {
        int blocks = 0;
        int states = 0;
        Set<Block> done = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        for (Map.Entry<Fluid, Liquid> e : byFluid.entrySet()) {
            Fluid fluid = e.getKey();
            Integer slot = slots.get(e.getValue());
            if (slot == null || slot == WATER || slot == LAVA) {
                continue;
            }
            Block block;
            try {
                block = fluid.defaultFluidState().createLegacyBlock().getBlock();
            } catch (RuntimeException | LinkageError t) {
                warn("no block for the fluid", fluidId(fluid), t);
                continue;
            }
            if (block == Blocks.AIR || !done.add(block)) {
                continue;
            }
            int given = 0;
            for (BlockState state : block.getStateDefinition().getPossibleStates()) {
                if (ids.getOrDefault(state, -1) < 0) {
                    ids.put(state, ID_BASE + slot);
                    given++;
                }
            }
            blocks += given > 0 ? 1 : 0;
            states += given;
        }
        return blocks + " modded liquid blocks (" + states + " states) given ids";
    }

    private static List<Liquid> liquids() {
        if (liquids == null) {
            liquids = ClientPlatform.INSTANCE.liquids();
            for (Liquid liquid : liquids) {
                for (Fluid fluid : liquid.fluids()) {
                    byFluid.put(fluid, liquid);
                }
            }
        }
        return liquids;
    }

    /** The liquid a fluid belongs to, or null. */
    private static Liquid liquid(Fluid fluid) {
        liquids();
        return byFluid.get(fluid);
    }

    private static String fluidId(Fluid fluid) {
        return BuiltInRegistries.FLUID.getKey(fluid).toString();
    }

    /** An id without its mod. */
    private static String name(String id) {
        return id.substring(id.indexOf(':') + 1);
    }

    /** A liquid that can't be read: logged once, though every new pipeline tries again. */
    private static void warn(String what, String id, Throwable error) {
        if (unreadable.add(id)) {
            ShadersCompanion.LOGGER.warn("Shaders Companion fluids: {} {}", what, id, error);
        }
    }

    /** Whether one of a liquid's fluids has a block. */
    private static boolean placeable(Liquid liquid) {
        for (Fluid fluid : liquid.fluids()) {
            try {
                if (fluid.defaultFluidState().createLegacyBlock().getBlock() != Blocks.AIR) {
                    return true;
                }
            } catch (RuntimeException | LinkageError t) {
                // Said where its block gets its ids
            }
        }
        return false;
    }

    /** Whether a liquid is drawn see-through (in the translucent layer): its still fluid is. */
    private static boolean clear(Liquid liquid) {
        Fluid still = null;
        for (Fluid fluid : liquid.fluids()) {
            try {
                if (still == null || fluid.isSource(fluid.defaultFluidState())) {
                    still = fluid;
                }
            } catch (RuntimeException | LinkageError t) {
                warn("can't read the fluid", fluidId(fluid), t);
            }
        }
        return still != null && ClientCalls.isTranslucent(still.defaultFluidState());
    }

    /** The table's rows 1 to 4. */
    private static float[] rows() {
        float[] rows = new float[SLOTS * SLOT_ROWS * 4];
        for (Entry entry : entries) {
            put(rows, 0, entry.slot, entry.tint[0], entry.tint[1], entry.tint[2], entry.opacity);
            put(rows, 1, entry.slot, entry.fog[0], entry.fog[1], entry.fog[2], entry.sight);
            put(rows, 2, entry.slot, entry.glow, entry.shownHeat(), entry.viscosity, entry.waves);
            put(rows, 3, entry.slot, entry.resolvedLook(), entry.drops ? 1 : 0, entry.density, 1);
        }
        return rows;
    }

    private static void put(float[] rows, int row, int slot, float r, float g, float b, float a) {
        int at = (row * SLOTS + slot) * 4;
        rows[at] = r;
        rows[at + 1] = g;
        rows[at + 2] = b;
        rows[at + 3] = a;
    }

    /** A liquid's slot, with the values the game gives it; nothing is added when reading them throws. */
    private static void add(Liquid liquid) {
        Entry entry = new Entry(entries.size() + 1, liquid.id());
        entry.viscosity = Math.max(0.0F, liquid.viscosity());
        entry.density = liquid.density();
        entry.heat = liquid.temperature();
        entry.glow = Math.min(1.0F, liquid.light());
        entry.drops = entry.density >= 0.0F;
        float[] colour = {0.5F, 0.5F, 0.5F, 1.0F};
        try {
            colour = spriteColour(liquid.texture());
        } catch (Throwable t) {
            ShadersCompanion.LOGGER.debug("Shaders Companion fluids: no texture colour for {}", entry.id, t);
        }
        boolean translucent = clear(liquid);
        float[] look = look(colour, liquid.tint(), translucent);
        System.arraycopy(look, 0, entry.tint, 0, 3);
        entry.opacity = look[3];
        float dim = entry.molten() || entry.glow > 0.0F ? 1.0F : 0.6F;
        for (int c = 0; c < 3; c++) {
            entry.fog[c] = entry.tint[c] * dim;
        }
        entry.sight = entry.molten() ? 1.5F : translucent ? 12.0F : 3.0F;
        readFog(entry, liquid);
        entries.add(entry);
        slots.put(liquid, entry.slot);
    }

    /** A liquid's colour (linear) and opacity from its texture's and its tint. */
    private static float[] look(float[] texture, int tint, boolean translucent) {
        float[] look = new float[4];
        for (int c = 0; c < 3; c++) {
            look[c] = Math.min(1.0F, texture[c] * linear((tint >> (16 - 8 * c) & 0xFF) / 255.0F));
        }
        look[3] = translucent ? Math.min(texture[3] * ((tint >>> 24) / 255.0F), 0.94F) : 1.0F;
        return look;
    }

    /**
     * Takes the fog the liquid gives the game, where it sets its own. Many liquids ask the camera for its entity; a
     * pipeline can be built before there is one, and then this is done again ({@link #readFogsAgain}).
     */
    private static void readFog(Entry entry, Liquid liquid) {
        Camera camera = ClientCalls.camera();
        fogsUnread = Minecraft.getInstance().level == null || ClientCalls.entity(camera) == null;
        if (fogsUnread) {
            return;
        }
        try {
            float[] given = liquid.fogColour(camera);
            if (given != null) {
                for (int c = 0; c < 3; c++) {
                    entry.fog[c] = linear(given[c]);
                }
            }
        } catch (Throwable t) {
            ShadersCompanion.LOGGER.debug("Shaders Companion fluids: no fog colour from {}", entry.id, t);
        }
        try {
            float sight = liquid.sight(camera);
            if (sight > 0.0F) {
                entry.sight = sight;
            }
        } catch (Throwable t) {
            ShadersCompanion.LOGGER.debug("Shaders Companion fluids: no fog distance from {}", entry.id, t);
        }
    }

    /** The camera has its entity now: the liquids' fog as they give it, the user's file over it, and the table once more. */
    private static void readFogsAgain() {
        for (Map.Entry<Liquid, Integer> slot : slots.entrySet()) {
            readFog(entries.get(slot.getValue() - 1), slot.getKey());
        }
        // What is wrong in the file was said when the table was built
        readUserFile(new ArrayList<>());
        tableRows = rows();
        uploadPending = true;
    }

    /**
     * A modded liquid's colour (linear) and opacity, for the far terrain: its table entry's (the user's file applied), or
     * else worked out from the liquid as the table would. Null for water and lava, which keep their own (render thread).
     */
    public static float[] liquidColour(FluidState fluid) {
        Liquid liquid = liquid(fluid.getType());
        if (liquid == null || liquid == liquid(WATER_FLUID) || liquid == liquid(LAVA_FLUID)) {
            return null;
        }
        Integer slot = slots.get(liquid);
        if (slot != null && slot <= entries.size()) {
            Entry entry = entries.get(slot - 1);
            return new float[]{entry.tint[0], entry.tint[1], entry.tint[2], entry.opacity};
        }
        try {
            return look(spriteColour(liquid.texture()), liquid.tint(), clear(liquid));
        } catch (Throwable t) {
            return null;
        }
    }

    /** A liquid's temperature in kelvin: its table entry's (the user's file applied), or else what the liquid itself says (render thread). */
    public static float temperature(FluidState fluid) {
        Liquid liquid = liquid(fluid.getType());
        if (liquid == null) {
            return fluid.is(FluidTags.LAVA) ? LAVA_KELVIN : WATER_KELVIN;
        }
        Integer slot = slots.get(liquid);
        if (slot != null && slot <= entries.size()) {
            return entries.get(slot - 1).heat;
        }
        try {
            return liquid.temperature();
        } catch (RuntimeException | LinkageError t) {
            return WATER_KELVIN;
        }
    }

    /** Mean colour (linear) and alpha of a block atlas sprite's first frame. */
    private static float[] spriteColour(TextureAtlasSprite sprite) {
        int width = sprite.contents().width();
        int height = sprite.contents().height();
        double r = 0;
        double g = 0;
        double b = 0;
        double a = 0;
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                // ABGR: red in the low byte
                int c = BlockModels.pixel(sprite, x, y);
                double alpha = (c >>> 24) / 255.0;
                r += linear((c & 0xFF) / 255.0F) * alpha;
                g += linear((c >> 8 & 0xFF) / 255.0F) * alpha;
                b += linear((c >> 16 & 0xFF) / 255.0F) * alpha;
                a += alpha;
            }
        }
        if (a <= 0.0) {
            return new float[]{0.5F, 0.5F, 0.5F, 0.0F};
        }
        return new float[]{(float) (r / a), (float) (g / a), (float) (b / a), (float) (a / (width * height))};
    }

    /** Reads the user's file over the entries, and adds a commented line for each liquid the file doesn't name yet. */
    private static void readUserFile(List<String> problems) {
        Path file = Platform.INSTANCE.configDir().resolve("shaderscompanion").resolve(FILE);
        Map<String, Entry> byId = new HashMap<>();
        for (Entry entry : entries) {
            byId.put(entry.id, entry);
        }
        // A liquid's fluid ids name it too (the_flesh_that_hates:pus and :flowing_pus for its fluid type)
        Map<String, Entry> byFluidId = new HashMap<>();
        for (Map.Entry<Fluid, Liquid> e : byFluid.entrySet()) {
            Integer slot = slots.get(e.getValue());
            if (slot != null) {
                byFluidId.put(fluidId(e.getKey()), entries.get(slot - 1));
            }
        }
        List<String> lines = new ArrayList<>();
        try {
            if (Files.exists(file)) {
                lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            }
        } catch (IOException e) {
            problems.add("couldn't read " + file + ": " + e);
            return;
        }
        Set<Entry> named = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        int number = 0;
        for (String raw : lines) {
            number++;
            String line = raw.strip();
            boolean comment = line.startsWith("#");
            String body = comment ? line.substring(1).strip() : line;
            if (body.isEmpty()) {
                continue;
            }
            String[] parts = body.split("\\s+");
            Entry entry = byId.containsKey(parts[0]) ? byId.get(parts[0]) : byFluidId.get(parts[0]);
            if (entry == null) {
                if (!comment && parts[0].contains(":")) {
                    problems.add(FILE + " line " + number + ": no liquid " + parts[0] + " is installed");
                }
                continue;
            }
            named.add(entry);
            if (comment) {
                continue;
            }
            for (int i = 1; i < parts.length; i++) {
                String problem = set(entry, parts[i]);
                if (problem != null) {
                    problems.add(FILE + " line " + number + ": " + problem);
                }
            }
        }
        StringBuilder added = new StringBuilder();
        for (Entry entry : entries) {
            if (entry.slot != WATER && entry.slot != LAVA && !named.contains(entry)) {
                added.append("# ").append(entry.line()).append('\n');
            }
        }
        // (The lines hold the values read from the liquids, so not before all of them are)
        if (!fogsUnread && (lines.isEmpty() || added.length() > 0)) {
            try {
                Files.createDirectories(file.getParent());
                String text = lines.isEmpty() ? HEADER + "\n" + added : String.join("\n", lines) + "\n" + added;
                Files.writeString(file, text, StandardCharsets.UTF_8);
            } catch (IOException e) {
                ShadersCompanion.LOGGER.warn("Shaders Companion fluids: couldn't write {}", file, e);
            }
        }
    }

    /** Applies one {@code key=value} of the user's file; returns what is wrong with it, or null. */
    private static String set(Entry entry, String setting) {
        int eq = setting.indexOf('=');
        if (eq <= 0) {
            return "\"" + setting + "\" isn't key=value";
        }
        String key = setting.substring(0, eq).toLowerCase(Locale.ROOT);
        String value = setting.substring(eq + 1).toLowerCase(Locale.ROOT);
        try {
            switch (key) {
                case "tint" -> System.arraycopy(colour(value), 0, entry.tint, 0, 3);
                case "fog" -> System.arraycopy(colour(value), 0, entry.fog, 0, 3);
                case "sight" -> entry.sight = Math.max(0.1F, Float.parseFloat(value));
                case "glow" -> entry.glow = clamp(Float.parseFloat(value), 0.0F, 1.0F);
                case "heat" -> entry.heat = Math.max(0.0F, Float.parseFloat(value));
                case "viscosity" -> entry.viscosity = Math.max(0.01F, Float.parseFloat(value));
                case "waves" -> entry.waves = clamp(Float.parseFloat(value), 0.0F, 2.0F);
                case "drops" -> {
                    if (!value.equals("on") && !value.equals("off")) {
                        return "drops is on or off, not " + value;
                    }
                    entry.drops = value.equals("on");
                }
                case "look" -> {
                    int look = value.equals("auto") ? -1 : List.of(LOOKS).indexOf(value);
                    if (look < -1 || (look == -1 && !value.equals("auto"))) {
                        return "look is auto, water, molten or thick, not " + value;
                    }
                    entry.look = look;
                }
                default -> {
                    return "unknown setting " + key;
                }
            }
        } catch (IllegalArgumentException e) {
            return "can't read " + setting;
        }
        return null;
    }

    /** Called from the frame hook before the world is rendered: uploads the table and the camera's liquid. */
    public static void update(Camera camera) {
        feature.frame(() -> work(Minecraft.getInstance(), camera));
    }

    private static void work(Minecraft mc, Camera camera) {
        if (tableRows == null) {
            feature.stop("no table");
            return;
        }
        if (fogsUnread && ClientCalls.entity(camera) != null) {
            readFogsAgain();
        }
        if (uploadPending) {
            uploadPending = false;
            uploadTable();
        }
        long now = System.nanoTime();
        boolean drawsDrops = PackOptions.on(DROPS_OPTION);
        float depth = look(mc, camera, drawsDrops, now);
        if (!drawsDrops) {
            LensDrops.clear();
        }
        LensDrops.frame(camera, now);
        uploadCamera(depth, drawsDrops, now);
        feature.link();
        LensDrops.upload(TABLE.glId());
    }

    private static void uploadTable() {
        FloatBuffer rows = MemoryUtil.memAllocFloat(tableRows.length);
        try (PixelTransfer transfer = PixelTransfer.bind2D(TABLE.glId())) {
            rows.put(tableRows).flip();
            GL11C.glTexSubImage2D(GL11C.GL_TEXTURE_2D, 0, 0, 1, SLOTS, SLOT_ROWS, GL11C.GL_RGBA, GL11C.GL_FLOAT, rows);
        } finally {
            MemoryUtil.memFree(rows);
        }
    }

    /** Which liquid the camera is in now, and what follows when that changed; returns how deep below its surface it is. */
    private static float look(Minecraft mc, Camera camera, boolean drawsDrops, long now) {
        BlockPos pos = ClientCalls.block(camera);
        FluidState fluid = mc.level.getFluidState(pos);
        Liquid liquid = fluid.isEmpty() ? null : liquid(fluid.getType());
        Integer slot = liquid == null ? null : slots.get(liquid);
        double eye = ClientCalls.position(camera).y;
        if (slot == null || eye >= pos.getY() + fluid.getHeight(mc.level, pos)) {
            moveTo(0, drawsDrops, now);
            return 0.0F;
        }
        moveTo(slot, drawsDrops, now);
        return (float) (surfaceAbove(mc.level, pos, liquid) - eye);
    }

    /** The surface of a liquid over a block of it: up through the same liquid, at most 16 blocks. */
    private static double surfaceAbove(ClientLevel level, BlockPos pos, Liquid liquid) {
        double surface = pos.getY() + level.getFluidState(pos).getHeight(level, pos);
        BlockPos.MutableBlockPos above = pos.mutable();
        for (int i = 0; i < 16; i++) {
            above.move(0, 1, 0);
            FluidState up = level.getFluidState(above);
            if (up.isEmpty() || liquid(up.getType()) != liquid) {
                break;
            }
            surface = above.getY() + up.getHeight(level, above);
        }
        return surface;
    }

    /** The camera is in this slot's liquid (0: in none): out of one that leaves drops, they are on the lens. */
    private static void moveTo(int slot, boolean drawsDrops, long now) {
        if (slot == cameraSlot) {
            return;
        }
        if (cameraSlot != 0) {
            lastSlot = cameraSlot;
            leftNanos = now;
            lastSeconds = (now - enteredNanos) / 1.0e9F;
        }
        cameraSlot = slot;
        enteredNanos = now;
        LensDrops.clear();
        Entry left = slot == 0 && lastSlot <= entries.size() ? entries.get(lastSlot - 1) : null;
        if (left != null && drawsDrops && left.drops) {
            LensDrops.spawn(left.viscosity, left.shownHeat() >= MOLTEN_HEAT, lastSeconds, PackOptions.number(DROPS_OPTION + "_AMOUNT", 1.0F),
                    PackOptions.number(DROPS_OPTION + "_SIZE", 1.0F));
        }
    }

    /** The camera row: the table's size, the liquid the camera is in and the one it left last, and the drops. */
    private static void uploadCamera(float depth, boolean drawsDrops, long now) {
        if (cameraRow == null) {
            cameraRow = MemoryUtil.memAllocFloat(16);
        }
        frame = (frame + 1) % 4096;
        cameraRow.clear();
        cameraRow.put(CompanionTexture.MAGIC).put(PROTOCOL).put(entries.size()).put(frame);
        cameraRow.put(cameraSlot).put(depth).put(cameraSlot == 0 ? 0.0F : (now - enteredNanos) / 1.0e9F).put(0.0F);
        cameraRow.put(lastSlot).put(lastSlot == 0 ? 0.0F : (now - leftNanos) / 1.0e9F).put(lastSeconds).put(0.0F);
        cameraRow.put(LensDrops.drops()).put(LensDrops.trails()).put(drawsDrops ? 1.0F : 0.0F).put(0.0F);
        cameraRow.flip();
        try (PixelTransfer transfer = PixelTransfer.bind2D(TABLE.glId())) {
            GL11C.glTexSubImage2D(GL11C.GL_TEXTURE_2D, 0, 0, 0, 4, 1, GL11C.GL_RGBA, GL11C.GL_FLOAT, cameraRow);
        }
    }

    /** Zeroes the camera row (magic 0: the pack reads no table); the camera is in no liquid and left none, and the lens is clear. */
    private static void unlink() {
        cameraSlot = 0;
        lastSlot = 0;
        lastSeconds = 0.0F;
        LensDrops.clear();
        if (cameraRow == null) {
            cameraRow = MemoryUtil.memAllocFloat(16);
        }
        cameraRow.clear();
        for (int i = 0; i < 16; i++) {
            cameraRow.put(0.0F);
        }
        cameraRow.flip();
        try (PixelTransfer transfer = PixelTransfer.bind2D(TABLE.glId())) {
            GL11C.glTexSubImage2D(GL11C.GL_TEXTURE_2D, 0, 0, 0, 4, 1, GL11C.GL_RGBA,
                    GL11C.GL_FLOAT, cameraRow);
        }
    }

    /** For the debug overlay: the table's state and the liquid the camera is in. */
    public static String statusLine() {
        String camera = cameraSlot == 0 || cameraSlot > entries.size() ? "" : "; camera in " + entries.get(cameraSlot - 1).id;
        return status + (tableRows == null && !buildFailed || feature.off() == null ? "" : "; " + feature.off()) + camera + LensDrops.status();
    }

    static float linear(float encoded) {
        return (float) Math.pow(clamp(encoded, 0.0F, 1.0F), 2.2);
    }

    private static float encoded(float linear) {
        return (float) Math.pow(clamp(linear, 0.0F, 1.0F), 1.0 / 2.2);
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }

    private static float[] colour(String hex) {
        String digits = hex.startsWith("#") ? hex.substring(1) : hex;
        if (digits.length() != 6) {
            throw new IllegalArgumentException(hex);
        }
        int rgb = Integer.parseInt(digits, 16);
        return new float[]{linear((rgb >> 16 & 0xFF) / 255.0F), linear((rgb >> 8 & 0xFF) / 255.0F), linear((rgb & 0xFF) / 255.0F)};
    }

    private static String hex(float[] linear) {
        return String.format(Locale.ROOT, "#%02x%02x%02x", Math.round(encoded(linear[0]) * 255.0F), Math.round(encoded(linear[1]) * 255.0F),
                Math.round(encoded(linear[2]) * 255.0F));
    }

    private static String number(float value) {
        String text = String.format(Locale.ROOT, "%.2f", value);
        text = text.replaceAll("0+$", "");
        return text.endsWith(".") ? text + "0" : text;
    }
}
