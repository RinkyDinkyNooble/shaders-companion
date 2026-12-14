package com.rinkynooble.shaderscompanion.client.cloud;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.client.gl.PixelTransfer;
import com.rinkynooble.shaderscompanion.client.gl.Texture3D;
import com.rinkynooble.shaderscompanion.client.pack.CompanionTexture;
import com.rinkynooble.shaderscompanion.client.pack.TextureNames;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.system.MemoryUtil;

/**
 * The clouds' noise ({@link CloudNoise}) as textures: {@code clouds_noise}, {@code clouds_shape} and {@code clouds_detail}
 * (API.md, "Clouds"). Made once per game on the clouds' worker when first asked for, then uploaded a part a frame. Render
 * thread only.
 */
final class CloudNoiseTextures {
    private static final CompanionTexture NOISE = new CompanionTexture(Clouds.demand, GL11C.GL_RGBA8, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, GL11C.GL_LINEAR).repeating();
    /** Slices of the shape's largest level uploaded at once. */
    private static final int SLAB = 8;
    private static final int SLABS = CloudNoise.SHAPE / SLAB;

    private static int shape;
    private static int detail;
    private static CompletableFuture<CloudNoise.Result> job;
    /** What is being uploaded, and the next step of it ({@link #upload}). */
    private static CloudNoise.Result made;
    private static int step;
    private static boolean ready;
    private static long millis;
    /** For the pictures: slice z = 0 of the shape and the detail, and the 2D noise. */
    private static byte[] shapeSlice;
    private static byte[] detailSlice;
    private static byte[] noise;

    private CloudNoiseTextures() {
    }

    static void name(TextureNames names) {
        names.flat("clouds_noise", NOISE);
        names.volume("clouds_shape", Clouds.demand.counting(() -> shape));
        names.volume("clouds_detail", Clouds.demand.counting(() -> detail));
    }

    /** At startup: a texel each. */
    static void allocate() {
        NOISE.allocate(1, 1);
        shape = Texture3D.placeholder(GL11C.GL_RGBA8, GL11C.GL_REPEAT, 0, 0, 0, 0);
        detail = Texture3D.placeholder(GL11C.GL_RGBA8, GL11C.GL_REPEAT, 0, 0, 0, 0);
    }

    static boolean ready() {
        return ready;
    }

    /** Each frame the clouds are read: has the noise made, then uploads it bit by bit. */
    static void update() {
        if (ready) {
            return;
        }
        if (made == null) {
            if (job == null) {
                job = CompletableFuture.supplyAsync(CloudNoise::generate, Clouds.WORKER);
            }
            if (!job.isDone()) {
                return;
            }
            CompletableFuture<CloudNoise.Result> done = job;
            job = null;
            // (An error in it stops the clouds, and the next try makes it again)
            made = done.join();
            step = 0;
            millis = made.nanos() / 1_000_000;
            ShadersCompanion.LOGGER.info("Shaders Companion clouds: noise generated in {}", made.summary());
        }
        try (PixelTransfer transfer = PixelTransfer.save3D()) {
            upload(step++);
        }
    }

    /** The clouds stopped: what wasn't all uploaded starts over. */
    static void interrupted() {
        step = 0;
    }

    /** The shape's largest level in {@link #SLABS} slabs, then its next one, its others and the detail, and the 2D noise. */
    private static void upload(int step) {
        byte[][] shapes = made.shape();
        byte[][] details = made.detail();
        if (step == 0) {
            // Every level allocated first, so the textures are complete while they fill (the info says 0 meanwhile)
            allocateLevels(shape, CloudNoise.SHAPE, shapes.length);
            allocateLevels(detail, CloudNoise.DETAIL, details.length);
            NOISE.allocate(CloudNoise.NOISE, CloudNoise.NOISE);
        }
        if (step < SLABS) {
            upload3D(shape, shapes[0], 0, CloudNoise.SHAPE, step * SLAB, SLAB);
        } else if (step == SLABS) {
            upload3D(shape, shapes[1], 1, CloudNoise.SHAPE >> 1, 0, CloudNoise.SHAPE >> 1);
        } else if (step == SLABS + 1) {
            for (int level = 2; level < shapes.length; level++) {
                upload3D(shape, shapes[level], level, CloudNoise.SHAPE >> level, 0, CloudNoise.SHAPE >> level);
            }
            for (int level = 0; level < details.length; level++) {
                upload3D(detail, details[level], level, CloudNoise.DETAIL >> level, 0, CloudNoise.DETAIL >> level);
            }
        } else {
            finish();
        }
    }

    private static void finish() {
        ByteBuffer buffer = MemoryUtil.memAlloc(made.noise().length);
        try (PixelTransfer transfer = PixelTransfer.bind2D(NOISE.glId())) {
            buffer.put(made.noise()).flip();
            GL11C.glTexSubImage2D(GL11C.GL_TEXTURE_2D, 0, 0, 0, CloudNoise.NOISE, CloudNoise.NOISE, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, buffer);
        } finally {
            MemoryUtil.memFree(buffer);
        }
        shapeSlice = Arrays.copyOf(made.shape()[0], CloudNoise.SHAPE * CloudNoise.SHAPE * 4);
        detailSlice = Arrays.copyOf(made.detail()[0], CloudNoise.DETAIL * CloudNoise.DETAIL * 4);
        noise = made.noise();
        made = null;
        ready = true;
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

    /** Some slices of a level of a cube of side {@code size}. */
    private static void upload3D(int texture, byte[] data, int level, int size, int firstSlice, int slices) {
        int slice = size * size * 4;
        ByteBuffer buffer = MemoryUtil.memAlloc(slice * slices);
        try {
            buffer.put(data, firstSlice * slice, slice * slices).flip();
            GL11C.glBindTexture(GL12C.GL_TEXTURE_3D, texture);
            GL12C.glTexSubImage3D(GL12C.GL_TEXTURE_3D, level, 0, 0, firstSlice, size, size, slices, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, buffer);
        } finally {
            MemoryUtil.memFree(buffer);
        }
    }

    static String status() {
        return ready ? "noise ready (" + millis + " ms to make)" : made != null ? "noise uploading" : "noise being made";
    }

    /** The 2D noise and a slice of the shape and the detail as pictures, their channels side by side; nothing before they are there. */
    static void savePictures(File folder, String prefix) throws IOException {
        if (ready) {
            Clouds.savePicture(channels(noise, CloudNoise.NOISE), CloudNoise.NOISE * 4, 1, new File(folder, prefix + "-noise.png"));
            Clouds.savePicture(channels(shapeSlice, CloudNoise.SHAPE), CloudNoise.SHAPE * 4, 2, new File(folder, prefix + "-shape.png"));
            Clouds.savePicture(channels(detailSlice, CloudNoise.DETAIL), CloudNoise.DETAIL * 4, 8, new File(folder, prefix + "-detail.png"));
        }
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
}
