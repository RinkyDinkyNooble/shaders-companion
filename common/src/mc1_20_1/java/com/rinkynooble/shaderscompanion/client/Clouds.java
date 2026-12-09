package com.rinkynooble.shaderscompanion.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.rinkynooble.shaderscompanion.ShadersCompanion;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.IntSupplier;
import net.irisshaders.iris.api.v0.IrisApi;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.system.MemoryUtil;

/**
 * Companion clouds (API.md, "Clouds"; research/clouds/DESIGN.md): the mod keeps the cloud field, the shader pack draws
 * and lights it. Six textures, written only while the pack binds them: {@code clouds_info} (the wind, the clock, the
 * layer and the look, every frame), {@code clouds_map} (the climate per column, {@link CloudClimate}),
 * {@code clouds_noise}, {@code clouds_shape} and {@code clouds_detail} (the noise, {@link CloudNoise}, generated once
 * per game) and {@code clouds_disturb} (what entities carved, {@link CloudDisturbance}). The settings are per dimension
 * ({@link CloudConfig}); a dimension without a profile is left to the pack (enabled 0). The wind and the clock run on
 * the world's game time, so every player sees the same clouds at the same moment.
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

    static final String INFO_NAME = "clouds_info";
    static final String MAP_NAME = "clouds_map";
    static final String NOISE_NAME = "clouds_noise";
    static final String SHAPE_NAME = "clouds_shape";
    static final String DETAIL_NAME = "clouds_detail";
    static final String DISTURB_NAME = "clouds_disturb";

    static final CompanionTexture INFO = new CompanionTexture(CompanionTexture.CLOUDS, GL30C.GL_RGBA32F, GL11C.GL_RGBA, GL11C.GL_FLOAT, GL11C.GL_NEAREST);
    static final CompanionTexture MAP = new CompanionTexture(CompanionTexture.CLOUDS, GL11C.GL_RGBA8, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, GL11C.GL_LINEAR).repeating();
    static final CompanionTexture NOISE = new CompanionTexture(CompanionTexture.CLOUDS, GL11C.GL_RGBA8, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, GL11C.GL_LINEAR).repeating();

    /** The clouds' worker: the noise, the climate tiles. */
    static final ExecutorService WORKER = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "Shaders Companion clouds");
        thread.setDaemon(true);
        thread.setPriority(Thread.NORM_PRIORITY - 1);
        return thread;
    });

    private static final TextureDemand demand = new TextureDemand(CompanionTexture.CLOUDS);
    private static int shapeTexture;
    private static int detailTexture;
    private static int disturbTexture;
    private static boolean disturbAllocated;

    // The noise: generated on the worker, then uploaded a part a frame
    private static CompletableFuture<CloudNoise.Result> noiseJob;
    private static CloudNoise.Result noise;
    private static int noiseStep;
    private static boolean noiseReady;
    private static long noiseMillis = -1;
    /** Kept for the dump: slice z = 0 of the shape and the detail (level 0), and the 2D noise. */
    private static byte[] shapeSlice;
    private static byte[] detailSlice;
    private static byte[] noise2d;

    // The link
    private static boolean failed;
    private static boolean linked;
    private static ClientLevel level;
    private static CloudConfig.Profile profile;
    private static int configVersion = -1;
    private static int ticks;

    // This frame's wind and clock
    private static double offsetX;
    private static double offsetZ;
    private static double lastOffsetX = Double.NaN;
    private static double lastOffsetZ = Double.NaN;
    private static float clock;
    private static float rain;
    private static float thunder;
    private static final float[] info = new float[INFO_WIDTH * 4];
    private static FloatBuffer infoBuffer;

    // For the status line
    public static String status = "not started";
    private static long frameNanos;
    private static long frameNanosMax;
    private static long frameNanosMaxShown;
    private static long frameNanosSum;
    private static int framesSummed;
    private static double frameMillisAverage;
    private static long windowStart;
    private static final long[] partMax = new long[3];
    private static final long[] partMaxShown = new long[3];
    /** A dev check's switch: biomes from the loaded chunks only, as in multiplayer. */
    private static boolean loadedChunksOnly;

    private Clouds() {
    }

    // Registration and binding

    /** At startup with the other textures (render thread): the 2D textures 1 x 1, the 3D ones 1 x 1 x 1, the config read. */
    static void register(TextureManager manager) {
        manager.register(id(INFO_NAME), INFO);
        manager.register(id(MAP_NAME), MAP);
        manager.register(id(NOISE_NAME), NOISE);
        INFO.allocate(INFO_WIDTH, 1);
        MAP.allocate(1, 1);
        NOISE.allocate(1, 1);
        try (PixelTransfer transfer = PixelTransfer.save3D()) {
            shapeTexture = create3D(GL11C.GL_RGBA8, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE);
            detailTexture = create3D(GL11C.GL_RGBA8, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE);
            disturbTexture = create3D(GL30C.GL_RG16F, GL30C.GL_RG, GL30C.GL_HALF_FLOAT);
        }
        CloudConfig.load();
    }

    private static ResourceLocation id(String path) {
        return new ResourceLocation(ShadersCompanion.MOD_ID, path);
    }

    /** A 3D texture of one zeroed texel, linear and repeating (the caller restores the 3D binding). */
    private static int create3D(int internalFormat, int format, int type) {
        int texture = GL11C.glGenTextures();
        GL11C.glBindTexture(GL12C.GL_TEXTURE_3D, texture);
        ByteBuffer zero = MemoryUtil.memCalloc(16);
        try {
            GL12C.glTexImage3D(GL12C.GL_TEXTURE_3D, 0, internalFormat, 1, 1, 1, 0, format, type, zero);
        } finally {
            MemoryUtil.memFree(zero);
        }
        GL11C.glTexParameteri(GL12C.GL_TEXTURE_3D, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_LINEAR);
        GL11C.glTexParameteri(GL12C.GL_TEXTURE_3D, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_LINEAR);
        GL11C.glTexParameteri(GL12C.GL_TEXTURE_3D, GL11C.GL_TEXTURE_WRAP_S, GL11C.GL_REPEAT);
        GL11C.glTexParameteri(GL12C.GL_TEXTURE_3D, GL11C.GL_TEXTURE_WRAP_T, GL11C.GL_REPEAT);
        GL11C.glTexParameteri(GL12C.GL_TEXTURE_3D, GL12C.GL_TEXTURE_WRAP_R, GL11C.GL_REPEAT);
        GL11C.glTexParameteri(GL12C.GL_TEXTURE_3D, GL12C.GL_TEXTURE_BASE_LEVEL, 0);
        GL11C.glTexParameteri(GL12C.GL_TEXTURE_3D, GL12C.GL_TEXTURE_MAX_LEVEL, 0);
        return texture;
    }

    /**
     * The 3D texture a pack binds for {@code shaderscompanion:<location>} ({@code LatticeTextureMixin} hands it to
     * Oculus as a 3D texture), or null for the mod's other names. Each bind counts as a request.
     */
    public static IntSupplier textureForPack(String location) {
        if (SHAPE_NAME.equals(location)) {
            return () -> {
                CompanionTexture.countRequest(CompanionTexture.CLOUDS);
                return shapeTexture;
            };
        }
        if (DETAIL_NAME.equals(location)) {
            return () -> {
                CompanionTexture.countRequest(CompanionTexture.CLOUDS);
                return detailTexture;
            };
        }
        if (DISTURB_NAME.equals(location)) {
            return () -> {
                CompanionTexture.countRequest(CompanionTexture.CLOUDS);
                return disturbTexture;
            };
        }
        return null;
    }

    // The frame and the tick

    /** Each frame before the world is drawn (render thread). */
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
            System.arraycopy(partMax, 0, partMaxShown, 0, partMax.length);
            java.util.Arrays.fill(partMax, 0L);
        }
    }

    private static void frameUnguarded(Minecraft mc, Camera camera, float partialTick) {
        if (mc.level == null || !Config.ENABLED.get() || !Config.CLOUDS.get() || !IrisApi.getInstance().isShaderPackInUse()) {
            demand.reset();
            unlink();
            status = mc.level == null ? "no world loaded" : !Config.ENABLED.get() ? "turned off (the mod is off)"
                    : !Config.CLOUDS.get() ? "turned off in the config (clouds)" : "no shader pack in use";
            return;
        }
        if (!demand.update()) {
            unlink();
            status = "the shader pack doesn't read them (its own clouds)";
            return;
        }
        updateNoise();
        String dimension = mc.level.dimension().location().toString();
        CloudConfig.Profile p = CloudConfig.profile(dimension);
        if (!linked || level != mc.level || configVersion != CloudConfig.version() || p != profile) {
            start(mc.level, p);
        }
        double seconds = (mc.level.getGameTime() + partialTick) / 20.0;
        rain = mc.level.getRainLevel(partialTick);
        thunder = mc.level.getThunderLevel(partialTick);
        clock = (float) floorMod(seconds, CloudDisturbance.CLOCK_PERIOD);
        if (p != null) {
            offsetX = floorMod(p.windX() * seconds, WRAP);
            offsetZ = floorMod(p.windZ() * seconds, WRAP);
            if (!Double.isNaN(lastOffsetX) && (Math.abs(offsetX - lastOffsetX) > WRAP / 2 || Math.abs(offsetZ - lastOffsetZ) > WRAP / 2)) {
                // The offset wrapped: cloud space jumped by 65536 blocks
                CloudDisturbance.clear();
            }
            lastOffsetX = offsetX;
            lastOffsetZ = offsetZ;
            Vec3 position = camera.getPosition();
            long mapStart = System.nanoTime();
            CloudClimate.frame(position.x, position.z, rain, thunder);
            long wakesStart = System.nanoTime();
            CloudDisturbance.place(position.x - offsetX, position.y, position.z - offsetZ, p.base, p.top);
            if (CloudDisturbance.pending()) {
                try (PixelTransfer transfer = PixelTransfer.save3D()) {
                    GL11C.glPixelStorei(GL12C.GL_UNPACK_IMAGE_HEIGHT, 0);
                    GL11C.glPixelStorei(GL12C.GL_UNPACK_SKIP_IMAGES, 0);
                    CloudDisturbance.upload(disturbTexture);
                }
            } else {
                CloudDisturbance.boxesLastFrame = 0;
            }
            long wakesEnd = System.nanoTime();
            part(0, wakesStart - mapStart);
            part(1, wakesEnd - wakesStart);
        } else {
            offsetX = 0.0;
            offsetZ = 0.0;
        }
        long infoStart = System.nanoTime();
        writeInfo(noiseReady ? MAGIC : 0.0F, p);
        part(2, System.nanoTime() - infoStart);
        status = statusLine(p, dimension);
    }

    /** The most a part of the frame took this second: 0 the map, 1 the wakes, 2 the info texture. */
    private static void part(int part, long nanos) {
        partMax[part] = Math.max(partMax[part], nanos);
    }

    /** A new link, dimension or config: the map and the wakes start over. */
    private static void start(ClientLevel world, CloudConfig.Profile p) {
        linked = true;
        level = world;
        profile = p;
        configVersion = CloudConfig.version();
        lastOffsetX = Double.NaN;
        lastOffsetZ = Double.NaN;
        CloudDisturbance.clear();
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
            CloudClimate.start(p, world, loadedChunksOnly);
        } else {
            CloudClimate.stop();
        }
    }

    /** No longer read (or no world, no pack): the info says so, and the next link starts over. */
    private static void unlink() {
        if (!linked) {
            return;
        }
        linked = false;
        level = null;
        CloudClimate.stop();
        writeInfo(0.0F, null);
    }

    /** The world is unloading. */
    public static void forgetWorld() {
        linked = false;
        level = null;
        CloudClimate.stop();
        CloudDisturbance.clear();
    }

    /** The end of each client tick: entities carve the clouds, loaded chunks give their biomes (multiplayer), the config is checked for changes. */
    public static void clientTick() {
        if (failed) {
            return;
        }
        try {
            if (++ticks % 40 == 0 && CloudConfig.changedOnDisk()) {
                CloudConfig.load();
            }
            Minecraft mc = Minecraft.getInstance();
            CloudConfig.Profile p = profile;
            if (!linked || p == null || mc.level == null || mc.level != level) {
                CloudDisturbance.stampsLastTick = 0;
                CloudDisturbance.entitiesLastTick = 0;
                return;
            }
            // Entities are where they will be drawn at the next tick (game time + 1), and were where they are drawn now
            double before = mc.level.getGameTime() / 20.0;
            double now = (mc.level.getGameTime() + 1) / 20.0;
            double beforeX = floorMod(p.windX() * before, WRAP);
            double beforeZ = floorMod(p.windZ() * before, WRAP);
            double nowX = floorMod(p.windX() * now, WRAP);
            double nowZ = floorMod(p.windZ() * now, WRAP);
            if (Math.abs(nowX - beforeX) < WRAP / 2 && Math.abs(nowZ - beforeZ) < WRAP / 2) {
                // (Not across a wrap of the offset, which would carve a streak across the window; the frame clears it all then)
                CloudDisturbance.tick(mc.level, p, beforeX, beforeZ, nowX, nowZ, (float) floorMod(now, CloudDisturbance.CLOCK_PERIOD), now);
            }
            Vec3 camera = mc.gameRenderer.getMainCamera().getPosition();
            CloudClimate.tick(mc.level, camera.x, camera.z);
        } catch (Throwable t) {
            fail(t);
        }
    }

    /** Stops the clouds for the session after an error; the info says so, and the pack draws its own. */
    private static void fail(Throwable t) {
        failed = true;
        status = "stopped after an error: " + t;
        ShadersCompanion.LOGGER.error("Shaders Companion stopped the clouds after an error", t);
        try {
            CloudClimate.stop();
            writeInfo(0.0F, null);
        } catch (Throwable ignored) {
            // The info keeps what it had
        }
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
        java.util.Arrays.fill(t, 0.0F);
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
            float[] colour = CloudClimate.colour();
            t[16] = colour[0];
            t[17] = colour[1];
            t[18] = colour[2];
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

    // The noise

    /** Starts the noise on the worker once; uploads it a part a frame once it is there (render thread). */
    private static void updateNoise() {
        if (noiseReady) {
            return;
        }
        if (noiseJob == null) {
            noiseJob = CompletableFuture.supplyAsync(CloudNoise::generate, WORKER);
            return;
        }
        if (noise == null) {
            if (!noiseJob.isDone()) {
                return;
            }
            noise = noiseJob.join();
            noiseMillis = noise.nanos() / 1_000_000;
            ShadersCompanion.LOGGER.info("Shaders Companion clouds: noise generated in {}", noise.summary());
            noiseStep = 0;
        }
        try (PixelTransfer transfer = PixelTransfer.save3D()) {
            GL11C.glPixelStorei(GL12C.GL_UNPACK_IMAGE_HEIGHT, 0);
            GL11C.glPixelStorei(GL12C.GL_UNPACK_SKIP_IMAGES, 0);
            uploadNoiseStep(noiseStep++);
        }
    }

    /** Shape level 0 in 16 slabs of 8 slices, then its level 1, its other levels, the detail and the 2D noise. */
    private static void uploadNoiseStep(int step) {
        byte[][] shape = noise.shape();
        byte[][] detail = noise.detail();
        int n = CloudNoise.SHAPE;
        if (step == 0) {
            // Every level allocated first, so the textures are complete while they fill (the info says 0 meanwhile)
            allocateLevels(shapeTexture, CloudNoise.SHAPE, shape.length);
            allocateLevels(detailTexture, CloudNoise.DETAIL, detail.length);
            NOISE.allocate(CloudNoise.NOISE, CloudNoise.NOISE);
        }
        int slabs = n / 8;
        if (step < slabs) {
            GL11C.glBindTexture(GL12C.GL_TEXTURE_3D, shapeTexture);
            upload3D(shape[0], 0, step * 8, n, 8, n * n * 4);
            return;
        }
        if (step == slabs) {
            GL11C.glBindTexture(GL12C.GL_TEXTURE_3D, shapeTexture);
            upload3D(shape[1], 1, 0, n / 2, n / 2, (n / 2) * (n / 2) * 4);
            return;
        }
        if (step == slabs + 1) {
            GL11C.glBindTexture(GL12C.GL_TEXTURE_3D, shapeTexture);
            for (int level = 2; level < shape.length; level++) {
                int size = n >> level;
                upload3D(shape[level], level, 0, size, size, size * size * 4);
            }
            GL11C.glBindTexture(GL12C.GL_TEXTURE_3D, detailTexture);
            for (int level = 0; level < detail.length; level++) {
                int size = CloudNoise.DETAIL >> level;
                upload3D(detail[level], level, 0, size, size, size * size * 4);
            }
            return;
        }
        ByteBuffer buffer = MemoryUtil.memAlloc(noise.noise().length);
        try (PixelTransfer transfer = PixelTransfer.bind2D(NOISE.glId())) {
            buffer.put(noise.noise()).flip();
            GL11C.glTexSubImage2D(GL11C.GL_TEXTURE_2D, 0, 0, 0, CloudNoise.NOISE, CloudNoise.NOISE, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, buffer);
        } finally {
            MemoryUtil.memFree(buffer);
        }
        shapeSlice = java.util.Arrays.copyOf(shape[0], n * n * 4);
        detailSlice = java.util.Arrays.copyOf(detail[0], CloudNoise.DETAIL * CloudNoise.DETAIL * 4);
        noise2d = noise.noise();
        noise = null;
        noiseReady = true;
        ShadersCompanion.LOGGER.info("Shaders Companion clouds: noise uploaded over {} frames", step + 1);
    }

    private static void allocateLevels(int texture, int size, int levels) {
        GL11C.glBindTexture(GL12C.GL_TEXTURE_3D, texture);
        for (int level = 0; level < levels; level++) {
            int s = size >> level;
            GL12C.glTexImage3D(GL12C.GL_TEXTURE_3D, level, GL11C.GL_RGBA8, s, s, s, 0, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, (ByteBuffer) null);
        }
        GL11C.glTexParameteri(GL12C.GL_TEXTURE_3D, GL12C.GL_TEXTURE_MAX_LEVEL, levels - 1);
        GL11C.glTexParameteri(GL12C.GL_TEXTURE_3D, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_LINEAR_MIPMAP_LINEAR);
    }

    /** Slices {@code firstSlice} to {@code firstSlice + slices} of a cube level of side {@code size} (the texture bound). */
    private static void upload3D(byte[] data, int level, int firstSlice, int size, int slices, int sliceBytes) {
        ByteBuffer buffer = MemoryUtil.memAlloc(sliceBytes * slices);
        try {
            buffer.put(data, firstSlice * sliceBytes, sliceBytes * slices).flip();
            GL12C.glTexSubImage3D(GL12C.GL_TEXTURE_3D, level, 0, 0, firstSlice, size, size, slices, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, buffer);
        } finally {
            MemoryUtil.memFree(buffer);
        }
    }

    // Status, commands and checks

    private static String statusLine(CloudConfig.Profile p, String dimension) {
        String noiseState = noiseReady ? "noise ready (" + noiseMillis + " ms to make)" : noise != null ? "noise uploading" : "noise being made";
        String cost = String.format(Locale.ROOT, "render thread %.3f ms a frame (most %.3f in the last second), wakes %.3f ms a tick", frameMillisAverage,
                frameNanosMaxShown / 1.0e6, CloudDisturbance.tickNanos / 1.0e6);
        if (p == null) {
            return "no profile for " + dimension + " in " + CloudConfig.FILE + ": the shader pack's own clouds (enabled 0); " + noiseState + "; " + cost;
        }
        return String.format(Locale.ROOT, "%s %s; %s; %s; wakes: %d entities carved %d texels last tick, %d boxes uploaded last frame; %s",
                noiseReady ? "for the shader pack:" : "starting (the pack's own clouds until the noise is up):", p.describe(), CloudClimate.status(), noiseState,
                CloudDisturbance.entitiesLastTick, CloudDisturbance.stampsLastTick, CloudDisturbance.boxesLastFrame, cost);
    }

    /** {@code /shaderscompanion clouds status}. */
    public static List<String> statusLines() {
        List<String> lines = new ArrayList<>();
        lines.add("Clouds: " + status);
        lines.add("Config: " + CloudConfig.FILE + ", profiles: " + (CloudConfig.profiles().isEmpty() ? "none" : String.join(", ", CloudConfig.profiles().keySet()))
                + (CloudConfig.problems().isEmpty() ? "" : "; " + CloudConfig.problems().size() + " problems, the first: " + CloudConfig.problems().get(0)));
        if (linked) {
            lines.add("Info: " + infoForChecks());
        }
        return lines;
    }

    /** {@code /shaderscompanion clouds reload}. */
    public static String reload() {
        return CloudConfig.load();
    }

    /** The info texture's eight texels as last written, for the checks and the status command. */
    public static String infoForChecks() {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < INFO_WIDTH; i++) {
            text.append(i == 0 ? "" : " | ").append("t").append(i).append(String.format(Locale.ROOT, " (%.3f, %.3f, %.3f, %.3f)", info[i * 4], info[i * 4 + 1],
                    info[i * 4 + 2], info[i * 4 + 3]));
        }
        return text.toString();
    }

    /** The texel a check reads: index 0 to 31 of the info texture as last written. */
    public static float infoValueForChecks(int index) {
        return info[index];
    }

    /** Dev checks: biomes from the loaded chunks only (the multiplayer path) from the next start on. */
    public static void loadedChunksOnlyForChecks(boolean on) {
        loadedChunksOnly = on;
        linked = false;
    }

    /** The layer of a dimension's profile, (base, top), or null without one: for the dev scene. */
    public static float[] layerForChecks(String dimension) {
        CloudConfig.Profile p = CloudConfig.profile(dimension);
        return p == null ? null : new float[]{p.base, p.top};
    }

    /** One line for the dev checks: the map's fill, the wakes, the costs. */
    public static String checksLine() {
        return String.format(Locale.ROOT, "map %d%% (filled in %d ms; %s), noise %s, wakes %d entities %d texels last tick (%d carved now, %d in all), render thread %.3f ms a frame (most %.3f; parts most map %.3f, wakes %.3f, info %.3f), wakes %.3f ms a tick",
                CloudClimate.filledPercent(), CloudClimate.fillMillis(), CloudClimate.status(), noiseReady ? "ready (" + noiseMillis + " ms)" : "not ready",
                CloudDisturbance.entitiesLastTick, CloudDisturbance.stampsLastTick, CloudDisturbance.carvedTexels(), CloudDisturbance.stampsTotal, frameMillisAverage,
                frameNanosMaxShown / 1.0e6, partMaxShown[0] / 1.0e6, partMaxShown[1] / 1.0e6, partMaxShown[2] / 1.0e6, CloudDisturbance.tickNanos / 1.0e6);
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
            save(CloudClimate.picture(), CloudClimate.SIZE * 2, CloudClimate.SIZE, 1, new File(folder, prefix + "-map.png"));
        }
        if (noiseReady) {
            save(channels(noise2d, CloudNoise.NOISE), CloudNoise.NOISE * 4, CloudNoise.NOISE, 1, new File(folder, prefix + "-noise.png"));
            save(channels(shapeSlice, CloudNoise.SHAPE), CloudNoise.SHAPE * 4, CloudNoise.SHAPE, 2, new File(folder, prefix + "-shape.png"));
            save(channels(detailSlice, CloudNoise.DETAIL), CloudNoise.DETAIL * 4, CloudNoise.DETAIL, 8, new File(folder, prefix + "-detail.png"));
        }
        CloudConfig.Profile p = profile;
        if (linked && p != null) {
            Vec3 camera = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
            save(CloudDisturbance.picture(camera.y, clock, p.heal), CloudDisturbance.SX * 2, CloudDisturbance.SZ, 2, new File(folder, prefix + "-disturb.png"));
        }
        ShadersCompanion.LOGGER.info("Shaders Companion clouds: dumped as screenshots/{}-*.png; {}", prefix, infoForChecks());
        return prefix;
    }

    /** An RGBA8 square's four channels side by side as grey (ABGR ints). */
    private static int[] channels(byte[] rgba, int size) {
        int[] pixels = new int[size * 4 * size];
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                for (int c = 0; c < 4; c++) {
                    int v = rgba[(y * size + x) * 4 + c] & 255;
                    pixels[y * size * 4 + c * size + x] = 0xFF000000 | v << 16 | v << 8 | v;
                }
            }
        }
        return pixels;
    }

    private static void save(int[] abgr, int width, int height, int scale, File file) throws IOException {
        try (NativeImage image = new NativeImage(width * scale, height * scale, false)) {
            for (int y = 0; y < height * scale; y++) {
                for (int x = 0; x < width * scale; x++) {
                    image.setPixelRGBA(x, y, abgr[(y / scale) * width + x / scale]);
                }
            }
            image.writeToFile(file);
        }
    }
}
