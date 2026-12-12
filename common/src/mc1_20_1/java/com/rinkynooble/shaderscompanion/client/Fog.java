package com.rinkynooble.shaderscompanion.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.rinkynooble.shaderscompanion.ShadersCompanion;
import java.io.File;
import java.io.IOException;
import java.nio.FloatBuffer;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.IntSupplier;
import net.irisshaders.iris.api.v0.IrisApi;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.system.MemoryUtil;

/**
 * World-space fog (API.md, "Fog"; research/fog/PLAN.md): the mod keeps where fog is in the world, the shader pack draws and
 * lights it. Three textures, written only while the pack binds them: {@code fog_info} (the weather of the fog, its look,
 * every frame), {@code fog_map} (where the land collects fog, {@link FogGround}) and {@code fog_near} (outside air, sky light
 * and lamp light around the camera, {@link FogNear}). Nothing in them depends on where the camera looks from, so the fog of
 * a cave is the same seen from inside and from outside. The settings are per dimension ({@link FogConfig}); a dimension
 * without a profile is left to the pack (enabled 0). Wind and time of day follow the world, so every player sees the same.
 */
public final class Fog {
    static final int PROTOCOL = 1;
    static final float MAGIC = 4246.0F;
    static final int INFO_WIDTH = 8;
    /** The wind's offset wraps here. */
    private static final double WRAP = 65536.0;
    /** Seconds in which the ground gets wet in rain, and dries after it. */
    private static final double WETTING = 40.0;
    private static final double DRYING = 150.0;

    static final CompanionTexture INFO = new CompanionTexture(CompanionTexture.FOG, GL30C.GL_RGBA32F, GL11C.GL_RGBA, GL11C.GL_FLOAT, GL11C.GL_NEAREST);
    static final CompanionTexture MAP = new CompanionTexture(CompanionTexture.FOG, GL30C.GL_RGBA16F, GL11C.GL_RGBA, GL11C.GL_FLOAT, GL11C.GL_LINEAR).repeating();

    static final ExecutorService WORKER = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "Shaders Companion fog");
        thread.setDaemon(true);
        thread.setPriority(Thread.NORM_PRIORITY - 1);
        return thread;
    });

    private static final TextureDemand demand = new TextureDemand(CompanionTexture.FOG, true);
    private static boolean failed;
    private static boolean linked;
    private static ClientLevel level;
    private static FogConfig.Profile profile;
    private static int configVersion = -1;
    private static int ticks;
    /** How wet the ground is from rain, 0 to 1 (NaN: take the rain's as it is, on joining). */
    private static double wetness = Double.NaN;
    private static double lastSeconds;
    private static final float[] info = new float[INFO_WIDTH * 4];
    private static FloatBuffer infoBuffer;
    public static String status = "not started";
    private static double millisAverage;

    private Fog() {
    }

    static void register(TextureManager manager) {
        manager.register(new ResourceLocation(ShadersCompanion.MOD_ID, "fog_info"), INFO);
        manager.register(new ResourceLocation(ShadersCompanion.MOD_ID, "fog_map"), MAP);
        INFO.allocate(INFO_WIDTH, 1);
        MAP.allocate(1, 1);
        FogNear.register();
        FogConfig.load();
    }

    /** The 3D texture a pack binds for {@code shaderscompanion:fog_near}, or null for other names; it needs the lattice kept. */
    public static IntSupplier textureForPack(String location) {
        return !FogNear.NAME.equals(location) ? null : () -> {
            CompanionTexture.countRequest(CompanionTexture.FOG);
            CompanionTexture.countRequest(CompanionTexture.LATTICE);
            return FogNear.texture();
        };
    }

    /** Each frame before the world is drawn, after the lattice (render thread). */
    public static void frame(Camera camera, float partialTick) {
        if (failed) {
            return;
        }
        long start = System.nanoTime();
        try {
            frameUnguarded(Minecraft.getInstance(), camera, partialTick);
        } catch (Throwable t) {
            fail(t);
        }
        millisAverage += ((System.nanoTime() - start) / 1.0e6 - millisAverage) * 0.02;
    }

    private static void frameUnguarded(Minecraft mc, Camera camera, float partialTick) {
        if (mc.level == null || !Config.ENABLED.get() || !Config.FOG.get() || !IrisApi.getInstance().isShaderPackInUse()) {
            demand.reset();
            unlink();
            status = mc.level == null ? "no world loaded" : !Config.ENABLED.get() ? "turned off (the mod is off)"
                    : !Config.FOG.get() ? "turned off in the config (fog)" : "no shader pack in use";
            return;
        }
        if (!demand.update()) {
            unlink();
            status = "the shader pack doesn't read it (its own fog)";
            return;
        }
        String dimension = mc.level.dimension().location().toString();
        FogConfig.Profile p = FogConfig.profile(dimension);
        if (!linked || level != mc.level || configVersion != FogConfig.version()) {
            if (level != mc.level) {
                wetness = Double.NaN;
            }
            linked = true;
            level = mc.level;
            profile = p;
            configVersion = FogConfig.version();
            if (p != null) {
                FogGround.start(p, mc.level);
            } else {
                FogGround.stop();
            }
        }
        if (p == null) {
            writeInfo(0.0F, null, 0.0F);
            status = "no profile for " + dimension + " in " + FogConfig.FILE + ": the shader pack's own fog";
            return;
        }
        FogGround.frame();
        Vec3 at = camera.getPosition();
        boolean near = FogNear.update(Mth.floor(at.x) >> 4, Mth.floor(at.y) >> 4, Mth.floor(at.z) >> 4);
        float amount = amount(p, mc.level, partialTick);
        writeInfo(FogGround.filled() ? MAGIC : 0.0F, p, amount);
        status = String.format(Locale.ROOT, "%s: %.0f%% of its fog at this hour and weather (ground %.0f%% wet); %s; %s; render thread %.3f ms a frame", dimension,
                amount * 100.0F, wetness * 100.0, FogGround.status(), near ? FogNear.status() : "near field waiting for the lattice", millisAverage);
    }

    /** How much of its fog a place has now, 0 to 1: the hour's share, at least the rain's, and what wet ground gives off after it. */
    private static float amount(FogConfig.Profile p, ClientLevel world, float partialTick) {
        float rain = world.getRainLevel(partialTick);
        double seconds = WorldClock.seconds();
        double elapsed = Math.max(0.0, Math.min(1.0, seconds - lastSeconds));
        lastSeconds = seconds;
        if (Double.isNaN(wetness)) {
            wetness = rain;
        }
        wetness += (rain - wetness) * (1.0 - Math.exp(-elapsed / (rain > wetness ? WETTING : DRYING)));
        float hour = hour(p, world.dimensionType().hasFixedTime() ? 0.77F : world.getTimeOfDay(partialTick));
        return Math.max(hour, Math.max(p.rain * rain, p.afterRain * (float) wetness * (1.0F - rain)));
    }

    /**
     * The hour's share; {@code time} as Minecraft's getTimeOfDay: 0 noon, 0.25 sunset, 0.5 midnight, 0.75 sunrise. Fog
     * gathers through the night, is thickest just after sunrise and burns off within about two hours (of 24) of sun.
     */
    static float hour(FogConfig.Profile p, float time) {
        float t = time - (float) Math.floor(time);
        if (t < 0.17F) {
            return p.noon;
        }
        if (t < 0.25F) {
            return Mth.lerp(ease((t - 0.17F) / 0.08F), p.noon, p.dusk);
        }
        if (t < 0.4F) {
            return Mth.lerp(ease((t - 0.25F) / 0.15F), p.dusk, p.night);
        }
        if (t < 0.66F) {
            return p.night;
        }
        if (t < 0.755F) {
            return Mth.lerp(ease((t - 0.66F) / 0.095F), p.night, p.dawn);
        }
        if (t < 0.785F) {
            return p.dawn;
        }
        return t < 0.88F ? Mth.lerp(ease((t - 0.785F) / 0.095F), p.dawn, p.noon) : p.noon;
    }

    private static float ease(float v) {
        return v * v * (3.0F - 2.0F * v);
    }

    private static void writeInfo(float magic, FogConfig.Profile p, float amount) {
        float[] t = info;
        Arrays.fill(t, 0.0F);
        t[0] = magic;
        t[1] = PROTOCOL;
        t[2] = p != null ? 1.0F : 0.0F;
        t[3] = magic != 0.0F && Lattice.kept() ? FogNear.width() : 0.0F;
        if (p != null) {
            double seconds = WorldClock.seconds();
            t[4] = (float) wrap(p.windX() * seconds, WRAP);
            t[5] = (float) wrap(p.windZ() * seconds, WRAP);
            t[6] = (float) wrap(seconds, 4096.0);
            t[7] = Double.isNaN(wetness) ? 0.0F : (float) wetness;
            t[8] = amount;
            t[9] = p.density;
            t[10] = p.lampGlow;
            t[11] = FogGround.TEXEL;
            t[12] = p.color[0];
            t[13] = p.color[1];
            t[14] = p.color[2];
            t[16] = FogGround.centreBlockX();
            t[17] = FogGround.centreBlockZ();
        }
        if (infoBuffer == null) {
            infoBuffer = MemoryUtil.memAllocFloat(INFO_WIDTH * 4);
        }
        infoBuffer.clear();
        infoBuffer.put(t).flip();
        INFO.writeRow(infoBuffer, INFO_WIDTH);
    }

    private static double wrap(double value, double period) {
        return value - period * Math.floor(value / period);
    }

    /** No longer read (or no world, no pack): the info says so, and the next link starts over. */
    private static void unlink() {
        if (linked) {
            linked = false;
            level = null;
            FogGround.stop();
            FogNear.release();
            MAP.allocate(1, 1);
            writeInfo(0.0F, null, 0.0F);
        }
    }

    /** The world is unloading. */
    public static void forgetWorld() {
        unlink();
    }

    /** The end of each client tick: the land read, the config checked for changes. */
    public static void clientTick() {
        if (failed) {
            return;
        }
        try {
            if (++ticks % 40 == 0 && FogConfig.changedOnDisk()) {
                FogConfig.load();
            }
            Minecraft mc = Minecraft.getInstance();
            if (linked && profile != null && mc.level != null && mc.level == level) {
                Vec3 at = mc.gameRenderer.getMainCamera().getPosition();
                FogGround.tick(at.x, at.z);
            }
        } catch (Throwable t) {
            fail(t);
        }
    }

    /** Stops the fog for the session after an error; the info says so, and the pack draws its own. */
    private static void fail(Throwable t) {
        failed = true;
        status = "stopped after an error: " + t;
        ShadersCompanion.LOGGER.error("Shaders Companion stopped the fog after an error", t);
        try {
            FogGround.stop();
            writeInfo(0.0F, null, 0.0F);
        } catch (Throwable ignored) {
            // The info keeps what it had
        }
    }

    /** {@code /shaderscompanion fog status}. */
    public static List<String> statusLines() {
        List<String> lines = new ArrayList<>();
        lines.add("Fog: " + status);
        lines.add("Config: " + FogConfig.FILE + ", profiles: " + (FogConfig.profiles().isEmpty() ? "none" : String.join(", ", FogConfig.profiles().keySet()))
                + (FogConfig.problems().isEmpty() ? "" : "; " + FogConfig.problems().size() + " problems, the first: " + FogConfig.problems().get(0)));
        if (linked && profile != null) {
            lines.add("Here: " + here());
        }
        return lines;
    }

    /** What the fog's textures hold where the camera is, for the status command and the dev checks. */
    public static String here() {
        Vec3 at = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        int x = Mth.floor(at.x);
        int y = Mth.floor(at.y);
        int z = Mth.floor(at.z);
        float[] map = FogGround.valueForChecks(x, z);
        int[] near = FogNear.texelForChecks(x, y, z);
        return (map == null ? "map not ready" : String.format(Locale.ROOT, "ground %.1f, fog up to %.1f, amount %.2f, moisture %.2f", map[1], map[0], map[2], map[3]))
                + (near == null ? "; no near field" : String.format(Locale.ROOT, "; outside air %.2f, sky light %.2f, lamp light %.2f", near[2] / 255.0, near[0] / 255.0,
                near[1] / 255.0));
    }

    /** {@code /shaderscompanion fog reload}. */
    public static String reload() {
        return FogConfig.load();
    }

    /** {@code /shaderscompanion fog dump}: the ground map around the camera as a PNG in screenshots; returns its name. */
    public static String dump() throws IOException {
        File folder = new File(Minecraft.getInstance().gameDirectory, "screenshots");
        folder.mkdirs();
        String name = "shaderscompanion-fog-" + new SimpleDateFormat("yyyy-MM-dd_HH.mm.ss").format(new Date()) + "-map.png";
        int[] pixels = FogGround.picture();
        try (NativeImage image = new NativeImage(FogGround.SIZE, FogGround.SIZE, false)) {
            for (int i = 0; i < pixels.length; i++) {
                image.setPixelRGBA(i % FogGround.SIZE, i / FogGround.SIZE, pixels[i]);
            }
            image.writeToFile(new File(folder, name));
        }
        return name;
    }
}
