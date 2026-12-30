package com.rinkynooble.shaderscompanion.client.levels;

import java.util.List;
import java.util.Map;

/**
 * The levels a modpack ships ({@code config/shaderscompanion-levels.json}), in the file's order.
 *
 * @param unknownCard the level for a card the mod doesn't know, null for the lowest one with shaders
 * @param cards       points by card name, for cards the mod estimates wrongly
 */
record LevelsFile(boolean mainMenuButton, String unknownCard, Map<String, Double> cards, List<Level> levels) {
    /** The level with this id, or null. */
    Level level(String id) {
        return this.levels.stream().filter(level -> level.id().equals(id)).findFirst().orElse(null);
    }
}
