package com.rinkynooble.shaderscompanion.client.view;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.client.game.ClientCalls;
import com.rinkynooble.shaderscompanion.client.gl.Backend;
import com.rinkynooble.shaderscompanion.client.gl.Gl;
import com.rinkynooble.shaderscompanion.client.gl.PixelTransfer;
import com.rinkynooble.shaderscompanion.client.hud.HudCanvas;
import com.rinkynooble.shaderscompanion.client.pack.CompanionTexture;
import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import net.minecraft.client.Minecraft;
import org.lwjgl.opengl.GL11C;

/**
 * The cube's and the mirror view's pictures, for checking them without a shader pack reading them: over the HUD, and as PNG
 * files in the screenshots folder.
 */
public final class ViewPictures {
    private static final int SHADE = 0xC0101010;
    private static final int YELLOW = 0xFFFFFF00;

    private ViewPictures() {
    }

    /** Draws them in the top left corner, as far as there is anything in them; returns the first height below the cube's. */
    public static int show(HudCanvas canvas) {
        boolean pictures = Backend.openGl();
        int face = Math.max(32, Math.min(canvas.width() / 7, canvas.height() / 5));
        int x0 = 4;
        int y0 = 4;
        canvas.box(x0 - 2, y0 - 2, x0 + face * 3 + 2, y0 + face * 2 + 2, SHADE);
        if (pictures && CubeTextures.PREVIEW.width() > 1) {
            canvas.picture(CubeTextures.PREVIEW, x0, y0, face * 3, face * 2, true);
        }
        for (int i = 0; i < 6; i++) {
            int column = i % 3;
            int row = 1 - i / 3;
            canvas.text(CubeView.FACE_NAMES[i], x0 + column * face + 3, y0 + row * face + 3, YELLOW);
        }
        CompanionTexture mirror = CubeTextures.MIRROR_ALBEDO;
        if (pictures && MirrorView.active() && mirror.width() > 1) {
            int w = face * 3 / 2;
            int h = Math.max(1, w * mirror.height() / mirror.width());
            int x1 = x0 + face * 3 + 8;
            canvas.box(x1 - 2, y0 - 2, x1 + w + 2, y0 + h + 2, SHADE);
            canvas.picture(mirror, x1, y0, w, h, true);
            canvas.text("mirror", x1 + 3, y0 + 3, YELLOW);
        }
        return y0 + face * 2 + 6;
    }

    /**
     * Writes preview, albedo and distance images, and the mirror view's albedo while it is drawn; returns the file name
     * prefix, or null when nothing has been drawn yet.
     */
    public static String save() throws IOException {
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
