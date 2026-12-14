package com.rinkynooble.shaderscompanion.client.pack;

import java.util.function.IntSupplier;

/**
 * Whether the active shader pack reads a group of the mod's textures. Iris asks for the GL name of a pack's custom
 * textures each time it binds them, which counts here ({@link #asked}), so a group nobody asked for during
 * {@link #IDLE_FRAMES} frames isn't read: its view needn't be drawn. Checked once per frame; a pack that starts reading a
 * group gets it at once. Render thread only.
 */
public final class TextureDemand {
    private static final int IDLE_FRAMES = 30;

    /** How often a texture of the group was asked for so far. */
    private long requests;
    private long lastRequests = -1;
    private int idleFrames;

    /** A pack asks for one of the group's textures. */
    void asked() {
        this.requests++;
    }

    /** A GL name as a pack gets it: each time it asks counts. */
    public IntSupplier counting(IntSupplier texture) {
        return () -> {
            this.asked();
            return texture.getAsInt();
        };
    }

    /** Counts this frame; true while the pack has asked for the group's textures within the last IDLE_FRAMES frames. */
    public boolean update() {
        if (this.lastRequests < 0) {
            // The requests so far are old: nothing is wanted until the pack asks again
            this.lastRequests = this.requests;
            this.idleFrames = IDLE_FRAMES + 1;
        } else if (this.requests != this.lastRequests) {
            this.lastRequests = this.requests;
            this.idleFrames = 0;
        } else {
            this.idleFrames++;
        }
        return this.wanted();
    }

    public boolean wanted() {
        return this.idleFrames <= IDLE_FRAMES;
    }

    /** Starts over (no shader pack in use): the next request counts as new. */
    public void reset() {
        this.lastRequests = -1;
    }
}
