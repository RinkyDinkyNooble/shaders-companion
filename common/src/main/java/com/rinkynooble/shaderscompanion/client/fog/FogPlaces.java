package com.rinkynooble.shaderscompanion.client.fog;

import com.rinkynooble.shaderscompanion.client.fog.FogConfig.Style;
import java.util.List;

/**
 * Which of the ground map's weights, and which row of {@code fog_info}, each style of a dimension has (API.md, "Fog").
 * When the settings change while a map is shown, a style keeps its place by its name, so the weights in the map stay
 * right; one that is no longer used keeps its place too until the map has none of it ({@link #forgetUnused}).
 */
final class FogPlaces {
    private final Style[] styles = new Style[FogConfig.MAX_STYLES];
    private final boolean[] unused = new boolean[FogConfig.MAX_STYLES];

    /** @param shown the places in the map that is shown, null without one */
    FogPlaces(List<Style> used, FogPlaces shown) {
        List<Style> wanted = used.subList(0, Math.min(used.size(), FogConfig.MAX_STYLES));
        for (Style style : wanted) {
            int place = shown == null ? -1 : shown.of(style);
            if (place >= 0) {
                this.styles[place] = style;
            }
        }
        for (Style style : wanted) {
            if (this.of(style) < 0) {
                this.styles[this.free(shown)] = style;
            }
        }
        for (int i = 0; i < this.styles.length; i++) {
            if (this.styles[i] == null && shown != null && shown.styles[i] != null) {
                this.styles[i] = shown.styles[i];
                this.unused[i] = true;
            }
        }
    }

    /** A place for a new style: one that is free in the shown map too, if there is any. */
    private int free(FogPlaces shown) {
        int free = -1;
        for (int i = this.styles.length - 1; i >= 0; i--) {
            boolean better = shown == null || shown.styles[i] == null || free < 0 || shown.styles[free] != null;
            free = this.styles[i] == null && better ? i : free;
        }
        return free;
    }

    /** A style's place; -1 for none (no fog, or one style more than there are places for). */
    int of(Style style) {
        for (int i = 0; i < this.styles.length; i++) {
            if (this.styles[i] != null && this.styles[i].name().equals(style.name())) {
                return i;
            }
        }
        return -1;
    }

    /** The style of a place; null for a free one. */
    Style style(int place) {
        return this.styles[place];
    }

    /** How many places there are up to the last one taken. */
    int count() {
        int count = this.styles.length;
        while (count > 0 && this.styles[count - 1] == null) {
            count--;
        }
        return count;
    }

    /** The map has nothing left of the styles that aren't used any more. */
    void forgetUnused() {
        for (int i = 0; i < this.styles.length; i++) {
            if (this.unused[i]) {
                this.styles[i] = null;
                this.unused[i] = false;
            }
        }
    }
}
