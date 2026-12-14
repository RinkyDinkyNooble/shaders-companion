package com.rinkynooble.shaderscompanion.client.hud;

import com.rinkynooble.shaderscompanion.client.pack.CompanionTexture;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/**
 * What the debug view draws with, over the game's HUD: boxes, text and the mod's own textures, in the words of Minecraft
 * 26.1 and later (the GUI is extracted first and drawn later, GPU textures only: {@link OverlayTexture}).
 */
public final class HudCanvas {
    private final GuiGraphicsExtractor graphics;
    private final Font font = Minecraft.getInstance().font;

    public HudCanvas(GuiGraphicsExtractor graphics) {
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
        this.graphics.text(this.font, text, x, y, argb, true);
    }

    public void text(FormattedCharSequence text, int x, int y, int argb) {
        this.graphics.text(this.font, text, x, y, argb, true);
    }

    /** A text broken into lines of at most this width. */
    public List<FormattedCharSequence> wrap(String text, int width) {
        return this.font.split(Component.literal(text), width);
    }

    /** One of the mod's textures, stretched over a box; bottomUp for one drawn by GL, whose first row is the lowest. */
    public void picture(CompanionTexture texture, int x, int y, int width, int height, boolean bottomUp) {
        OverlayTexture copy = OverlayTexture.of(texture);
        if (copy.copyFrom(texture)) {
            this.graphics.blit(copy.id, x, y, x + width, y + height, 0.0F, 1.0F, bottomUp ? 1.0F : 0.0F, bottomUp ? 0.0F : 1.0F);
        }
    }
}
