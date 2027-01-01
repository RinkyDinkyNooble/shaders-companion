package com.rinkynooble.shaderscompanion.client.levels;

import java.util.Map;

/**
 * What the mod remembers between two starts.
 *
 * @param level   the level in use, null for the player's own settings
 * @param by      who chose it, null for the player's own settings
 * @param card    the graphics card at the time of that choice
 * @param applied what was set for the level, null if the game closed before that was finished
 * @param trial   whether the level chosen on the first start hasn't proved itself yet
 * @param running whether such a level is being set, or the main menu was reached with it: still set at the next start, the game
 *                has crashed
 */
record State(String level, By by, String card, Applied applied, boolean trial, boolean running) {
    enum By {
        SCORE, CRASH, PLAYER;

        /** Chosen by the mod, so it follows the modpack's updates. */
        boolean automatic() {
            return this != PLAYER;
        }
    }

    /**
     * What a level has set.
     *
     * @param pack  null without shaders
     * @param asked the options the level names, with its values
     * @param file  what the pack's options file held of them afterwards
     */
    record Applied(boolean shaders, String pack, Map<String, String> asked, Map<String, String> file) {
        /** Whether nothing of it is missing. */
        boolean whole() {
            return this.asked != null && this.file != null && this.shaders == (this.pack != null);
        }
    }

    static State own(String card) {
        return new State(null, null, card, null, false, false);
    }

    State withTrial(boolean trial, boolean running) {
        return new State(this.level, this.by, this.card, this.applied, trial, running);
    }

    State withApplied(Applied applied) {
        return new State(this.level, this.by, this.card, applied, this.trial, this.running);
    }
}
