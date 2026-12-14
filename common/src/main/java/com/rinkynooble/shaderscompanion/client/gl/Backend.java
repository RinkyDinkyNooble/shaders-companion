package com.rinkynooble.shaderscompanion.client.gl;

import com.rinkynooble.shaderscompanion.ShadersCompanion;

/**
 * The one gate before any GL call of the mod: Minecraft 26.2 and later can run on Vulkan, where the mod's OpenGL work
 * (its textures, the views, the far terrain's GPU side, the debug view) has no GL context to run in. Read from the GPU
 * device that actually started (the game can fall back from OpenGL to Vulkan, or a launch argument can force it), not
 * from the options. While it is closed the mod draws nothing and says why in its status; its settings
 * are read, and a world opened to LAN still shares its far terrain.
 */
public final class Backend {
    private static Boolean openGl;
    private static boolean logged;

    private Backend() {
    }

    /** Whether the game runs on OpenGL (false before the GPU device exists). */
    public static boolean openGl() {
        Boolean known = openGl;
        if (known != null) {
            return known;
        }
        String name = GlCalls.backendName();
        if (name == null) {
            return false;
        }
        boolean gl = name.toLowerCase(java.util.Locale.ROOT).contains("opengl");
        openGl = gl;
        if (!gl && !logged) {
            logged = true;
            ShadersCompanion.LOGGER.warn("Shaders Companion is off: {}", why());
        }
        return gl;
    }

    /** Whether the GPU device has started, so {@link #openGl()} has its answer. */
    public static boolean known() {
        return openGl != null || GlCalls.backendName() != null;
    }

    /** Why the mod is off when {@link #openGl()} is false, for the log and the status. */
    public static String why() {
        String name = GlCalls.backendName();
        return "the game runs on " + (name == null ? "a graphics backend not started yet" : name)
                + "; Shaders Companion needs OpenGL, like Iris";
    }
}
