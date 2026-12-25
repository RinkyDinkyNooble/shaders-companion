package com.rinkynooble.shaderscompanion.client.heat;

import com.rinkynooble.shaderscompanion.client.fog.Fog;
import com.rinkynooble.shaderscompanion.client.game.ClientCalls;
import com.rinkynooble.shaderscompanion.client.lattice.Lattice;
import com.rinkynooble.shaderscompanion.client.material.BlockHeat;
import com.rinkynooble.shaderscompanion.client.material.HeatReader;
import com.rinkynooble.shaderscompanion.client.pack.CompanionTexture;
import com.rinkynooble.shaderscompanion.client.pack.Feature;
import com.rinkynooble.shaderscompanion.client.pack.TextureDemand;
import com.rinkynooble.shaderscompanion.client.pack.TextureNames;
import com.rinkynooble.shaderscompanion.client.settings.Config;
import com.rinkynooble.shaderscompanion.client.world.WorldClock;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.system.MemoryUtil;

/**
 * Hot air for a shader pack that bends the picture where it rises (API.md, "Heat"): the air around hot blocks, simulated
 * ({@link HeatField}), and how hot the place itself is ({@link HeatPlace}). Written only while the pack binds the textures.
 * Its strengths follow Minecraft's Distortion Effects setting, down to nothing.
 */
public final class Heat {
    private static final int PROTOCOL = 1;
    private static final float MAGIC = 4247.0F;
    private static final int TEXELS = 4;
    /** The clock starts over here for the pack. */
    private static final double CLOCK_PERIOD = 4096.0;
    /** How often other mods are asked for hot structures, and how far around the camera. */
    private static final double STRUCTURE_SECONDS = 1.0;
    private static final int STRUCTURE_REACH = 64;

    private static final TextureDemand demand = new TextureDemand();
    private static final Feature feature = new Feature("Thermal Air Simulation", Config.HEAT, demand, Heat::unlink);
    private static final CompanionTexture INFO = new CompanionTexture(demand, GL30C.GL_RGBA32F, GL11C.GL_RGBA, GL11C.GL_FLOAT, GL11C.GL_NEAREST);
    private static final HeatPlace place = new HeatPlace();
    private static ClientLevel level;
    private static double lastSeconds;
    private static double sinceStructures;
    private static FloatBuffer row;

    private Heat() {
    }

    /** Names the textures for shader packs (no GL work); the hot air needs the lattice kept. */
    public static void name(TextureNames names) {
        names.flat("heat_info", INFO);
        names.volume(HeatField.NAME, demand.counting(Lattice.needing(HeatField::texture)));
    }

    /** At startup with the other textures (render thread). */
    public static void allocate() {
        INFO.allocate(TEXELS, 1);
        HeatField.placeholder();
        Lattice.follow(new Lattice.Follower() {
            @Override
            public void startedOver() {
                HeatField.reset();
            }

            @Override
            public void sectionChanged(int x, int y, int z) {
                // Read anew for every step
            }
        });
    }

    /** Each frame before the world is drawn, after the lattice (render thread). */
    public static void frame(Camera camera, float partialTick) {
        feature.frame(() -> work(Minecraft.getInstance(), camera, partialTick));
    }

    private static void work(Minecraft mc, Camera camera, float partialTick) {
        double seconds = WorldClock.seconds();
        if (level != mc.level) {
            level = mc.level;
            place.forget();
            HeatField.reset();
            lastSeconds = seconds;
            sinceStructures = STRUCTURE_SECONDS;
        }
        double passed = Mth.clamp(seconds - lastSeconds, 0.0, 1.0);
        lastSeconds = seconds;
        if (BlockHeat.changed()) {
            Lattice.modelsChanged();
        }
        Vec3 at = ClientCalls.position(camera);
        float rain = level.getRainLevel(partialTick);
        double[] wind = Fog.wind(level);
        place.update(level, at, rain, partialTick, passed);
        sinceStructures += passed;
        if (sinceStructures >= STRUCTURE_SECONDS) {
            sinceStructures = 0.0;
            HeatField.structures(structures(BlockPos.containing(at)));
        }
        HeatField.update(seconds, passed, wind, rain);
        write(at, wind, seconds, place.isAirless() ? 0.0F : mc.options.screenEffectScale().get().floatValue());
        feature.link();
    }

    /** The hot structures of other mods around a place, nearest first. */
    private static List<HeatReader.Structure> structures(BlockPos around) {
        List<HeatReader.Structure> found = new ArrayList<>();
        for (HeatReader reader : BlockHeat.readers()) {
            try {
                reader.structures(level, around, STRUCTURE_REACH, found::add);
            } catch (RuntimeException | LinkageError e) {
                BlockHeat.drop(reader, e);
            }
        }
        found.sort(Comparator.comparingDouble(structure -> structure.min().distSqr(around)));
        return found;
    }

    /**
     * The info: magic, protocol, the field's width and height; the box with hot air (its lowest block, then the one past its
     * highest, both from the camera's block) and beside them the strength of the hot air and of hot ground; the wind, the
     * strength of hot air everywhere, and the clock.
     */
    private static void write(Vec3 at, double[] wind, double seconds, float strength) {
        int x = Mth.floor(at.x);
        int y = Mth.floor(at.y);
        int z = Mth.floor(at.z);
        HeatField.Box box = HeatField.box();
        boolean hot = !box.empty();
        upload(MAGIC, PROTOCOL, HeatField.width(), HeatField.HEIGHT,
                hot ? box.minX - x : 0.0F, hot ? box.minY - y : 0.0F, hot ? box.minZ - z : 0.0F, hot ? strength : 0.0F,
                hot ? box.maxX - x : 0.0F, hot ? box.maxY - y : 0.0F, hot ? box.maxZ - z : 0.0F, place.ground() * strength,
                (float) wind[0], (float) wind[1], place.air() * strength, (float) (seconds % CLOCK_PERIOD));
    }

    private static void upload(float... values) {
        if (row == null) {
            row = MemoryUtil.memAllocFloat(TEXELS * 4);
        }
        row.clear();
        row.put(values).flip();
        INFO.writeRow(row, TEXELS);
    }

    /** The info says there is no heat, and the field lets go of its memory. */
    private static void unlink() {
        level = null;
        place.forget();
        upload(new float[TEXELS * 4]);
        HeatField.release("the heat isn't kept");
    }

    /** For the debug overlay and the status command. */
    public static String status() {
        return feature.off() != null ? feature.off() : place.status() + "; " + HeatField.status() + "; " + BlockHeat.status();
    }

    /** {@code /shaderscompanion heat status}. */
    public static List<String> statusLines() {
        if (feature.off() != null || level == null) {
            return List.of("Heat: " + status());
        }
        Vec3 at = ClientCalls.position(ClientCalls.camera());
        return List.of("Heat: " + status(), String.format(Locale.ROOT, "Here: the air's heat %.3f of 1 (right over lava)",
                HeatField.at(Mth.floor(at.x), Mth.floor(at.y), Mth.floor(at.z))));
    }

    /** {@code /shaderscompanion heat reload}: the user's file of hot blocks. */
    public static String reload() {
        String said = BlockHeat.reload();
        Lattice.modelsChanged();
        return said;
    }
}
