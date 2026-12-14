package com.rinkynooble.shaderscompanion.client.hud;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.client.pack.CompanionTexture;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.FormattedCharSequence;

/**
 * What the debug view draws with, over the game's HUD: boxes, text and the mod's own textures, in the words of Minecraft
 * 1.20.1 to 1.21.1.
 */
public final class HudCanvas {
    /** The mod's textures the GUI has drawn, under the names it draws them by. */
    private static final Map<CompanionTexture, ResourceLocation> pictures = new IdentityHashMap<>();

    private final GuiGraphics graphics;
    private final Font font = Minecraft.getInstance().font;

    public HudCanvas(GuiGraphics graphics) {
        this.graphics = graphics;
    }

    public int width() {
        return this.graphics.guiWidth();
    }

    public int height() {
        return this.graphics.guiHeight();
    }

    public int lineHeight() {
        return this.font.lineHeight;
    }

    /** A filled box from one corner to just before the other. */
    public void box(int x0, int y0, int x1, int y1, int argb) {
        this.graphics.fill(x0, y0, x1, y1, argb);
    }

    public void text(String text, int x, int y, int argb) {
        this.graphics.drawString(this.font, text, x, y, argb, true);
    }

    public void text(FormattedCharSequence text, int x, int y, int argb) {
        this.graphics.drawString(this.font, text, x, y, argb, true);
    }

    /** A text broken into lines of at most this width. */
    public List<FormattedCharSequence> wrap(String text, int width) {
        return this.font.split(Component.literal(text), width);
    }

    /** One of the mod's textures, stretched over a box; bottomUp for one drawn by GL, whose first row is the lowest. */
    public void picture(CompanionTexture texture, int x, int y, int width, int height, boolean bottomUp) {
        int w = texture.width();
        int h = texture.height();
        this.graphics.blit(pictures.computeIfAbsent(texture, HudCanvas::register), x, y, width, height, 0.0F, bottomUp ? h : 0.0F, w, bottomUp ? -h : h, w, h);
    }

    /** The GUI draws textures of Minecraft's texture manager only: one there that stands for the mod's. */
    private static ResourceLocation register(CompanionTexture texture) {
        ResourceLocation id = ResourceLocation.tryParse(ShadersCompanion.MOD_ID + ":overlay/" + pictures.size());
        Minecraft.getInstance().getTextureManager().register(id, new AbstractTexture() {
            @Override
            public void load(ResourceManager resources) {
            }

            @Override
            public int getId() {
                return texture.glId();
            }

            @Override
            public void releaseId() {
            }
        });
        return id;
    }
}
