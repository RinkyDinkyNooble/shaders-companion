package com.rinkynooble.shaderscompanion.client.cloud;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.client.game.ClientCalls;
import com.rinkynooble.shaderscompanion.client.gl.PixelTransfer;
import com.rinkynooble.shaderscompanion.client.gl.Texture3D;
import com.rinkynooble.shaderscompanion.client.pack.CompanionTexture;
import com.rinkynooble.shaderscompanion.client.pack.Feature;
import com.rinkynooble.shaderscompanion.client.pack.TextureDemand;
import com.rinkynooble.shaderscompanion.client.pack.TextureNames;
import com.rinkynooble.shaderscompanion.client.settings.Config;
import com.rinkynooble.shaderscompanion.client.settings.LiveSettings;
import com.rinkynooble.shaderscompanion.client.world.WorldClock;
import com.rinkynooble.shaderscompanion.compat.LevelCalls;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.system.MemoryUtil;

/**
 * Companion clouds (API.md, "Clouds"): the mod keeps the cloud field, the shader pack draws
 * and lights it. Six textures, written only while the pack binds them: {@code clouds_info} (the wind, the clock, the
 * layer and the look, every frame), {@code clouds_map} (the climate per column, {@link CloudClimate}),
 * {@code clouds_noise}, {@code clouds_shape} and {@code clouds_detail} (the noise, {@link CloudNoiseTextures}) and {@code clouds_disturb} (what entities carved, {@link CloudDisturbance}). The settings are per dimension
 * ({@link CloudConfig}); a dimension without a profile is left to the pack (enabled 0). The wind and the clock run on
 * the world's time ({@link WorldClock}), so the clouds are at the same place for every player; how cloudy it is over land
 * whose biomes a player's game doesn't know can differ ({@link CloudClimate}).
 */
public final class Clouds {
    static final int PROTOCOL = 1;
    static final float MAGIC = 4245.0F;
    static final int INFO_WIDTH = 8;
    /** Blocks per texture period at size 1: the shape, the detail and the 2D (coverage) noise. */
    private static final float SHAPE_PERIOD = 1024.0F;
    private static final float DETAIL_PERIOD = 128.0F;
    private static final float NOISE_PERIOD = 8192.0F;
    /** The wind's offset wraps here: every noise period divides it, so the wrap doesn't show. */
    static final double WRAP = 65536.0;
    /** Seconds of a tick, and the longest time since the last one within which entities carve all the way from there. */
    private static final double TICK = 0.05;
    private static final double LONGEST_TICK = 1.0;

    static final TextureDemand demand = new TextureDemand();
    private static final CompanionTexture INFO = new CompanionTexture(demand, GL30C.GL_RGBA32F, GL11C.GL_RGBA, GL11C.GL_FLOAT, GL11C.GL_NEAREST);
    static final CompanionTexture MAP = new CompanionTexture(demand, GL11C.GL_RGBA8, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, GL11C.GL_LINEAR).repeating();

    /** The clouds' worker: the noise, the climate tiles. */
    static final ExecutorService WORKER = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "Shaders Companion clouds");
        thread.setDaemon(true);
        thread.setPriority(Thread.NORM_PRIORITY - 1);
        return thread;
    });

    private static final Feature feature = new Feature("Volumetric Cloudscapes", Config.CLOUDS, demand, Clouds::unlink);
    private static int disturbTexture;
    private static boolean disturbAllocated;

    // The link
    private static ClientLevel level;
    private static CloudConfig.Profile profile;
    private static final LiveSettings<CloudConfig> settings = new LiveSettings<>(CloudConfig.FILE, CloudConfig::notHere);

    // This frame's wind and clock
    private static double offsetX;
    private static double offsetZ;
    private static double lastOffsetX = Double.NaN;
    private static double lastOffsetZ = Double.NaN;
    private static double lastStampSeconds = Double.NaN;
    private static float clock;
    private static float rain;
    private static float thunder;
    private static final float[] info = new float[INFO_WIDTH * 4];
    private static FloatBuffer infoBuffer;

    // For the status line
    private static long frameNanos;
    private static long frameNanosMax;
    private static long frameNanosMaxShown;
    private static long frameNanosSum;
    private static int framesSummed;
    private static double frameMillisAverage;
    private static long windowStart;

    private Clouds() {
    }

    // Registration and binding

    /** At the client's start. */
    public static void loadSettings() {
        CloudConfig.FILE.load();
    }

    /** Names the textures for shader packs (no GL work). */
    public static void name(TextureNames names) {
        names.flat("clouds_info", INFO);
        names.flat("clouds_map", MAP);
        CloudNoiseTextures.name(names);
        names.volume("clouds_disturb", demand.counting(() -> disturbTexture));
    }

    /** At startup with the other textures (render thread): the 2D textures 1 x 1, the 3D ones 1 x 1 x 1. */
    public static void allocate() {
        INFO.allocate(INFO_WIDTH, 1);
        MAP.allocate(1, 1);
        CloudNoiseTextures.allocate();
        disturbTexture = Texture3D.placeholder(GL30C.GL_RG16F, GL11C.GL_REPEAT, 0, 0, 0, 0);
    }

    // The frame and the tick

    /** Each frame before the world is drawn (render thread). */
    public static void frame(Camera camera, float partialTick) {
        long start = System.nanoTime();
        feature.frame(() -> work(Minecraft.getInstance(), camera, partialTick));
        frameNanos = System.nanoTime() - start;
        frameNanosMax = Math.max(frameNanosMax, frameNanos);
        frameNanosSum += frameNanos;
        framesSummed++;
        if (start - windowStart > 1_000_000_000L) {
            windowStart = start;
            frameNanosMaxShown = frameNanosMax;
            frameMillisAverage = framesSummed == 0 ? 0.0 : frameNanosSum / 1.0e6 / framesSummed;
            frameNanosMax = 0;
            frameNanosSum = 0;
            framesSummed = 0;
        }
    }

    /** For the debug overlay and the status command. */
    public static String status() {
        return feature.off() != null ? feature.off() : statusLine(profile);
    }

    private static void work(Minecraft mc, Camera camera, float partialTick) {
        CloudNoiseTextures.update();
        CloudConfig.Profile p = CloudConfig.FILE.get().dimensions().of(LevelCalls.dimension(mc.level));
        if (!feature.linked() || level != mc.level || (p == null) != (profile == null)) {
            start(mc.level, p);
        } else if (p != profile) {
            change(p);
        }
        double seconds = WorldClock.seconds();
        rain = mc.level.getRainLevel(partialTick);
        thunder = mc.level.getThunderLevel(partialTick);
        clock = (float) floorMod(seconds, CloudDisturbance.CLOCK_PERIOD);
        if (p != null) {
            double[] offset = wind(p, seconds);
            offsetX = offset[0];
            offsetZ = offset[1];
            if (!Double.isNaN(lastOffsetX) && (Math.abs(offsetX - lastOffsetX) > WRAP / 2 || Math.abs(offsetZ - lastOffsetZ) > WRAP / 2)) {
                // The offset wrapped: cloud space jumped by 65536 blocks
                CloudDisturbance.clear();
            }
            lastOffsetX = offsetX;
            lastOffsetZ = offsetZ;
            Vec3 position = ClientCalls.position(camera);
            CloudClimate.frame(position.x, position.z, rain, thunder);
            CloudDisturbance.place(position.x - offsetX, position.y, position.z - offsetZ, p.base, p.top);
            if (CloudDisturbance.pending()) {
                try (PixelTransfer transfer = PixelTransfer.save3D()) {
                    CloudDisturbance.upload(disturbTexture);
                }
            } else {
                CloudDisturbance.bricksLastFrame = 0;
            }
        } else {
            offsetX = 0.0;
            offsetZ = 0.0;
        }
        writeInfo(CloudNoiseTextures.ready() ? MAGIC : 0.0F, CloudNoiseTextures.ready() ? p : null);
    }

    /** Another world, or the first frame the pack reads the clouds: the map and the wakes start over. */
    private static void start(ClientLevel world, CloudConfig.Profile p) {
        feature.link();
        level = world;
        profile = p;
        forgetWakes();
        if (!disturbAllocated) {
            disturbAllocated = true;
            try (PixelTransfer transfer = PixelTransfer.save3D()) {
                GL11C.glBindTexture(GL12C.GL_TEXTURE_3D, disturbTexture);
                GL12C.glTexImage3D(GL12C.GL_TEXTURE_3D, 0, GL30C.GL_RG16F, CloudDisturbance.SX, CloudDisturbance.SY, CloudDisturbance.SZ, 0, GL30C.GL_RG,
                        GL30C.GL_HALF_FLOAT, (ByteBuffer) null);
            }
        }
        if (p != null) {
            MAP.allocate(CloudClimate.SIZE, CloudClimate.SIZE);
            CloudClimate.start(p, world);
        } else {
            CloudClimate.stop();
        }
    }

    /** Other settings for the same world, shown at once but for the map, which is worked out again bit by bit. */
    private static void change(CloudConfig.Profile p) {
        if (p.windHeading != profile.windHeading || p.windSpeed != profile.windSpeed) {
            // How far the clouds have drifted is the wind times the world's time: with another wind they are elsewhere
            forgetWakes();
        }
        profile = p;
        CloudClimate.change(p);
    }

    private static void forgetWakes() {
        lastOffsetX = Double.NaN;
        lastOffsetZ = Double.NaN;
        lastStampSeconds = Double.NaN;
        CloudDisturbance.clear();
    }

    /** The info says the clouds aren't kept; the next frame with work starts over, noise that wasn't all there too. */
    private static void unlink() {
        level = null;
        writeInfo(0.0F, null);
        CloudClimate.stop();
        CloudNoiseTextures.interrupted();
    }

    /** The worker couldn't make a part of the map: the clouds stop, and are tried again as after any error. */
    static void failed(Throwable t) {
        Minecraft.getInstance().execute(() -> feature.fail(t));
    }

    /** The end of each client tick: entities carve the clouds, loaded chunks give their biomes (multiplayer), the config is checked for changes. */
    public static void clientTick() {
        feature.run(Clouds::tick);
    }

    private static void tick() {
        if (Config.CLOUDS.get()) {
            settings.tick();
        }
        Minecraft mc = Minecraft.getInstance();
        CloudConfig.Profile p = profile;
        if (!feature.linked() || p == null || mc.level == null || mc.level != level) {
            CloudDisturbance.stampsLastTick = 0;
            CloudDisturbance.entitiesLastTick = 0;
            return;
        }
        // Entities are where they will be drawn at the next tick, and were where they were at the last one: the wind's
        // offsets of those moments by the clock the clouds are drawn with. After a stretch without ticks (a freeze, the
        // pack loading) the clouds have moved on without them: only this tick's way is carved
        double now = WorldClock.seconds() + TICK;
        double passed = now - lastStampSeconds;
        double before = passed >= 0.0 && passed <= LONGEST_TICK ? lastStampSeconds : now - TICK;
        lastStampSeconds = now;
        double[] windBefore = wind(p, before);
        double[] windNow = wind(p, now);
        Vec3 camera = ClientCalls.position(ClientCalls.camera());
        if (Math.abs(windNow[0] - windBefore[0]) < WRAP / 2 && Math.abs(windNow[1] - windBefore[1]) < WRAP / 2) {
            // (Not across a wrap of the offset, which would carve a streak across the window; the frame clears it all then)
            CloudDisturbance.tick(mc.level, p, mc.getCameraEntity(), camera, windBefore, windNow, (float) floorMod(now - TICK, CloudDisturbance.CLOCK_PERIOD), now);
        }
        CloudClimate.tick(camera.x, camera.z);
    }

    /** How far the clouds have drifted by a moment of the world's time, {x, z}, wrapped. */
    private static double[] wind(CloudConfig.Profile p, double seconds) {
        return new double[]{floorMod(p.windX() * seconds, WRAP), floorMod(p.windZ() * seconds, WRAP)};
    }

    private static double floorMod(double value, double period) {
        return value - period * Math.floor(value / period);
    }

    /** Blocks per period of a noise texture at the profile's size, rounded so a whole number of periods fits in the wrap. */
    static float period(float base, float size) {
        return (float) (WRAP / Math.max(1L, Math.round(WRAP / (base * size))));
    }

    // The info texture

    private static void writeInfo(float magic, CloudConfig.Profile p) {
        float[] t = info;
        Arrays.fill(t, 0.0F);
        t[0] = magic;
        t[1] = PROTOCOL;
        t[2] = p != null ? 1.0F : 0.0F;
        t[3] = CloudClimate.TEXEL;
        if (p != null) {
            t[4] = (float) offsetX;
            t[5] = (float) offsetZ;
            t[6] = clock;
            t[7] = rain;
            t[8] = p.base;
            t[9] = p.top;
            t[10] = p.coverage;
            t[11] = p.density;
            t[12] = period(SHAPE_PERIOD, p.size);
            t[13] = period(DETAIL_PERIOD, p.size);
            t[14] = period(NOISE_PERIOD, p.size);
            t[15] = p.detail;
            System.arraycopy(CloudClimate.tint(), 0, t, 16, 3);
            t[19] = p.ambient;
            t[20] = p.phaseForward;
            t[21] = p.phaseBack;
            t[22] = p.phaseBlend;
            t[23] = p.powder;
            t[24] = CloudDisturbance.centreX();
            t[25] = CloudDisturbance.centreY();
            t[26] = CloudDisturbance.centreZ();
            t[27] = CloudDisturbance.TEXEL;
            t[28] = p.heal;
            t[29] = thunder;
            t[30] = CloudClimate.mapCentreX();
            t[31] = CloudClimate.mapCentreZ();
        }
        if (infoBuffer == null) {
            infoBuffer = MemoryUtil.memAllocFloat(INFO_WIDTH * 4);
        }
        infoBuffer.clear();
        infoBuffer.put(t).flip();
        INFO.writeRow(infoBuffer, INFO_WIDTH);
    }

    // Status and commands

    private static String statusLine(CloudConfig.Profile p) {
        String noiseState = CloudNoiseTextures.status();
        String cost = String.format(Locale.ROOT, "render thread %.3f ms a frame (most %.3f in the last second), wakes %.3f ms a tick", frameMillisAverage,
                frameNanosMaxShown / 1.0e6, CloudDisturbance.tickNanos / 1.0e6);
        if (p == null) {
            return "none in " + LevelCalls.dimension(level) + " (" + CloudConfig.FILE.fileName() + "): the shader pack's own clouds; " + noiseState + "; " + cost;
        }
        return String.format(Locale.ROOT, "%s %s, %s; %s; %s; wakes: %d entities carved %d texels last tick, %d bricks uploaded last frame; %s",
                CloudNoiseTextures.ready() ? "for the shader pack:" : "starting (the pack's own clouds until the noise is up):", LevelCalls.dimension(level), p.describe(), CloudClimate.status(), noiseState,
                CloudDisturbance.entitiesLastTick, CloudDisturbance.stampsLastTick, CloudDisturbance.bricksLastFrame, cost);
    }

    /** {@code /shaderscompanion clouds status}. */
    public static List<String> statusLines() {
        List<String> lines = new ArrayList<>();
        lines.add("Clouds: " + status());
        lines.addAll(settings.status(CloudConfig.FILE.get().dimensions()));
        if (feature.linked()) {
            lines.add("Info: " + infoText());
        }
        return lines;
    }

    /** {@code /shaderscompanion clouds reload}. */
    public static String reload() {
        return CloudConfig.FILE.reload();
    }

    /** The info texture's eight texels as last written, for the status command and the dump. */
    private static String infoText() {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < INFO_WIDTH; i++) {
            text.append(i == 0 ? "" : " | ").append("t").append(i).append(String.format(Locale.ROOT, " (%.3f, %.3f, %.3f, %.3f)", info[i * 4], info[i * 4 + 1],
                    info[i * 4 + 2], info[i * 4 + 3]));
        }
        return text.toString();
    }

    /**
     * {@code /shaderscompanion clouds dump}: the climate map around the camera, the 2D noise, slice z 0 of the shape and
     * the detail noise, and the wakes' slice at the camera's height, as PNG files in screenshots; returns the prefix.
     */
    public static String dump() throws IOException {
        File folder = new File(Minecraft.getInstance().gameDirectory, "screenshots");
        folder.mkdirs();
        String prefix = "shaderscompanion-clouds-" + new SimpleDateFormat("yyyy-MM-dd_HH.mm.ss").format(new Date());
        if (CloudClimate.started()) {
            savePicture(CloudClimate.picture(), CloudClimate.SIZE * 2, 1, new File(folder, prefix + "-map.png"));
        }
        CloudNoiseTextures.savePictures(folder, prefix);
        CloudConfig.Profile p = profile;
        if (feature.linked() && p != null) {
            Vec3 camera = ClientCalls.position(ClientCalls.camera());
            savePicture(CloudDisturbance.picture(camera.y, clock, p.heal), CloudDisturbance.SX * 2, 2, new File(folder, prefix + "-disturb.png"));
        }
        ShadersCompanion.LOGGER.info("Shaders Companion clouds: dumped as screenshots/{}-*.png; {}", prefix, infoText());
        return prefix;
    }

    /** Writes ABGR pixels, {@code scale} times as large. */
    static void savePicture(int[] abgr, int width, int scale, File file) throws IOException {
        int[] pixels = new int[abgr.length * scale * scale];
        for (int i = 0; i < pixels.length; i++) {
            int x = i % (width * scale);
            int y = i / (width * scale);
            pixels[i] = abgr[y / scale * width + x / scale];
        }
        ClientCalls.savePicture(pixels, width * scale, file);
    }
}
