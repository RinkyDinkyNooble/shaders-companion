package com.rinkynooble.shaderscompanion.client.levels;

/**
 * The size the player plays at. Minecraft forgets its window's size, so every start opens one of the launcher's size, such
 * as 1024 x 768: that says nothing about how it will be played. The game can't tell whether the player has set that size in
 * the launcher. So until the window changes the monitor's size counts: a score too low is better than one too high.
 */
final class PlayedSize {
    private Pixels opened;

    /**
     * Asked for the first time as the game starts.
     *
     * @param picture the size the game renders at now; a minimised window keeps the one before
     * @param monitor the monitor's size, null if it is unknown
     */
    Pixels of(Pixels picture, boolean fullscreen, Pixels monitor) {
        if (this.opened == null) {
            this.opened = picture;
        }
        return fullscreen || monitor == null || !picture.equals(this.opened) ? picture : monitor;
    }
}
