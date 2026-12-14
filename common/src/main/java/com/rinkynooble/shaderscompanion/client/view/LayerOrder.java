package com.rinkynooble.shaderscompanion.client.view;

/**
 * The order the collected layers are drawn in. Each holds the vertices of every entity that uses its texture, but some lie
 * exactly on each other (a villager's clothes on its body, an armour's trim on the armour), and there the later one is seen:
 * so a layer comes behind every one that an entity draws before it. One that doesn't yet moves to the end; whatever belongs
 * behind it follows as its own entities are drawn, within a few collections.
 */
final class LayerOrder {
    private long last;
    /** The place of the layer the entity being drawn asked for last. */
    private long current;

    /** Another entity is drawn from here on. */
    void nextEntity() {
        this.current = 0;
    }

    /** The entity draws into this layer next. */
    void use(EntityVertices layer) {
        if (layer.place == 0 || layer.place < this.current) {
            layer.place = ++this.last;
        }
        this.current = layer.place;
    }
}
