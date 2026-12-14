package com.rinkynooble.shaderscompanion.client.gl;

import java.nio.IntBuffer;
import java.util.ArrayDeque;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL31C;
import org.lwjgl.opengl.GL32C;
import org.lwjgl.opengl.GL44C;

/**
 * Writes into buffers the GPU may be reading, without ever waiting for it. Writing into such a buffer directly
 * ({@code glBufferSubData}) leaves it to the driver whether it copies the data aside or lets the render thread wait
 * until the frames in flight are done. Here the data goes into a ring of memory of its own, into a part no frame in
 * flight reads, and the GPU copies it from there into its place, in the order of the frame's other commands.
 * <p>
 * Per write: {@link #reserve} the room, {@link #put} the data, {@link #copyTo} its place. {@link #reserve} says no while
 * the GPU is too far behind: the caller tries again next frame. {@link #endFrame} once a frame. The caller saves the
 * GL_COPY_READ_BUFFER and GL_COPY_WRITE_BUFFER bindings. Render thread.
 */
public final class StagingRing {
    private static final int FLAGS = GL30C.GL_MAP_WRITE_BIT | GL44C.GL_MAP_PERSISTENT_BIT | GL44C.GL_MAP_COHERENT_BIT;

    /** The end of a frame's writes, and the fence the GPU passes once it has copied them. */
    private record Batch(long end, long fence) {
    }

    private final Space space;
    private final ArrayDeque<Batch> batches = new ArrayDeque<>();
    private int buffer;
    /** The ring's memory, mapped for as long as it lives; null without buffer storage (OpenGL 4.4), then each write goes through GL. */
    private IntBuffer mapped;
    /** Where the next {@link #put} goes, and the first int not copied to its place yet. */
    private int at;
    private int copied;

    /** A ring of this many ints. */
    public StagingRing(int ints) {
        this.space = new Space(ints);
        if (GL.getCapabilities().glBufferStorage != 0L) {
            this.buffer = GL15C.glGenBuffers();
            boolean made = GpuMemory.fits(() -> {
                GL15C.glBindBuffer(GL31C.GL_COPY_READ_BUFFER, this.buffer);
                GL44C.glBufferStorage(GL31C.GL_COPY_READ_BUFFER, ints * 4L, FLAGS);
                var memory = GL30C.glMapBufferRange(GL31C.GL_COPY_READ_BUFFER, 0, ints * 4L, FLAGS);
                this.mapped = memory == null ? null : memory.asIntBuffer();
            });
            GL15C.glBindBuffer(GL31C.GL_COPY_READ_BUFFER, 0);
            if (made && this.mapped != null) {
                return;
            }
            this.delete();
        }
        this.buffer = GpuMemory.buffer("uploads", ints * 4L, GL15C.GL_STREAM_DRAW);
    }

    /** Makes room for this many ints in one piece; false while the GPU still reads what is there. */
    public boolean reserve(int ints) {
        int place = this.space.take(ints);
        if (place < 0) {
            return false;
        }
        this.at = place;
        this.copied = place;
        return true;
    }

    /** Adds data to what was reserved. */
    public void put(int[] data, int from, int count) {
        if (this.mapped != null) {
            this.mapped.position(this.at);
            this.mapped.put(data, from, count);
        } else {
            GL15C.glBindBuffer(GL31C.GL_COPY_READ_BUFFER, this.buffer);
            GL15C.glBufferSubData(GL31C.GL_COPY_READ_BUFFER, this.at * 4L, from == 0 && count == data.length ? data : java.util.Arrays.copyOfRange(data, from, from + count));
        }
        this.at += count;
    }

    /** Copies what was put since the last copy into a buffer, from this byte on. */
    public void copyTo(int target, long offset) {
        GL15C.glBindBuffer(GL31C.GL_COPY_READ_BUFFER, this.buffer);
        GL15C.glBindBuffer(GL31C.GL_COPY_WRITE_BUFFER, target);
        GL31C.glCopyBufferSubData(GL31C.GL_COPY_READ_BUFFER, GL31C.GL_COPY_WRITE_BUFFER, this.copied * 4L, offset, (this.at - this.copied) * 4L);
        this.copied = this.at;
    }

    /** The frame's writes are issued: their room is free again once the GPU has passed them. Looks which are by now. */
    public void endFrame() {
        long end = this.space.written;
        if (end > (this.batches.isEmpty() ? this.space.freed : this.batches.peekLast().end)) {
            this.batches.add(new Batch(end, GL32C.glFenceSync(GL32C.GL_SYNC_GPU_COMMANDS_COMPLETE, 0)));
        }
        while (!this.batches.isEmpty()) {
            int status = GL32C.glClientWaitSync(this.batches.peek().fence, 0, 0L);
            if (status != GL32C.GL_ALREADY_SIGNALED && status != GL32C.GL_CONDITION_SATISFIED) {
                return;
            }
            Batch done = this.batches.poll();
            GL32C.glDeleteSync(done.fence);
            this.space.freed = done.end;
        }
    }

    /** Whether the GPU has passed all there was, as far as {@link #endFrame} has looked. */
    public boolean idle() {
        return this.batches.isEmpty();
    }

    public long bytes() {
        return this.space.size * 4L;
    }

    /** Frees the memory (unmapped with it). */
    public void delete() {
        this.mapped = null;
        GL15C.glDeleteBuffers(this.buffer);
        this.buffer = 0;
        for (Batch batch : this.batches) {
            GL32C.glDeleteSync(batch.fence);
        }
        this.batches.clear();
    }

    /** Who uses which part of the ring: places handed out one after the other, each in one piece, and freed in that order. */
    static final class Space {
        private final int size;
        /** Ints handed out and freed since the start, those skipped at the ring's end included. */
        private long written;
        long freed;

        Space(int size) {
            this.size = size;
        }

        /** Where this many ints go, or -1 while that part is in use. */
        int take(int ints) {
            int place = (int) (this.written % this.size);
            long skipped = place + (long) ints > this.size ? this.size - place : 0;
            if (this.written + skipped + ints - this.freed > this.size) {
                return -1;
            }
            this.written += skipped + ints;
            return (int) ((this.written - ints) % this.size);
        }

        long written() {
            return this.written;
        }
    }
}
