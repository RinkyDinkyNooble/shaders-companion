package com.rinkynooble.shaderscompanion.client.gl;

import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL31C;

/**
 * Allocations of video memory that notice when the graphics card has none left. GL only raises its error flag then and
 * leaves an object without storage, which draws nothing and says nothing. Render thread.
 */
public final class GpuMemory {
    /** More error flags than a context holds: a lost context answers with an error for ever. */
    private static final int MOST_ERRORS = 32;

    /** The graphics card has no room for something a feature can't do without. */
    public static final class Full extends RuntimeException {
        Full(String what, long bytes) {
            super(String.format("the graphics card has no memory left for %s (%.0f MB)", what, bytes / 1048576.0));
        }
    }

    private GpuMemory() {
    }

    /** Runs an allocation (and what first touches it: some drivers allocate only then). Whether it got its memory. */
    public static boolean fits(Runnable allocation) {
        // Errors of earlier calls, whoever made them, say nothing about this one
        for (int i = 0; i < MOST_ERRORS && GL11C.glGetError() != GL11C.GL_NO_ERROR; i++) {
        }
        allocation.run();
        return GL11C.glGetError() == GL11C.GL_NO_ERROR;
    }

    /** As {@link #fits}, for an allocation the caller can't do without. */
    public static void allocate(String what, long bytes, Runnable allocation) {
        if (!fits(allocation)) {
            throw new Full(what, bytes);
        }
    }

    /** A buffer of this size with undefined contents, or 0 where there is no room for it. Leaves GL_COPY_WRITE_BUFFER unbound. */
    public static int tryBuffer(long bytes, int usage) {
        int id = GL15C.glGenBuffers();
        boolean made = fits(() -> {
            GL15C.glBindBuffer(GL31C.GL_COPY_WRITE_BUFFER, id);
            GL15C.glBufferData(GL31C.GL_COPY_WRITE_BUFFER, bytes, usage);
        });
        GL15C.glBindBuffer(GL31C.GL_COPY_WRITE_BUFFER, 0);
        if (!made) {
            GL15C.glDeleteBuffers(id);
            return 0;
        }
        return id;
    }

    /** As {@link #tryBuffer}, for a buffer the caller can't do without. */
    public static int buffer(String what, long bytes, int usage) {
        int id = tryBuffer(bytes, usage);
        if (id == 0) {
            throw new Full(what, bytes);
        }
        return id;
    }
}
