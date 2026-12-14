package com.rinkynooble.shaderscompanion.client.view;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Layers that lie on each other are drawn in the order each entity asks for them. */
class LayerOrderTest {
    private final LayerOrder order = new LayerOrder();

    private static EntityVertices layer() {
        return EntityVertices.nowhere();
    }

    private void draw(List<EntityVertices[]> entities, int times) {
        for (int i = 0; i < times; i++) {
            for (EntityVertices[] entity : entities) {
                order.nextEntity();
                for (EntityVertices layer : entity) {
                    order.use(layer);
                }
            }
        }
    }

    private static void assertBehind(EntityVertices lower, EntityVertices upper) {
        assertTrue(lower.place < upper.place, lower.place + " before " + upper.place);
    }

    @Test
    void clothesOfVillagersFromManyPlaces() {
        EntityVertices body = layer();
        EntityVertices[] places = {layer(), layer(), layer()};
        EntityVertices[] professions = {layer(), layer(), layer()};
        EntityVertices badge = layer();
        // A farmer from the plains, a librarian from the desert, ... and all the others
        List<EntityVertices[]> villagers = new ArrayList<>();
        for (int i = 0; i < 9; i++) {
            villagers.add(new EntityVertices[]{body, places[i % 3], professions[(i + i / 3) % 3], badge});
        }
        draw(villagers, 4);
        for (EntityVertices[] villager : villagers) {
            for (int i = 1; i < villager.length; i++) {
                assertBehind(villager[i - 1], villager[i]);
            }
        }
        // And then they stay
        long[] before = places(badge, professions, places);
        draw(villagers, 1);
        assertTrue(java.util.Arrays.equals(before, places(badge, professions, places)));
    }

    private static long[] places(EntityVertices badge, EntityVertices[] a, EntityVertices[] b) {
        return new long[]{badge.place, a[0].place, a[1].place, a[2].place, b[0].place, b[1].place, b[2].place};
    }

    /** The game draws a suit piece by piece, each with its trim, and all trims are one layer. */
    @Test
    void trimsLieOnEveryArmour() {
        EntityVertices iron = layer();
        EntityVertices ironLegs = layer();
        EntityVertices diamond = layer();
        EntityVertices trims = layer();
        List<EntityVertices[]> players = List.of(new EntityVertices[]{iron, trims, ironLegs, trims, iron, trims},
                new EntityVertices[]{diamond, trims, iron, trims});
        for (int times = 1; times < 5; times++) {
            draw(players, 1);
            assertBehind(iron, trims);
            assertBehind(ironLegs, trims);
            assertBehind(diamond, trims);
        }
    }
}
