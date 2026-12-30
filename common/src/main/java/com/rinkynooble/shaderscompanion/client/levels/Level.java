package com.rinkynooble.shaderscompanion.client.levels;

import java.util.Map;

/**
 * One level of the levels file.
 *
 * @param names       the name by language code, always with {@link #LANGUAGE}
 * @param automatic   whether the first start may choose it
 * @param shaders     whether shaders are on
 * @param pack        the shader pack's file name, null without shaders
 * @param profile     the pack's own preset, null for none
 * @param options     single options of the pack, set on top of the preset
 * @param minMemoryMb the graphics memory the first start asks for, 0 for any
 */
record Level(String id, Map<String, String> names, int minScore, boolean automatic, boolean shaders, String pack, String profile, Map<String, String> options,
             int minMemoryMb, boolean needsGl43) {
    /** The language every name has. */
    static final String LANGUAGE = "en_us";

    String name(String language) {
        return this.names.getOrDefault(language, this.names.get(LANGUAGE));
    }
}
