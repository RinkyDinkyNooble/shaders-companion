package com.rinkynooble.shaderscompanion.client.far;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.client.gl.GpuMemory;
import com.rinkynooble.shaderscompanion.client.gl.GpuReadback;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL31C;
import org.lwjgl.opengl.GL40C;
import org.lwjgl.opengl.GL42C;
import org.lwjgl.opengl.GL43C;
import org.lwjgl.opengl.GL46C;

/**
 * The GPU's draw commands for one use of the far terrain (the screen, the shadow map, the mod's views): a selection pass
 * ({@link FarSelection}) appends a command for each part of a node it picks, and indirect draws take them from there.
 * <p>
 * Each view of a frame has its own slice of the command buffer, in regions that are drawn apart, and its own counters
 * (the commands of each region, then at 4 the nodes and at 5 the quads picked), so no selection writes what an earlier
 * view's draw may still read. A region holds {@code share} commands a node record at first. The counters come back a few
 * frames later ({@link GpuReadback}); when they say that a region was too small, all of them grow to hold every range of
 * every record.
 * <p>
 * Where a draw can't take its count from a buffer ({@link FarGl#countFromGpu}), the commands are zeroed first and more
 * are drawn than there are ({@link Estimate}). A view that suddenly sees more than that misses the rest until the
 * counters are back; {@link #cutShort} tells whoever keeps what was drawn. Uses whose counts have nothing to do with each
 * other need a FarCommands each.
 * Render thread; the caller saves the GL state ({@link FarGlState}).
 */
final class FarCommands {
    /** Each view's counters take this much of their buffer (every storage buffer offset alignment divides it). */
    private static final int COUNTER_STRIDE = 256;
    private static final int COUNTER_INTS = 8;
    private static final int LEAST_COMMANDS = 4096;
    static final int NODES = 4;
    static final int QUADS = 5;
    /** Without a count from the GPU: the commands of a region that were drawn (0: as many as there are). */
    private static final int DRAWN = 6;

    /** How many commands of a region are drawn where a draw can't take their number from the GPU: twice as many as the last frames had. */
    static final class Estimate {
        private int capacity;
        private int commands;
        private boolean counted;

        /** The regions hold this many now, and nothing is known of how many they need: all are drawn. */
        void start(int capacity) {
            this.capacity = capacity;
            commands = capacity;
            counted = false;
        }

        /** A frame came back, with this many commands in the fullest region. */
        void count(long most) {
            long wanted = Math.max(LEAST_COMMANDS, 2 * most);
            // Up at once, down slowly, but for the first time
            commands = (int) Math.min(capacity, counted ? Math.max(wanted, commands - commands / 64) : wanted);
            counted = true;
        }

        int commands() {
            return commands;
        }
    }

    private final String what;
    private final int mostViews;
    private final int regions;
    private final int firstShare;
    final GpuReadback readback;
    private int share;
    private int commands;
    private int counters;
    private int slices;
    /** Commands a region holds, a multiple of 64 (a slice then starts at any storage buffer offset alignment up to 256 bytes). */
    private int capacity;
    private final Estimate estimate = new Estimate();

    /**
     * @param what      what it draws, for messages
     * @param mostViews the most views of a frame
     * @param share     a region's commands a record at first
     * @param stamps    timestamps a frame
     */
    FarCommands(String what, int mostViews, int regions, int share, int stamps) {
        this.what = what;
        this.mostViews = mostViews;
        this.regions = regions;
        this.firstShare = share;
        this.share = share;
        this.readback = new GpuReadback(mostViews * COUNTER_STRIDE / 4, stamps);
    }

    /** Makes room for this many views (at most the most) of this many records; throws when the graphics card has none. */
    void ensure(int views, int records) {
        if (counters == 0) {
            counters = GpuMemory.buffer("the counters of " + what, (long) mostViews * COUNTER_STRIDE, GL15C.GL_DYNAMIC_DRAW);
        }
        int wanted = regionSize(records, share);
        int wantedSlices = Math.max(slices, Math.min(views, mostViews));
        if (commands != 0 && wanted == capacity && wantedSlices == slices) {
            return;
        }
        deleteCommands();
        commands = GpuMemory.buffer("the draw commands of " + what, (long) wantedSlices * regions * wanted * FarGl.COMMAND_BYTES, GL15C.GL_DYNAMIC_DRAW);
        capacity = wanted;
        slices = wantedSlices;
        estimate.start(capacity);
    }

    /** The commands a region holds for this many records with a share each. */
    static int regionSize(int records, int share) {
        return (Math.max(LEAST_COMMANDS, records * share) + 63) / 64 * 64;
    }

    int slices() {
        return slices;
    }

    /** Runs a view's selection over the records in the buffers: its commands and counters are then ready to draw. */
    void select(int view, FarSelection selection, FarGpuBuffers buffers) {
        fill(counters, (long) view * COUNTER_STRIDE, COUNTER_INTS * 4L, 0);
        if (!FarGl.countFromGpu()) {
            fill(counters, (long) view * COUNTER_STRIDE + DRAWN * 4L, 4, estimate.commands());
            for (int region = 0; region < regions; region++) {
                fill(commands, offset(view, region), (long) estimate.commands() * FarGl.COMMAND_BYTES, 0);
            }
        }
        selection.use(buffers.recordHigh(), capacity);
        GL30C.glBindBufferBase(GL43C.GL_SHADER_STORAGE_BUFFER, 1, buffers.records);
        GL30C.glBindBufferRange(GL43C.GL_SHADER_STORAGE_BUFFER, 2, commands, offset(view, 0), (long) regions * capacity * FarGl.COMMAND_BYTES);
        GL30C.glBindBufferRange(GL43C.GL_SHADER_STORAGE_BUFFER, 3, counters, (long) view * COUNTER_STRIDE, COUNTER_INTS * 4L);
        if (buffers.recordHigh() > 0) {
            GL43C.glDispatchCompute((buffers.recordHigh() + 63) / 64, 1, 1);
        }
        // For the draws, and for the counters' copy and what is zeroed next (buffer updates)
        GL42C.glMemoryBarrier(GL42C.GL_COMMAND_BARRIER_BIT | GL43C.GL_SHADER_STORAGE_BARRIER_BIT | GL42C.GL_BUFFER_UPDATE_BARRIER_BIT);
    }

    private static void fill(int buffer, long offset, long bytes, int value) {
        GL15C.glBindBuffer(GL31C.GL_COPY_WRITE_BUFFER, buffer);
        GL43C.glClearBufferSubData(GL31C.GL_COPY_WRITE_BUFFER, GL30C.GL_R32UI, offset, bytes, GL30C.GL_RED_INTEGER, GL11C.GL_UNSIGNED_INT, new int[]{value});
    }

    /** Draws a region of a view's commands with the program, the vertex array and the storage buffers as bound. */
    void draw(int view, int region) {
        GL15C.glBindBuffer(GL40C.GL_DRAW_INDIRECT_BUFFER, commands);
        if (FarGl.countFromGpu()) {
            GL15C.glBindBuffer(GL46C.GL_PARAMETER_BUFFER, counters);
        }
        FarGl.multiDraw(offset(view, region), (long) view * COUNTER_STRIDE + region * 4L, FarGl.countFromGpu() ? capacity : estimate.commands());
    }

    private long offset(int view, int region) {
        return ((long) view * regions + region) * capacity * FarGl.COMMAND_BYTES;
    }

    /** Has the frame's counters read back (after its last selection, while the frame is recorded). */
    void readCounters() {
        readback.counters(counters);
    }

    /** A view's counter in a frame that came back. */
    static long counted(GpuReadback.Frame frame, int view, int counter) {
        return Integer.toUnsignedLong(frame.counters[view * COUNTER_STRIDE / 4 + counter]);
    }

    /**
     * Gives the frames that came back, with their number of views in the tag's low 8 bits, to the reader, and fits the
     * regions to what they counted (from the next {@link #ensure}).
     */
    void poll(GpuReadback.Reader reader) {
        readback.poll(frame -> {
            long most = 0;
            for (int view = 0; view < (frame.tag & 0xFF); view++) {
                most = Math.max(most, fullest(frame, view));
            }
            if (most > capacity && share < NodeMesh.RANGES) {
                share = NodeMesh.RANGES;
                ShadersCompanion.LOGGER.info("Shaders Companion far terrain: {} needed {} draw commands in a region of {}; the regions now hold every range of every node",
                        what, most, capacity);
            }
            estimate.count(most);
            reader.read(frame);
        });
    }

    private long fullest(GpuReadback.Frame frame, int view) {
        long most = 0;
        for (int region = 0; region < regions; region++) {
            most = Math.max(most, counted(frame, view, region));
        }
        return most;
    }

    /** Whether a view in a frame that came back had more commands than were drawn. */
    boolean cutShort(GpuReadback.Frame frame, int view) {
        long drawn = counted(frame, view, DRAWN);
        return drawn != 0 && fullest(frame, view) > drawn;
    }

    private void deleteCommands() {
        if (commands != 0) {
            GL15C.glDeleteBuffers(commands);
            commands = 0;
        }
    }

    /** Frees everything; {@link #ensure} makes it again. */
    void delete() {
        deleteCommands();
        if (counters != 0) {
            GL15C.glDeleteBuffers(counters);
            counters = 0;
        }
        readback.delete();
        slices = 0;
        capacity = 0;
        share = firstShare;
    }

    /** Video memory, in bytes. */
    long bytes() {
        return commands == 0 ? 0 : (long) slices * regions * capacity * FarGl.COMMAND_BYTES;
    }

    /** For the status line. */
    String describe() {
        return String.format("commands %d a region, %d slices, %.1f MB", capacity, slices, bytes() / 1048576.0);
    }
}
