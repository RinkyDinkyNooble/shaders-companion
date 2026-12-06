package com.rinkynooble.shaderscompanion.verify;

import com.rinkynooble.shaderscompanion.ShadersCompanion;

/**
 * Dev only, for the Superb Warfare boat bug (the 1.20.1 build's HANDOFF): there it wrapped Oculus's converter from
 * Minecraft's entity vertices to its own longer layout, which Embeddium's vertex push used and which left the last
 * {@code count % 4} slots of a batch unwritten, and counted (with -PdevPoison, filled) those slots. Iris 1.8 and Sodium
 * 0.8 convert entity vertices another way, and the boat scene (Superb Warfare) isn't part of the 1.21.1 port's checks, so
 * the probe isn't ported: it says so and does nothing.
 */
final class LeftoverVertexProbe {
    private LeftoverVertexProbe() {
    }

    static boolean installed() {
        return true;
    }

    static void install(boolean poison) {
        ShadersCompanion.LOGGER.info("Shaders Companion dev run: the leftover vertex probe isn't ported to Iris 1.8 and Sodium 0.8");
    }

    static String summary() {
        return "leftover vertex probe: not ported to Iris 1.8 and Sodium 0.8";
    }
}
