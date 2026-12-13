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
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.system.MemoryUtil;

/**
 * World-space fog (API.md, "Fog"; research/fog/PLAN.md): the mod keeps where fog is in the world, the shader pack draws and
 * lights it. Textures written only while the pack binds them: {@code fog_info} (the weather of the fog and the layers of its
 * styles as they are now, every frame), {@code fog_map} (where the land collects fog, which styles its biomes have and
 * whether it rains or snows there, {@link FogGround}), {@code fog_near} (outside air, sky light and lamp light around the camera, {@link FogNear}) and, for a
 * pack that asks for it, {@code fog_flow} (the air's movement around the camera, {@link FogFlow}). Nothing in them depends on
 * where the camera looks from, so the fog of a cave is the same seen from inside and from outside. The settings are per
 * dimension and biome ({@link FogConfig}); a dimension without a profile is left to the pack (enabled 0). Wind and time of
 * day follow the world, so every player sees the same, but for the flow's eddies.
 */
public final class Fog {
    static final int PROTOCOL = 3;
    static final float MAGIC = 4246.0F;
    /** Texels of a layer, the info texture's width (a style's layers side by side) and height (the head, then a row per style). */
    private static final int LAYER_TEXELS = 4;
    static final int INFO_WIDTH = FogConfig.MAX_LAYERS * LAYER_TEXELS;
    static final int INFO_HEIGHT = 1 + FogConfig.MAX_STYLES;
    /** Extinction per block of a layer of density 1. */
    private static final float EXTINCTION = 0.03F;
    /** A layer's drift wraps after this many of its billows: its noise repeats there at every size the pack draws it in. */
    private static final double WRAP_BILLOWS = 384.0;
    /** Seconds in which the ground gets wet in rain, and dries after it. */
    private static final double WETTING = 40.0;
    private static final double DRYING = 150.0;
    /** Seconds in which the rain at the camera follows the map, and how far it may move in a frame before it is taken over. */
    private static final double RAIN_EASE = 0.5;
    private static final double RAIN_JUMP = 32.0;

    static final CompanionTexture INFO = new CompanionTexture(CompanionTexture.FOG, GL30C.GL_RGBA32F, GL11C.GL_RGBA, GL11C.GL_FLOAT, GL11C.GL_NEAREST);

    static final ResourceLocation FLOW_VIEW = new ResourceLocation(ShadersCompanion.MOD_ID, "fog_flow_view");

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
    private static float rain;
    private static float thunder;
    private static float time;
    /** The share of the rain that falls at the camera (NaN: take the map's as it is), and where the camera was then. */
    private static float rainHere = Float.NaN;
    private static double rainX;
    private static double rainZ;
    private static final float[] info = new float[INFO_WIDTH * INFO_HEIGHT * 4];
    private static FloatBuffer infoBuffer;
    /** Why the mod keeps no fog now; null while it does. */
    private static String off = "not started";
    private static double millisAverage;

    private Fog() {
    }

    static void register(TextureManager manager) {
        manager.register(new ResourceLocation(ShadersCompanion.MOD_ID, "fog_info"), INFO);
        manager.register(FLOW_VIEW, FogFlow.VIEW_TEXTURE);
        INFO.allocate(INFO_WIDTH, INFO_HEIGHT);
        FogGround.register();
        FogNear.register();
        FogFlow.register();
        FogConfig.load();
    }

    /**
     * The 3D texture a pack binds for {@code shaderscompanion:fog_map}, {@code fog_near} or {@code fog_flow}, or null for
     * other names. The last two need the lattice kept.
     */
    public static IntSupplier textureForPack(String location) {
        return switch (location) {
            case "fog_map" -> () -> {
                CompanionTexture.countRequest(CompanionTexture.FOG);
                return FogGround.texture();
            };
            case FogNear.NAME -> () -> {
                CompanionTexture.countRequest(CompanionTexture.FOG);
                CompanionTexture.countRequest(CompanionTexture.LATTICE);
                return FogNear.texture();
            };
            case FogFlow.NAME -> () -> {
                CompanionTexture.countRequest(CompanionTexture.FOG);
                CompanionTexture.countRequest(CompanionTexture.LATTICE);
                CompanionTexture.countRequest(CompanionTexture.FOG_FLOW);
                return FogFlow.texture();
            };
            default -> null;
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
            off = mc.level == null ? "no world loaded" : !Config.ENABLED.get() ? "turned off (the mod is off)"
                    : !Config.FOG.get() ? "turned off in the config (fog)" : "no shader pack in use";
            return;
        }
        if (!demand.update()) {
            unlink();
            off = "the shader pack doesn't read it (its own fog)";
            return;
        }
        String dimension = mc.level.dimension().location().toString();
        FogConfig.Profile p = FogConfig.profile(dimension);
        if (!linked || level != mc.level || configVersion != FogConfig.version()) {
            if (level != mc.level) {
                wetness = Double.NaN;
                FogFlow.reset();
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
            writeInfo(0.0F, null, null, partialTick);
            off = "no profile for " + dimension + " in " + FogConfig.FILE + ": the shader pack's own fog";
            return;
        }
        Vec3 at = camera.getPosition();
        FogGround.frame(at.x, at.z);
        FogNear.update(Mth.floor(at.x) >> 4, Mth.floor(at.y) >> 4, Mth.floor(at.z) >> 4);
        updateWeather(mc.level, at, partialTick);
        double seconds = WorldClock.seconds();
        FogFlow.frame(mc.level, at, p.wind(1.0, 0.0), seconds, mc.isPaused(), partialTick);
        writeInfo(FogGround.filled() ? MAGIC : 0.0F, p, camera, partialTick);
        off = null;
    }

    /** For the debug overlay, the status command and the dev checks. */
    public static String status() {
        return off != null ? off : level == null ? "no world loaded" : String.format(Locale.ROOT, "%s: %.0f%% of its fog at this hour, %.0f%% where it rains (rain %.2f, thunder %.2f, ground %.0f%% wet), styles %s; %s; %s; %s; render thread %.3f ms a frame",
                level.dimension().location(), hour(profile.hours, time) * 100.0F, amount(profile.hours) * 100.0F, rain, thunder, wetness * 100.0,
                profile.styles.isEmpty() ? "none" : String.join(", ", profile.styles.stream().map(FogConfig.Style::name).toList()),
                FogGround.status(), Lattice.kept() ? FogNear.status() : "near field waiting for the lattice", FogFlow.status(), millisAverage);
    }

    /** The hour, the rain and how wet the ground is, for {@link #amount}; how much of the rain falls at the camera. */
    private static void updateWeather(ClientLevel world, Vec3 camera, float partialTick) {
        rain = world.getRainLevel(partialTick);
        thunder = world.getThunderLevel(partialTick);
        time = world.dimensionType().hasFixedTime() ? 0.77F : world.getTimeOfDay(partialTick);
        double seconds = WorldClock.seconds();
        double elapsed = Math.max(0.0, Math.min(1.0, seconds - lastSeconds));
        lastSeconds = seconds;
        if (Double.isNaN(wetness)) {
            wetness = rain;
        }
        wetness += (rain - wetness) * (1.0 - Math.exp(-elapsed / (rain > wetness ? WETTING : DRYING)));
        if (!FogGround.filled()) {
            rainHere = Float.NaN;
            return;
        }
        // The map changes in steps as land becomes known: worked off, unless the camera was moved elsewhere. NaN while it
        // doesn't hold the land there yet
        float there = FogGround.rainAt(camera.x, camera.z);
        boolean jumped = Math.hypot(camera.x - rainX, camera.z - rainZ) > RAIN_JUMP;
        rainHere = Float.isNaN(rainHere) || jumped ? there : rainHere + (there - rainHere) * (float) (1.0 - Math.exp(-elapsed / RAIN_EASE));
        rainX = camera.x;
        rainZ = camera.z;
    }

    /** The shader pack's uniform {@code scRainHere}: the share of the rain that falls at the camera, plus 1; 0 without a map. */
    public static float rainUniform() {
        return FogGround.filled() && !Float.isNaN(rainHere) ? 1.0F + rainHere : 0.0F;
    }

    /**
     * How much of its fog a place or a layer has now where rain or snow falls, 0 to 1: the hour's share, at least the rain's,
     * and what wet ground gives off after it. Where it never falls, the hour's alone ({@link #hour}).
     */
    private static float amount(FogConfig.Hours hours) {
        return Math.max(hour(hours, time), Math.max(hours.rain() * rain, hours.afterRain() * (float) wetness * (1.0F - rain)));
    }

    /**
     * The hour's share; {@code time} as Minecraft's getTimeOfDay: 0 noon, 0.25 sunset, 0.5 midnight, 0.75 sunrise. Fog
     * gathers through the night, is thickest just after sunrise and burns off within about two hours (of 24) of sun.
     */
    static float hour(FogConfig.Hours p, float time) {
        float t = time - (float) Math.floor(time);
        if (t < 0.17F) {
            return p.noon();
        }
        if (t < 0.25F) {
            return Mth.lerp(ease((t - 0.17F) / 0.08F), p.noon(), p.dusk());
        }
        if (t < 0.4F) {
            return Mth.lerp(ease((t - 0.25F) / 0.15F), p.dusk(), p.night());
        }
        if (t < 0.66F) {
            return p.night();
        }
        if (t < 0.755F) {
            return Mth.lerp(ease((t - 0.66F) / 0.095F), p.night(), p.dawn());
        }
        if (t < 0.785F) {
            return p.dawn();
        }
        return t < 0.88F ? Mth.lerp(ease((t - 0.785F) / 0.095F), p.dawn(), p.noon()) : p.noon();
    }

    private static float ease(float v) {
        return v * v * (3.0F - 2.0F * v);
    }

    private static void writeInfo(float magic, FogConfig.Profile p, Camera camera, float partialTick) {
        float[] t = info;
        Arrays.fill(t, 0.0F);
        t[0] = magic;
        t[1] = PROTOCOL;
        t[2] = p != null ? 1.0F : 0.0F;
        t[3] = magic != 0.0F && Lattice.kept() ? FogNear.width() : 0.0F;
        if (p != null) {
            double seconds = WorldClock.seconds();
            t[4] = p.styles.size();
            t[5] = (float) wrap(seconds, 4096.0);
            t[6] = Double.isNaN(wetness) ? 0.0F : (float) wetness;
            t[7] = p.lampGlow;
            t[8] = p.color[0];
            t[9] = p.color[1];
            t[10] = p.color[2];
            t[11] = -1.0E30F;
            t[12] = FogGround.centreBlockX();
            t[13] = FogGround.centreBlockZ();
            t[14] = FogGround.TEXEL;
            if (FogFlow.width() > 0) {
                t[16] = FogFlow.minX();
                t[17] = FogFlow.minY();
                t[18] = FogFlow.minZ();
                t[19] = FogFlow.width();
                t[20] = FogFlow.windX();
                t[21] = FogFlow.windZ();
                t[22] = FogFlow.HEIGHT;
            }
            t[23] = -1.0E30F;
            t[32] = rain;
            t[33] = thunder;
            writeCabin(t, camera, partialTick);
            for (int s = 0; s < p.styles.size(); s++) {
                writeStyle(t, (1 + s) * INFO_WIDTH * 4, p, p.styles.get(s), seconds);
            }
        }
        if (infoBuffer == null) {
            infoBuffer = MemoryUtil.memAllocFloat(info.length);
        }
        infoBuffer.clear();
        infoBuffer.put(t).flip();
        INFO.writeRows(infoBuffer, INFO_WIDTH, INFO_HEIGHT);
    }

    /** The box around a closed vehicle's rider that has no fog (texels 6 and 7 of the head), as the camera's entity rides one. */
    private static void writeCabin(float[] t, Camera camera, float partialTick) {
        Entity rider = camera.getEntity();
        Entity vehicle = rider == null ? null : rider.getVehicle();
        FogConfig.Cabin cabin = vehicle == null ? null : FogConfig.cabin(vehicle);
        if (cabin == null || Math.min(cabin.width(), Math.min(cabin.height(), cabin.length())) <= 0.0F) {
            return;
        }
        Vec3 middle = rider.getEyePosition(partialTick).subtract(camera.getPosition());
        t[24] = (float) middle.x;
        t[25] = (float) middle.y;
        t[26] = (float) middle.z;
        t[27] = (float) Math.toRadians(vehicle.getViewYRot(partialTick));
        t[28] = cabin.width();
        t[29] = cabin.height();
        t[30] = cabin.length();
        t[31] = 1.0F;
    }

    /**
     * A style's layers that have fog at this hour, side by side from its row's start: (what its height counts from, how
     * strictly it gathers in 31 steps << 2 and how far from its middle it reaches << 7; height, or the share of the hour for
     * the hollows where it rains; half its thickness; extinction per block now where it stays dry), (tint, extinction where
     * it rains or snows, never less), (patches, swell, size, soft), (drift x, drift z, a number of its own, wind speed
     * times). One with both extinctions 0 ends them.
     * Raises the head's most layers of any style and highest reach of any layer above the ground and in the world.
     */
    private static void writeStyle(float[] t, int at, FogConfig.Profile p, FogConfig.Style style, double seconds) {
        int written = 0;
        for (int l = 0; l < style.layers().size(); l++) {
            FogConfig.Layer layer = style.layers().get(l);
            FogConfig.Hours hours = layer.hours() == null ? p.hours : layer.hours();
            float amount = amount(hours);
            float most = EXTINCTION * p.density * layer.density();
            if (most * amount < 1.0E-5F) {
                continue;
            }
            boolean hollows = layer.from() == FogConfig.FROM_HOLLOWS;
            boolean land = layer.from() == FogConfig.FROM_LAND;
            float reach = layer.thickness() * 2.6F + layer.swell();
            t[at] = layer.from() | Math.round(layer.gathers() * 31.0F) << 2 | Mth.ceil(hollows ? layer.swell() : reach) << 7;
            t[at + 1] = hollows ? amount : land ? layer.height() * p.height : layer.height();
            t[at + 2] = hollows ? layer.thickness() / 12.0F : layer.thickness() * 0.5F;
            t[at + 3] = most * hour(hours, time);
            if (layer.from() == FogConfig.FROM_ALTITUDE) {
                t[23] = Math.max(t[23], layer.height() + reach);
            } else {
                // (the pack adds twice the mist's depth in the map, enough for hollows of ordinary thickness)
                t[11] = Math.max(t[11], !hollows ? t[at + 1] + reach : t[at + 2] > 1.2F ? 70.0F * p.height * t[at + 2] : layer.swell() + 6.0F);
            }
            System.arraycopy(layer.color(), 0, t, at + 4, 3);
            t[at + 7] = most * amount;
            t[at + 8] = layer.patches();
            t[at + 9] = layer.swell();
            t[at + 10] = layer.size();
            t[at + 11] = layer.soft();
            double[] wind = p.wind(layer.wind(), layer.turn());
            double period = WRAP_BILLOWS * layer.size();
            t[at + 12] = (float) wrap(wind[0] * seconds, period);
            t[at + 13] = (float) wrap(wind[1] * seconds, period);
            t[at + 14] = l;
            t[at + 15] = layer.wind();
            at += LAYER_TEXELS * 4;
            t[15] = Math.max(t[15], ++written);
        }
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
            FogGround.release();
            FogNear.release();
            FogFlow.release();
            writeInfo(0.0F, null, null, 0.0F);
        }
    }

    /** An explosion the client hears of: it blows the fog apart. Ignored off the main thread. */
    public static void explosion(double x, double y, double z, float power) {
        if (linked && !failed && Minecraft.getInstance().isSameThread()) {
            FogFlow.blast(x, y, z, power);
        }
    }

    /** One of the game's explosion particles, {@code puff} a small one: an explosion of its own where none is known. */
    public static void explosionParticle(double x, double y, double z, boolean puff) {
        if (linked && !failed && Minecraft.getInstance().isSameThread()) {
            FogFlow.blastParticle(x, y, z, puff);
        }
    }

    /** {@code /shaderscompanion fog flow}: shows or hides the picture of the air's movement; returns what to say. */
    public static String toggleFlowView() {
        FogFlow.viewShown = !FogFlow.viewShown;
        return !FogFlow.viewShown ? "Air movement hidden" : FogFlow.width() > 0 ? "Air movement shown"
                : "Air movement shown once the shader pack reads it (ABZA Shader: Fluid Fog Dynamics)";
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
                FogGround.tick();
            }
        } catch (Throwable t) {
            fail(t);
        }
    }

    /** Stops the fog for the session after an error; the info says so, and the pack draws its own. */
    private static void fail(Throwable t) {
        failed = true;
        off = "stopped after an error: " + t;
        ShadersCompanion.LOGGER.error("Shaders Companion stopped the fog after an error", t);
        try {
            FogGround.stop();
            writeInfo(0.0F, null, null, 0.0F);
        } catch (Throwable ignored) {
            // The info keeps what it had
        }
    }

    /** {@code /shaderscompanion fog status}. */
    public static List<String> statusLines() {
        List<String> lines = new ArrayList<>();
        lines.add("Fog: " + status());
        lines.add("Config: " + FogConfig.FILE + ", profiles: " + (FogConfig.profiles().isEmpty() ? "none" : String.join(", ", FogConfig.profiles().keySet()))
                + (FogConfig.problems().isEmpty() ? "" : "; " + FogConfig.problems().size() + " problems, the first: " + FogConfig.problems().get(0)));
        if (linked && profile != null) {
            lines.add("Here: " + here());
        }
        return lines;
    }

    /** What the fog's textures hold where the camera is, for the status command and the dev checks. */
    public static String here() {
        return at(Minecraft.getInstance().gameRenderer.getMainCamera().getPosition())
                + (Float.isNaN(rainHere) ? "; the rain at the camera not known yet" : String.format(Locale.ROOT, "; the rain at the camera %.3f", rainHere));
    }

    /** The same at any place. */
    public static String at(Vec3 at) {
        int x = Mth.floor(at.x);
        int y = Mth.floor(at.y);
        int z = Mth.floor(at.z);
        float[] map = FogGround.valueForChecks(x, z);
        int[] near = FogNear.texelForChecks(x, y, z);
        float[] flow = FogFlow.valueForChecks(x, y, z);
        StringBuilder styles = new StringBuilder();
        for (int s = 0; map != null && profile != null && s < profile.styles.size(); s++) {
            if (map[4 + s] > 0.005F) {
                styles.append(String.format(Locale.ROOT, ", %s %.2f", profile.styles.get(s).name(), map[4 + s]));
            }
        }
        return (map == null ? "map not ready" : String.format(Locale.ROOT, "ground %.1f, mist up to %.1f, collects %.2f, moisture %.2f%s", map[1], map[0], map[2], map[3], styles))
                + (map == null ? "" : String.format(Locale.ROOT, "; %s", falls(map[16], map[17], map[18])))
                + (near == null ? "; no near field" : String.format(Locale.ROOT, "; outside air %.2f, sky light %.2f, lamp light %.2f", near[2] / 255.0, near[0] / 255.0,
                near[1] / 255.0)) + (flow == null ? "" : String.format(Locale.ROOT, "; the air moves %.1f blocks/s apart from the wind and carries %.2f of the fog",
                Math.sqrt(flow[0] * flow[0] + flow[1] * flow[1] + flow[2] * flow[2]), flow[3]));
    }

    /** What the rain map says falls at a place while it rains. */
    private static String falls(float share, float snow, float wide) {
        String what = share < 0.05F ? "stays dry when it rains" : snow > 0.95F * share ? "snow falls here" : snow < 0.05F * share ? "rain falls here" : "rain and snow fall here";
        return String.format(Locale.ROOT, "%s (%.2f, snow %.2f, around %.2f; now %.2f)", what, share, snow, wide, share * rain);
    }

    /** {@code /shaderscompanion fog reload}. */
    public static String reload() {
        return FogConfig.load();
    }

    /** {@code /shaderscompanion fog dump}: the ground map around the camera as two PNGs in screenshots, -map and -rain; returns the first's name. */
    public static String dump() throws IOException {
        File folder = new File(Minecraft.getInstance().gameDirectory, "screenshots");
        folder.mkdirs();
        String name = "shaderscompanion-fog-" + new SimpleDateFormat("yyyy-MM-dd_HH.mm.ss").format(new Date()) + "-map.png";
        write(FogGround.picture(), new File(folder, name));
        write(FogGround.rainPicture(), new File(folder, name.replace("-map.png", "-rain.png")));
        return name;
    }

    private static void write(int[] pixels, File file) throws IOException {
        try (NativeImage image = new NativeImage(FogGround.SIZE, FogGround.SIZE, false)) {
            for (int i = 0; i < pixels.length; i++) {
                image.setPixelRGBA(i % FogGround.SIZE, i / FogGround.SIZE, pixels[i]);
            }
            image.writeToFile(file);
        }
    }
}
