package com.rinkynooble.shaderscompanion.client;

import com.rinkynooble.shaderscompanion.MixinReport;
import com.rinkynooble.shaderscompanion.client.cloud.Clouds;
import com.rinkynooble.shaderscompanion.client.far.FarLink;
import com.rinkynooble.shaderscompanion.client.far.FarStore;
import com.rinkynooble.shaderscompanion.client.far.FarTerrain;
import com.rinkynooble.shaderscompanion.client.fog.Fog;
import com.rinkynooble.shaderscompanion.client.gl.Backend;
import com.rinkynooble.shaderscompanion.client.gl.Gl;
import com.rinkynooble.shaderscompanion.client.heat.Heat;
import com.rinkynooble.shaderscompanion.client.hud.HudCanvas;
import com.rinkynooble.shaderscompanion.client.lattice.Lattice;
import com.rinkynooble.shaderscompanion.client.light.DoorLight;
import com.rinkynooble.shaderscompanion.client.light.LightLeaks;
import com.rinkynooble.shaderscompanion.client.liquid.Fluids;
import com.rinkynooble.shaderscompanion.client.material.Materials;
import com.rinkynooble.shaderscompanion.client.view.CubeView;
import com.rinkynooble.shaderscompanion.client.view.DistantView;
import com.rinkynooble.shaderscompanion.client.view.LampView;
import com.rinkynooble.shaderscompanion.client.view.ViewPictures;
import com.rinkynooble.shaderscompanion.client.world.RainCover;
import com.rinkynooble.shaderscompanion.client.world.WorldClock;
import java.util.ArrayList;
import java.util.List;

/**
 * The debug view over the game's HUD ({@code /shaderscompanion debug}): the cube's faces and the mirror view in a corner, and
 * the status lines. Each loader draws it on top of its HUD.
 */
public final class DebugOverlay {
    private static final int WHITE = 0xFFFFFFFF;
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
        List<String> lines = new ArrayList<>();
        lines.add("Shaders Companion: " + (Backend.openGl() ? CubeView.status() : "off: " + Backend.why()));
        lines.addAll(CubeView.statusLines());
        lines.addAll(List.of(
                "Rain cover: " + RainCover.status(),
                "World clock: " + WorldClock.status(),
                "Clouds: " + Clouds.status(),
                "Fog: " + Fog.status(),
                "Heat: " + Heat.status(),
                "Lamps: " + LampView.status(),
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
                "Patches: " + MixinReport.status()));
        String distant = DistantView.status();
        if (distant != null) {
            lines.add(lines.size() - 2, distant);
        }
        return lines.toArray(String[]::new);
    }

    public static void render(HudCanvas canvas) {
        Fog.showFlow(canvas);
        if (!visible) {
            return;
        }
        int y = ViewPictures.show(canvas);
        for (String line : statusLines()) {
            canvas.text(line, 4, y, WHITE);
            y += canvas.lineHeight() + 1;
        }
    }
}
