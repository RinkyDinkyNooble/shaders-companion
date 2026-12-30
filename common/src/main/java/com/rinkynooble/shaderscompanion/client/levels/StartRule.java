package com.rinkynooble.shaderscompanion.client.levels;

/** Decides what happens at a start of the game. In doubt nothing does: settings a player has are never overwritten. */
enum StartRule {
    /** Everything stays as it is. */
    KEEP,
    /** The player has settings of their own. Only a level is recommended. */
    OWN_SETTINGS,
    /** The first start: the score chooses. */
    FIRST_CHOICE,
    /** The first start with a level crashed: the lowest level. */
    AFTER_CRASH,
    /** The modpack has changed the settings of a level the mod chose. */
    FOLLOW_UPDATE;

    /**
     * @param state           what the mod remembers, null if nothing
     * @param earlierSettings whether there were settings before this start
     * @param otherChooser    whether another mod chooses at the first start
     * @param untouched       whether the settings are still those the level has set
     * @param newSettings     whether the level would set something else today
     */
    static StartRule decide(State state, boolean earlierSettings, boolean otherChooser, boolean untouched, boolean newSettings) {
        if (state == null) {
            return earlierSettings || otherChooser ? OWN_SETTINGS : FIRST_CHOICE;
        }
        if (state.level() == null || !untouched) {
            return KEEP;
        }
        if (state.trial() && state.running()) {
            return AFTER_CRASH;
        }
        return state.by().automatic() && newSettings ? FOLLOW_UPDATE : KEEP;
    }
}
