package com.rinkynooble.shaderscompanion.client.levels;

import java.io.IOException;
import java.util.Map;

/** What the levels ask of the shader loader. */
interface PackLoader {
    /** What this version of it lacks of all that is asked here, or null if everything is there. */
    String missing();

    /** Whether shaders are switched on in its settings. */
    boolean shadersOn();

    /** The shader pack chosen in its settings, or null. */
    String pack();

    /** All options of the loaded pack with their present values, or null while none is loaded. */
    Map<String, String> packOptions();

    /** The options one of the loaded pack's presets names, or null if the pack has no such preset. */
    Map<String, String> profile(String name);

    /** Switches shaders on or off, chooses the pack, saves both and loads it. */
    void select(boolean shaders, String pack) throws IOException;

    /** Sets options of the loaded pack, leaves its others alone, and loads it again. */
    void setOptions(Map<String, String> options) throws IOException;
}
