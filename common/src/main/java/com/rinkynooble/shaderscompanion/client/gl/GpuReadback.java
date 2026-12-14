package com.rinkynooble.shaderscompanion.client.gl;

import java.util.Arrays;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL31C;
import org.lwjgl.opengl.GL32C;
import org.lwjgl.opengl.GL33C;

/**
 * What the GPU counted and how long it took, read back a few frames later without ever waiting for it. Each recorded
 * frame has a slot: timestamps ({@link #stamp}), a copy of a buffer of counters ({@link #counters}) and a fence after
 * them; once the GPU has passed the fence, {@link #poll} reads both and the slot is free. A frame that finds no free
 * slot isn't recorded. Timestamps, unlike a time-elapsed query, work while another program's query runs.
 * With counters, the caller saves the GL_COPY_READ_BUFFER and GL_COPY_WRITE_BUFFER bindings. Render thread.
 */
public final class GpuReadback {
    private static final int SLOTS = 4;

    /** Takes a recorded frame. */
    @FunctionalInterface
    public interface Reader {
        void read(Frame frame);
    }

    /** A recorded frame as it comes back. */
    public static final class Frame {
        private final int[] queries;
        private final int buffer;
        private long fence;
        private long stamped;
        private boolean counted;
        private final long[] nanos;
        /** The counters, 0 when none were copied. */
        public final int[] counters;
        /** The caller's own number for the frame. */
        public int tag;

        private Frame(int ints, int stamps) {
            this.queries = new int[stamps];
            this.nanos = new long[stamps];
            this.counters = new int[ints];
            GL15C.glGenQueries(this.queries);
            if (ints == 0) {
                this.buffer = 0;
                return;
            }
            this.buffer = GL15C.glGenBuffers();
            GL15C.glBindBuffer(GL31C.GL_COPY_WRITE_BUFFER, this.buffer);
            GL15C.glBufferData(GL31C.GL_COPY_WRITE_BUFFER, ints * 4L, GL15C.GL_STREAM_READ);
        }

        /** The GPU's nanoseconds from one stamp to another, 0 unless both were set. */
        public long nanos(int from, int to) {
            return (this.stamped >> from & 1) != 0 && (this.stamped >> to & 1) != 0 ? this.nanos[to] - this.nanos[from] : 0;
        }

        private void read() {
            if (this.counted) {
                GL15C.glBindBuffer(GL31C.GL_COPY_READ_BUFFER, this.buffer);
                GL15C.glGetBufferSubData(GL31C.GL_COPY_READ_BUFFER, 0, this.counters);
            } else {
                Arrays.fill(this.counters, 0);
            }
            for (int i = 0; i < this.queries.length; i++) {
                if ((this.stamped >> i & 1) != 0) {
                    this.nanos[i] = GL33C.glGetQueryObjecti64(this.queries[i], GL15C.GL_QUERY_RESULT);
                }
            }
        }

        private void delete() {
            if (this.fence != 0) {
                GL32C.glDeleteSync(this.fence);
            }
            GL15C.glDeleteQueries(this.queries);
            GL15C.glDeleteBuffers(this.buffer);
        }
    }

    private final int ints;
    private final int stamps;
    private final Frame[] frames = new Frame[SLOTS];
    private int next;
    /** The frame being recorded, or null. */
    private Frame recording;

    /**
     * @param ints   the counters of a frame (0: only times)
     * @param stamps its timestamps, at most 64
     */
    public GpuReadback(int ints, int stamps) {
        this.ints = ints;
        this.stamps = stamps;
    }

    /** Starts a frame (the one before ends, if it hasn't). */
    public void begin(int tag) {
        this.end();
        Frame frame = this.frames[this.next];
        if (frame == null) {
            frame = this.frames[this.next] = new Frame(this.ints, this.stamps);
        }
        if (frame.fence == 0) {
            frame.stamped = 0;
            frame.counted = false;
            frame.tag = tag;
            this.recording = frame;
            this.next = (this.next + 1) % SLOTS;
        }
    }

    /** Sets one of the frame's timestamps. */
    public void stamp(int which) {
        if (this.recording != null) {
            GL33C.glQueryCounter(this.recording.queries[which], GL33C.GL_TIMESTAMP);
            this.recording.stamped |= 1L << which;
        }
    }

    /** Changes the caller's number for the frame. */
    public void tag(int tag) {
        if (this.recording != null) {
            this.recording.tag = tag;
        }
    }

    /** Copies the counters from a buffer's start. */
    public void counters(int buffer) {
        if (this.recording != null) {
            GL15C.glBindBuffer(GL31C.GL_COPY_READ_BUFFER, buffer);
            GL15C.glBindBuffer(GL31C.GL_COPY_WRITE_BUFFER, this.recording.buffer);
            GL31C.glCopyBufferSubData(GL31C.GL_COPY_READ_BUFFER, GL31C.GL_COPY_WRITE_BUFFER, 0, 0, this.ints * 4L);
            this.recording.counted = true;
        }
    }

    /** The frame's last command is issued. */
    public void end() {
        if (this.recording != null) {
            this.recording.fence = GL32C.glFenceSync(GL32C.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
            this.recording = null;
        }
    }

    /** Gives the frames the GPU is done with to {@code reader}, the oldest first. */
    public void poll(Reader reader) {
        for (int i = 0; i < SLOTS; i++) {
            Frame frame = this.frames[(this.next + i) % SLOTS];
            if (frame == null || frame.fence == 0) {
                continue;
            }
            int status = GL32C.glClientWaitSync(frame.fence, 0, 0L);
            if (status != GL32C.GL_ALREADY_SIGNALED && status != GL32C.GL_CONDITION_SATISFIED) {
                return;
            }
            GL32C.glDeleteSync(frame.fence);
            frame.fence = 0;
            frame.read();
            reader.read(frame);
        }
    }

    /** Frees everything; the next {@link #begin} makes it again. */
    public void delete() {
        this.recording = null;
        this.next = 0;
        for (int i = 0; i < SLOTS; i++) {
            if (this.frames[i] != null) {
                this.frames[i].delete();
                this.frames[i] = null;
            }
        }
    }
}
