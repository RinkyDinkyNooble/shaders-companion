package com.rinkynooble.shaderscompanion.client;

import com.rinkynooble.shaderscompanion.MixinReport;
import com.rinkynooble.shaderscompanion.client.far.FarLink;
import com.rinkynooble.shaderscompanion.client.far.FarStore;
import com.rinkynooble.shaderscompanion.client.far.FarTerrain;
import com.rinkynooble.shaderscompanion.client.far.FarViews;
import java.util.List;
import net.minecraft.util.FormattedCharSequence;

/**
 * The debug view over the game's HUD ({@code /shaderscompanion debug}): the cube's faces and the mirror view in a corner, and
 * the status lines. Each loader draws it on top of its HUD.
 */
public final class DebugOverlay {
    private static final int SHADE = 0xC0101010;
    private static final int WHITE = 0xFFFFFFFF;
    private static final int YELLOW = 0xFFFFFF00;
    private static boolean visible;

    private DebugOverlay() {
    }

    /** Shows or hides the view; whether it is shown now. */
    static boolean toggle() {
        visible = !visible;
        return visible;
    }

    /** What the mod does now, a line per feature: {@code /shaderscompanion status}. */
    public static String[] statusLines() {
        String gpu = GpuTimer.nanos < 0 ? "n/a" : String.format("%.2f ms", GpuTimer.nanos / 1.0e6);
        return new String[]{
                "Shaders Companion: " + (Backend.openGl() ? CubeView.status() : "off: " + Backend.why()),
                String.format("Faces %d px, %d per frame; CPU %.2f ms (entities %.2f, mirror view %.2f + plane search %.2f), GPU %s", CubeView.faceSize,
                        Config.FACES_PER_FRAME.get(), CubeView.cpuNanos / 1.0e6, (CubeView.playerNanos + CubeView.collectNanos) / 1.0e6, CubeView.mirrorNanos / 1.0e6,
                        MirrorView.cpuNanos / 1.0e6, gpu),
                String.format("Last frame: %d sections, %d draws, %d quads, %d queued to build",
                        ViewRenderer.sectionsDrawn, ViewRenderer.drawCalls, ViewRenderer.quadsDrawn, CubeView.sectionsQueued),
                String.format("Entities: %d, block entities: %d (%d kept from earlier frames; %s); far terrain in the views: %s", CubeView.entitiesDrawn,
                        CubeView.blockEntitiesDrawn, CubeView.entitiesReused, CubeView.entityMemory(),
                        FarViews.drewThisFrame() ? "drawn, out to " + FarViews.range() + " blocks (Far terrain line)"
                                : !Config.FAR_TERRAIN_IN_VIEWS.get() ? "turned off in the config (farTerrainInViews)" : "not drawn (see the Far terrain line)"),
                String.format("Mirror view: %s%s", MirrorView.status(), MirrorView.active() && CubeView.mirrorPlayerDrawn ? ", your player in it" : ""),
                "Rain cover: " + RainCover.status(),
                "World clock: " + WorldClock.status(),
                "Clouds: " + Clouds.status(),
                "Fog: " + Fog.status(),
                "Lattice: " + Lattice.status(),
                "Materials: " + Materials.status,
                "Fluids: " + Fluids.statusLine(),
                "Light leak fix: " + LightLeaks.status(),
                "Closed doors: " + DoorLight.status(),
                "Far store: " + FarStore.status(),
                "Far terrain: " + FarTerrain.terrainStatus(),
                "Server far terrain: " + FarLink.status(),
                "Bundled shader pack: " + BundledPack.status
                        + (Gl.mismatches == 0 ? "" : "; GL state out of step with Minecraft's record " + Gl.mismatches + " times (see the log)"),
                "Patches: " + MixinReport.status()
        };
    }

    public static void render(HudCanvas canvas) {
        if (FogFlow.viewReady()) {
            renderFlow(canvas);
        }
        if (!visible) {
            return;
        }
        // Off OpenGL the textures have nothing in them: the status lines only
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
        int y = y0 + face * 2 + 6;
        for (String line : statusLines()) {
            canvas.text(line, x0, y, WHITE);
            y += canvas.lineHeight() + 1;
        }
    }

    /** The air's movement ({@code fog flow}) in the top right corner: the level slice, the upright one under it, what they show. */
    private static void renderFlow(HudCanvas canvas) {
        int width = FogFlow.VIEW_TEXTURE.width();
        int height = FogFlow.VIEW_TEXTURE.height();
        // What it shows under it, as many lines as that takes, and the picture as high as they leave it
        int textWidth = Math.max((canvas.height() - 40) * width / height, 160);
        List<FormattedCharSequence> lines = canvas.wrap(FogFlow.viewText(), textWidth);
        int shown = Math.min(height, canvas.height() - 12 - lines.size() * canvas.lineHeight());
        int w = shown * width / height;
        int x = canvas.width() - w - 4;
        canvas.box(x - 2, 2, x + w + 2, shown + 6, SHADE);
        canvas.picture(FogFlow.VIEW_TEXTURE, x, 4, w, shown, false);
        int y = shown + 8;
        for (FormattedCharSequence line : lines) {
            canvas.text(line, canvas.width() - textWidth - 4, y, WHITE);
            y += canvas.lineHeight();
        }
    }
}
