package com.rinkynooble.shaderscompanion.client.view;

import java.util.List;

/**
 * Entity LOD: one mob's or block entity's vertices as last drawn, per sink, with where it was then (relative to the camera
 * then) and the collections it was drawn and last used in.
 */
final class KeptVertices {
    int drawnAt;
    int usedAt;
    double x;
    double y;
    double z;
    private EntitySink[] sinks = new EntitySink[0];
    private int[] counts = new int[0];
    private int[] data = new int[0];
    private int parts;

    /** Copies the vertices each sink got after its mark (sinks past the marks are new and count from 0). */
    void copyFrom(List<EntitySink> sinkList, int[] marks) {
        int total = 0;
        int parts = 0;
        for (int i = 0; i < sinkList.size(); i++) {
            int added = sinkList.get(i).out.count() - mark(marks, i);
            if (added > 0) {
                total += added;
                parts++;
            }
        }
        if (this.sinks.length < parts) {
            this.sinks = new EntitySink[parts];
            this.counts = new int[parts];
        }
        if (this.data.length < EntityVertices.ints(total)) {
            this.data = new int[EntityVertices.ints(total)];
        }
        this.parts = 0;
        int at = 0;
        for (int i = 0; i < sinkList.size(); i++) {
            EntitySink sink = sinkList.get(i);
            int added = sink.out.count() - mark(marks, i);
            if (added <= 0) {
                continue;
            }
            this.sinks[this.parts] = sink;
            this.counts[this.parts] = added;
            this.parts++;
            at = sink.out.copyFrom(mark(marks, i), this.data, at);
        }
    }

    private static int mark(int[] marks, int sink) {
        return sink < marks.length ? marks[sink] : 0;
    }

    /** Appends the kept vertices to their sinks, moved by dx, dy, dz. */
    void copyTo(float dx, float dy, float dz) {
        int at = 0;
        for (int part = 0; part < this.parts; part++) {
            this.sinks[part].finish();
            at = this.sinks[part].out.append(this.data, at, this.counts[part], dx, dy, dz);
        }
    }
}
