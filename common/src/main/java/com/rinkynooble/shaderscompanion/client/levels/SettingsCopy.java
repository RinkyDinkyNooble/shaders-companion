package com.rinkynooble.shaderscompanion.client.levels;

import java.util.Map;

/**
 * A copy of the player's shader settings, saved as it is in JSON.
 *
 * @param pack  the chosen shader pack, null for none
 * @param packs each pack's options as its file held them, null for a pack that had no file
 */
record SettingsCopy(boolean shaders, String pack, Map<String, Map<String, String>> packs) {
}
