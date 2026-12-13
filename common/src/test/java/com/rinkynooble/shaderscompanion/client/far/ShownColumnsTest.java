package com.rinkynooble.shaderscompanion.client.far;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** When the store hears that a chunk column isn't loaded any more. */
class ShownColumnsTest {
    private final List<String> told = new ArrayList<>();
    private final ShownColumns shown = new ShownColumns((column, seconds, whole) -> told.add(column + " at " + seconds + (whole ? "" : ", not whole")), 100);
    private final Set<Long> loaded = new HashSet<>();
    private final Set<Long> uncopied = new HashSet<>();

    private void look(int seconds) {
        shown.look(seconds * 1_000_000_000L, seconds, loaded::contains, column -> !uncopied.contains(column));
    }

    @Test
    void aColumnThatVanishesWithoutAWordIsFound() {
        loaded.addAll(Set.of(1L, 2L, 3L));
        shown.copied(1);
        shown.copied(2);
        look(110);
        loaded.clear();
        uncopied.add(2L);
        look(111);
        assertEquals(List.of(), told, "looked a second ago");
        look(112);
        // It was there at 110 for the last time anyone knows; column 3 was never copied from
        assertEquals(Set.of("1 at 110", "2 at 110, not whole"), Set.copyOf(told));
        look(120);
        assertEquals(2, told.size(), "told once");
    }

    @Test
    void oneThatIsLetGoIsToldAtOnceAndOnce() {
        shown.copied(1);
        shown.copied(2);
        loaded.add(2L);
        look(110);
        told.clear();
        shown.copied(1);
        shown.left(1, 111, true);
        shown.left(1, 111, true);
        shown.left(7, 111, true);
        shown.gone(2);
        look(120);
        assertEquals(List.of("1 at 111", "2 at 110, not whole"), told);
    }
}
