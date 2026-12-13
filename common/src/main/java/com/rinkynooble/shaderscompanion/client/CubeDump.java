package com.rinkynooble.shaderscompanion.client;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import net.minecraft.client.Minecraft;
import org.lwjgl.opengl.GL11C;

/** Saves the cube atlas as PNG files in the screenshots folder, for checking the view without a shader pack reading it. */
public final class CubeDump {
    private CubeDump() {
    }

    /**
     * Writes preview, albedo and distance images, and the mirror view's albedo while it is drawn; returns the file name
     * prefix, or null when nothing has been drawn yet.
     */
    public static String dump() throws IOException {
        int width = CubeTextures.PREVIEW.width();
        int height = CubeTextures.PREVIEW.height();
        if (width == 0 || CubeView.frameCounter == 0) {
            return null;
        }
        File folder = new File(Minecraft.getInstance().gameDirectory, "screenshots");
        folder.mkdirs();
        String prefix = "shaderscompanion-" + new SimpleDateFormat("yyyy-MM-dd_HH.mm.ss").format(new Date());
        try (PixelTransfer transfer = PixelTransfer.save2D()) {
            saveColor(CubeTextures.PREVIEW, new File(folder, prefix + "-preview.png"));
            saveColor(CubeTextures.ALBEDO, new File(folder, prefix + "-albedo.png"));
            saveDistance(new File(folder, prefix + "-distance.png"));
            if (MirrorView.active() && CubeTextures.MIRROR_ALBEDO.width() > 1) {
                saveColor(CubeTextures.MIRROR_ALBEDO, new File(folder, prefix + "-mirror.png"));
            }
        }
        ShadersCompanion.LOGGER.info("Shaders Companion: cube saved as screenshots/{}-*.png", prefix);
        return prefix;
    }

    private static void saveColor(CompanionTexture texture, File file) throws IOException {
        int[] pixels = new int[texture.width() * texture.height()];
        Gl.bindTexture(texture.glId());
        GL11C.glGetTexImage(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, pixels);
        save(pixels, texture.width(), file);
    }

    /** Distance as grey: black is empty (sky), white is at the far limit, with a square-root curve so nearby detail shows. */
    private static void saveDistance(File file) throws IOException {
        CompanionTexture texture = CubeTextures.DISTANCE;
        float[] distances = new float[texture.width() * texture.height()];
        Gl.bindTexture(texture.glId());
        GL11C.glGetTexImage(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_RED, GL11C.GL_FLOAT, distances);
        float limit = Math.max(1.0F, CubeView.lastMaxDistance());
        int[] pixels = new int[distances.length];
        for (int i = 0; i < pixels.length; i++) {
            int grey = distances[i] <= 0.0F ? 0 : 40 + (int) (215.0F * Math.min(1.0F, (float) Math.sqrt(distances[i] / limit)));
            pixels[i] = 0xFF000000 | grey << 16 | grey << 8 | grey;
        }
        save(pixels, texture.width(), file);
    }

    /** Writes RGBA pixels (read as one int, red in the low byte) as GL has them, from the bottom row up. */
    private static void save(int[] pixels, int width, File file) throws IOException {
        int[] flipped = new int[pixels.length];
        for (int at = 0; at < pixels.length; at += width) {
            System.arraycopy(pixels, at, flipped, pixels.length - width - at, width);
        }
        ClientCalls.savePicture(flipped, width, file);
    }
}
