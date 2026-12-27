package com.rinkynooble.shaderscompanion.client.far;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * The far terrain's resident set, owned by the store's worker: which nodes of
 * which level must have a mesh, their mesh jobs for {@link FarMesher}, and the finished meshes for the render thread.
 * <p>
 * The set follows the levels' rings around the camera ({@link FarRings}) and is worked out again when the camera has
 * moved 8 blocks (the main thread posts where it is going, {@link CameraLead}), so the GPU's exact rule always finds a
 * resident node. A node leaves later than it would enter; a change of the settings the rings come from takes the set
 * afresh.
 * <p>
 * The nodes around the chunk terrain's edge are meshed with their <b>caves</b> ({@link NodeMesh#caves}; meshed again when
 * they come near it), which the selection draws up to {@link FarRings#CAVE_REACH} past it: there a cave leads from the
 * chunk terrain into the far terrain, whose other nodes hold filled rock in its place.
 * <p>
 * <b>Room</b>: the meshes that are sent to the render thread fit in the GPU's geometry buffer together. When they are too
 * many, the farthest nodes are left out ({@link MeshRoom}).
 * <p>
 * <b>Meshing</b>: nearest first, coarser levels first at the same distance, at most {@link #MAX_IN_FLIGHT} jobs at the
 * mesher at a time (so the worker makes a job only when the mesher is about to need one). A node whose voxels change
 * ({@link FarNodes#changeListener}) is meshed again, and so are its six neighbours at its level (their border faces read
 * its face layer), and where dark air is opened, which reaches from node to node ({@link DarkAir}), all 26. The space under
 * wide roofs reaches further still, and finer nodes take it from a coarser one: when a node it was found from changes, it is
 * looked for again, and the nodes for which it is another than before are meshed again ({@link RoofedSpace}). A result
 * older than the node's version is dropped. Only the worker adds to {@link #outbox}, so the
 * render thread sees each node's meshes and drops in order.
 */
final class FarResidency {
    static final int MAX_IN_FLIGHT = 4;
    /** Camera moves smaller than this don't change the set. */
    static final double MOVE_BLOCKS = 8;
    /** A node left out for lack of room is meshed again once it is nearer by this than where the room ends, in blocks. */
    private static final double ROOM_MARGIN = 32;
    /** The part of the GPU's room that is used: the rest is lost between the runs, and a mesh's new copy needs its place before the old one goes. */
    private static final double ROOM_USED = 7.0 / 8.0;
    /** A move this large restarts the fill clock (a teleport, or the first view). */
    private static final double JUMP_BLOCKS = 256;
    /** Most worker time a pump spends on nodes that need no job (not stored, uniform air). */
    private static final long PUMP_NANOS = 2_000_000L;
    /**
     * Each residency's versions and change stamps start at its own base, so a stamp is never reused by a later residency
     * ({@link NodeOutlines} outlives residencies and goes by stamp).
     */
    private static final java.util.concurrent.atomic.AtomicLong BASES = new java.util.concurrent.atomic.AtomicLong(1L << 40);

    /** For the render thread: this node's mesh is gone (it left the set, or its mesh became empty). */
    record Drop(long key) {
    }

    static final byte WAITING = 0;
    static final byte ABSENT = 1;
    static final byte EMPTY = 2;
    static final byte MESHED = 3;
    /** It has geometry, which the GPU has no room for. */
    static final byte LEFT_OUT = 4;
    private static final int STATUSES = 5;
    /** The space under wide roofs is looked for again this long after the first change, so that the changes that come together count as one. */
    private static final long ROOFS_DELAY = 1_000_000_000L;
    /** The set is worked out this many times between two looks for answers about roofs that nothing needs any more. */
    private static final int ROOFS_KEPT = 16;

    private static final class Entry extends MeshRoom.Claim {
        final long key;
        final int level;
        long version;
        long jobVersion = -1;
        long meshedVersion = -1;
        boolean queued;
        boolean inFlight;
        /** A non-empty mesh of it went to the outbox and wasn't dropped since. */
        boolean sent;
        /** Meshed with its caves, since it came near the chunk terrain's edge. */
        boolean caves;
        /** Its last mesh has dark air opened in it or beside it ({@link NodeMesh#opened}). */
        boolean opened;
        int pass;
        byte status = WAITING;
        int quads;
        int border;
        int dark;
        int translucent;
        int palette;
        long bytes;

        Entry(long key) {
            this.key = key;
            this.level = Node.keyLevel(key);
        }
    }

    private static final Comparator<Entry> PRIORITY = (a, b) -> {
        int c = Double.compare(a.distance, b.distance);
        return c != 0 ? c : Integer.compare(b.level, a.level);
    };

    final FarNodes store;
    private final FarMesher mesher;
    private final Runnable wake;
    private final Long2ObjectOpenHashMap<Entry> resident = new Long2ObjectOpenHashMap<>();
    /** Per node changed this session, the counter at its last change ({@link NodeOutlines} checks it). */
    private final Long2LongOpenHashMap stamps = new Long2LongOpenHashMap();
    private long counter;
    private final PriorityQueue<Entry> queue = new PriorityQueue<>(PRIORITY);
    private int inFlight;
    private final RoofedSpace roofs;
    /** The nodes whose space under wide roofs is to be looked for again. */
    private final LongLinkedOpenHashSet roofsOutdated = new LongLinkedOpenHashSet();
    /** When to look again (System.nanoTime()), while there are any. */
    private long roofsDue;
    /** Finished meshes from the mesher thread. */
    private final ConcurrentLinkedQueue<NodeMesh> done = new ConcurrentLinkedQueue<>();
    private final AtomicBoolean wakePosted = new AtomicBoolean();
    /** For the render thread, in order: {@link NodeMesh}es to show and {@link Drop}s. Only the worker adds. */
    final ConcurrentLinkedQueue<Object> outbox = new ConcurrentLinkedQueue<>();
    private final MeshRoom<Entry> room = new MeshRoom<>();
    /** The camera the set was worked out for. */
    private FarCamera setCamera;
    private int pass;
    private boolean closed;

    // The fill: from the first view or a jump until nothing waits
    private long fillStart;
    private boolean filling;
    private int fillJobs;
    private long fillMesherCpuStart;
    private long fillWorkerCpuStart;
    /** The last fill: its time, jobs, and the mesher's and the worker's processor time during it (-1 before one). */
    private long lastFillNanos = -1;
    private int lastFillJobs;
    private long lastFillMesherCpu;
    private long lastFillWorkerCpu;

    // Statistics (worker), per level
    private final int[] residentCount = new int[Node.LEVELS];
    private final int[] statusCount = new int[Node.LEVELS * STATUSES];
    private final long[] quads = new long[Node.LEVELS];
    private final long[] borderQuads = new long[Node.LEVELS];
    private final long[] darkQuads = new long[Node.LEVELS];
    private final long[] translucentQuads = new long[Node.LEVELS];
    private final long[] paletteEntries = new long[Node.LEVELS];
    private final long[] bytes = new long[Node.LEVELS];
    private long meshes;
    private long meshNanos;
    private long meshMaxNanos;
    private long[] meshNanosPerLevel = new long[Node.LEVELS];
    private long[] meshesPerLevel = new long[Node.LEVELS];
    private long jobs;
    private long jobNanos;
    private long noJob;
    private long stale;
    private long recomputes;
    private long recomputeNanos;

    FarResidency(FarNodes store, FarMesher mesher, Runnable wake) {
        this.store = store;
        this.mesher = mesher;
        this.wake = wake;
        this.roofs = new RoofedSpace(store);
        this.counter = BASES.getAndAdd(1L << 40);
        // Nodes that haven't changed in this residency have its base as their stamp
        this.stamps.defaultReturnValue(this.counter);
        store.changeListener = this::changed;
    }

    /** The camera moved, or the settings or the GPU's room changed (worker thread). */
    void camera(FarCamera camera) {
        if (closed) {
            return;
        }
        boolean rings = camera.sameRings(setCamera);
        if (rings && camera.room() == setCamera.room() && setCamera.distance(camera) + Math.abs(camera.slack() - setCamera.slack()) < MOVE_BLOCKS) {
            return;
        }
        boolean jump = !rings || setCamera.distance(camera) >= JUMP_BLOCKS;
        setCamera = camera;
        long start = System.nanoTime();
        // A settings change takes the set afresh; hysteresis is for camera movement
        recompute(camera, !rings);
        recomputes++;
        recomputeNanos += System.nanoTime() - start;
        if (jump) {
            fillStart = System.nanoTime();
            filling = true;
            fillJobs = 0;
            fillMesherCpuStart = cpu(mesher.thread);
            fillWorkerCpuStart = cpu(Thread.currentThread());
        }
    }

    private static long cpu(Thread thread) {
        return java.lang.management.ManagementFactory.getThreadMXBean().getThreadCpuTime(thread.getId());
    }

    private void recompute(FarCamera camera, boolean fresh) {
        pass++;
        FarRings.visit(camera, store.minY, store.maxY, (key, level, distance, enters, caves) -> {
            Entry e = resident.get(key);
            if (!enters && (e == null || fresh)) {
                return;
            }
            caves &= store.caveFill;
            if (e == null) {
                e = new Entry(key);
                e.version = ++counter;
                resident.put(key, e);
                residentCount[level]++;
                statusCount[level * STATUSES + WAITING]++;
            } else if (caves && !e.caves) {
                // Meshed again, now with its caves (queued below)
                e.version = ++counter;
            }
            e.caves |= caves;
            e.pass = pass;
            e.distance = distance;
        });
        LongArrayList gone = new LongArrayList();
        for (Entry e : resident.values()) {
            if (e.pass != pass) {
                gone.add(e.key);
            }
        }
        for (int i = 0; i < gone.size(); i++) {
            remove(resident.get(gone.getLong(i)));
        }
        if (pass % ROOFS_KEPT == 0) {
            for (Entry e : resident.values()) {
                roofs.keep(RoofedSpace.nodeFor(e.key));
            }
            roofs.dropUnused();
        }
        room.moved(resident.values(), (long) (camera.room() * ROOM_USED), ROOM_MARGIN, this::letGo, e -> {
            setStatus(e, WAITING);
            e.meshedVersion = -1;
        });
        // Priorities follow the camera
        queue.clear();
        for (Entry e : resident.values()) {
            e.queued = false;
            if (needsMesh(e)) {
                e.queued = true;
                queue.add(e);
            }
        }
    }

    private static boolean needsMesh(Entry e) {
        return e.version != e.meshedVersion && !e.inFlight && e.status != LEFT_OUT;
    }

    /** A node's mesh has to go, or to stay away: the GPU has no room for it, with nearer ones there. */
    private void letGo(Entry e) {
        subtract(e);
        setStatus(e, LEFT_OUT);
        drop(e);
    }

    /** The render thread lets a node's mesh go, if it was sent one. */
    private void drop(Entry e) {
        if (e.sent) {
            outbox.add(new Drop(e.key));
            e.sent = false;
        }
    }

    private void setStatus(Entry e, byte status) {
        statusCount[e.level * STATUSES + e.status]--;
        e.status = status;
        statusCount[e.level * STATUSES + status]++;
    }

    private void remove(Entry e) {
        resident.remove(e.key);
        residentCount[e.level]--;
        statusCount[e.level * STATUSES + e.status]--;
        subtract(e);
        room.release(e);
        drop(e);
    }

    /**
     * A node's voxels changed (FarNodes' listener, worker thread): it and its neighbours at its level are meshed again, and
     * where one of them has opened dark air, all the nodes around it. Where none has, only those with opened dark air of
     * their own can depend on it; should the change open some, the others follow then ({@link #setResult}).
     */
    private void changed(long key) {
        stamps.put(key, ++counter);
        if (roofsOutdated.isEmpty()) {
            roofsDue = System.nanoTime() + ROOFS_DELAY;
        }
        roofs.changed(key, roofsOutdated::add);
        Entry own = resident.get(key);
        boolean opened = own != null && own.opened;
        if (own != null) {
            bump(own);
        }
        for (int d = 0; d < 6; d++) {
            Entry beside = resident.get(beside(key, d));
            if (beside != null) {
                opened |= beside.opened;
                bump(beside);
            }
        }
        boolean all = opened;
        around(key, e -> {
            if (all || e.opened) {
                bump(e);
            }
        });
    }

    /** Looks again for the space under wide roofs around a node, and has those nodes meshed again for which it is another now. */
    private void lookUnderRoofs(long key) {
        roofsOutdated.remove(key);
        int[] box = roofs.lookAgain(key);
        if (box == null) {
            return;
        }
        // The node itself, and the finer ones in it that take the answer
        for (int level = Node.keyLevel(key); level >= 0 && level >= Node.keyLevel(key) - RoofedSpace.LEVEL; level--) {
            int down = Node.keyLevel(key) - level;
            int size = Node.SIZE >> down;
            for (int i = 0; i < 1 << 3 * down; i++) {
                int x = i & (1 << down) - 1;
                int z = i >> down & (1 << down) - 1;
                int y = i >> 2 * down;
                if (touches(x * size, size, box, 0) && touches(y * size, size, box, 1) && touches(z * size, size, box, 2)) {
                    Entry e = resident.get(Node.key(level, (Node.keyX(key) << down) + x, (Node.keyY(key) << down) + y, (Node.keyZ(key) << down) + z));
                    if (e != null) {
                        bump(e);
                    }
                }
            }
            if (Node.keyLevel(key) > RoofedSpace.LEVEL) {
                return;
            }
        }
    }

    /** Whether a node that starts here, and what it sees around it, reach into a box along one axis. */
    private static boolean touches(int from, int size, int[] box, int axis) {
        return from - RoofedSpace.PAD <= box[3 + axis] && from + size + RoofedSpace.PAD > box[axis];
    }

    private static long beside(long key, int d) {
        return Node.key(Node.keyLevel(key), Node.keyX(key) + NodeSides.STEP_X[d], Node.keyY(key) + NodeSides.STEP_Y[d], Node.keyZ(key) + NodeSides.STEP_Z[d]);
    }

    /** The resident ones of the 26 nodes around one. */
    private void around(long key, Consumer<Entry> action) {
        for (int dy = -1; dy <= 1; dy++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    Entry e = resident.get(Node.key(Node.keyLevel(key), Node.keyX(key) + dx, Node.keyY(key) + dy, Node.keyZ(key) + dz));
                    if (e != null && e.key != key) {
                        action.accept(e);
                    }
                }
            }
        }
    }

    /**
     * A node's mesh has opened dark air and its last one had none (or it is its first): the nodes around it that were meshed
     * before the change that opened it, in the node or next door to it, are meshed again.
     */
    private void openedAnew(long key) {
        long change = stamp(key);
        for (int d = 0; d < 6; d++) {
            change = Math.max(change, stamp(beside(key, d)));
        }
        long since = change;
        around(key, e -> {
            if (e.version < since) {
                bump(e);
            }
        });
    }

    private void bump(Entry e) {
        e.version = ++counter;
        if (!e.queued && needsMesh(e)) {
            e.queued = true;
            queue.add(e);
        }
    }

    private long stamp(long key) {
        return stamps.get(key);
    }

    /** A finished mesh (the mesher thread): queued for the worker, which is woken if it waits. */
    void meshed(NodeMesh mesh) {
        done.add(mesh);
        if (wakePosted.compareAndSet(false, true)) {
            wake.run();
        }
    }

    /** Nanoseconds until there is work here: 0 when results wait or a job can be made, Long.MAX_VALUE when there is none. */
    long nanosUntilWork() {
        if (!done.isEmpty() || inFlight < MAX_IN_FLIGHT && !queue.isEmpty()) {
            return 0;
        }
        return roofsOutdated.isEmpty() ? Long.MAX_VALUE : Math.max(0, roofsDue - System.nanoTime());
    }

    /** Takes finished meshes and makes jobs while the mesher has room (worker thread, after every task). */
    void pump(long now) {
        if (closed) {
            return;
        }
        wakePosted.set(false);
        NodeMesh mesh;
        while ((mesh = done.poll()) != null) {
            inFlight--;
            accept(mesh);
        }
        long start = System.nanoTime();
        while (!roofsOutdated.isEmpty() && start - roofsDue >= 0 && System.nanoTime() - start < PUMP_NANOS) {
            lookUnderRoofs(roofsOutdated.firstLong());
        }
        start = System.nanoTime();
        while (inFlight < MAX_IN_FLIGHT && !queue.isEmpty() && System.nanoTime() - start < PUMP_NANOS) {
            Entry e = queue.poll();
            e.queued = false;
            if (resident.get(e.key) != e || !needsMesh(e)) {
                continue;
            }
            // Before its job takes the answer, so that the others that rest on it follow
            long under = RoofedSpace.nodeFor(e.key);
            if (roofsOutdated.contains(under)) {
                lookUnderRoofs(under);
                if (e.queued) {
                    continue;
                }
            }
            long t0 = System.nanoTime();
            MeshJob job = MeshJob.make(store, e.key, e.version, this::stamp, mesher.outlines, roofs, mesher.pool);
            jobNanos += System.nanoTime() - t0;
            if (job == MeshJob.ABSENT || job == MeshJob.EMPTY) {
                noJob++;
                setResult(e, job == MeshJob.ABSENT ? ABSENT : EMPTY, null);
                continue;
            }
            job.sink = this;
            job.caves = e.caves;
            e.inFlight = true;
            e.jobVersion = e.version;
            inFlight++;
            jobs++;
            fillJobs++;
            mesher.submit(job);
        }
        if (filling && inFlight == 0 && queue.isEmpty() && roofsOutdated.isEmpty()) {
            filling = false;
            lastFillNanos = System.nanoTime() - fillStart;
            lastFillJobs = fillJobs;
            lastFillMesherCpu = cpu(mesher.thread) - fillMesherCpuStart;
            lastFillWorkerCpu = cpu(Thread.currentThread()) - fillWorkerCpuStart;
            ShadersCompanion.LOGGER.debug("Shaders Companion far terrain: {} resident nodes meshed in {} ms ({} jobs; the mesher's processor {} ms, the worker's {} ms)",
                    resident.size(), lastFillNanos / 1_000_000, fillJobs, lastFillMesherCpu / 1_000_000, lastFillWorkerCpu / 1_000_000);
        }
    }

    private void accept(NodeMesh mesh) {
        meshes++;
        meshNanos += mesh.nanos;
        meshMaxNanos = Math.max(meshMaxNanos, mesh.nanos);
        meshNanosPerLevel[mesh.level] += mesh.nanos;
        meshesPerLevel[mesh.level]++;
        Entry e = resident.get(mesh.key);
        if (e == null || e.jobVersion != mesh.version) {
            stale++;
            return;
        }
        e.inFlight = false;
        if (e.version != mesh.version) {
            // Changed while it was meshed: again
            stale++;
            if (!e.queued) {
                e.queued = true;
                queue.add(e);
            }
            return;
        }
        setResult(e, mesh.empty() ? EMPTY : MESHED, mesh);
    }

    private void setResult(Entry e, byte status, NodeMesh mesh) {
        subtract(e);
        e.meshedVersion = e.version;
        boolean opened = mesh != null && mesh.opened;
        if (opened && !e.opened) {
            openedAnew(e.key);
        }
        e.opened = opened;
        if (mesh == null || mesh.empty()) {
            setStatus(e, status);
            room.release(e);
            drop(e);
            return;
        }
        if (!room.take(e, mesh.units(), this::letGo)) {
            letGo(e);
            return;
        }
        setStatus(e, status);
        e.quads = mesh.quadCount;
        e.border = mesh.borderQuads();
        e.dark = mesh.darkQuads;
        e.translucent = mesh.translucentQuads();
        e.palette = mesh.palette.length;
        e.bytes = mesh.bytes();
        quads[e.level] += e.quads;
        borderQuads[e.level] += e.border;
        darkQuads[e.level] += e.dark;
        translucentQuads[e.level] += e.translucent;
        paletteEntries[e.level] += e.palette;
        bytes[e.level] += e.bytes;
        outbox.add(mesh);
        e.sent = true;
    }

    private void subtract(Entry e) {
        quads[e.level] -= e.quads;
        borderQuads[e.level] -= e.border;
        darkQuads[e.level] -= e.dark;
        translucentQuads[e.level] -= e.translucent;
        paletteEntries[e.level] -= e.palette;
        bytes[e.level] -= e.bytes;
        e.quads = 0;
        e.border = 0;
        e.dark = 0;
        e.translucent = 0;
        e.palette = 0;
        e.bytes = 0;
    }

    /** The store closed or meshing was turned off: no more jobs, results or changes (worker thread). */
    void close() {
        closed = true;
        if (store.changeListener != null) {
            store.changeListener = null;
        }
        mesher.forget(this);
        done.clear();
    }

    // Status and statistics (worker thread)

    /** The status line's part: "R resident nodes (W waiting for a mesh), G with geometry, Q quads (B MB), X us a node". */
    String status() {
        int total = resident.size();
        long q = 0;
        long b = 0;
        int geometry = 0;
        for (int level = 0; level < Node.LEVELS; level++) {
            q += quads[level];
            b += bytes[level];
            geometry += statusCount[level * STATUSES + MESHED];
        }
        String fill = filling ? String.format(", filling for %.1f s", (System.nanoTime() - fillStart) / 1.0e9)
                : lastFillNanos >= 0 ? String.format(", filled in %.1f s", lastFillNanos / 1.0e9) : "";
        String out = room.leftOut() == 0 ? "" : String.format(", the farthest %d left out (farGpuMb is full)", room.leftOut());
        return String.format("%d resident nodes (%d waiting for a mesh, %d at the mesher), %d with geometry, %d quads (%.1f MB)%s, %.0f us a node meshed%s", total,
                queue.size(), inFlight, geometry, q, b / 1048576.0, out, meshes == 0 ? 0.0 : meshNanos / 1.0e3 / meshes, fill);
    }

    /** The {@code far stats} lines. */
    String[] lines() {
        List<String> lines = new ArrayList<>();
        FarCamera v = setCamera;
        long q = 0;
        long b = 0;
        long border = 0;
        long dark = 0;
        int geometry = 0;
        for (int level = 0; level < Node.LEVELS; level++) {
            q += quads[level];
            b += bytes[level];
            border += borderQuads[level];
            dark += darkQuads[level];
            geometry += statusCount[level * STATUSES + MESHED];
        }
        lines.add(String.format("Far terrain: %d resident nodes, %d with geometry, %d quads (%d border, %d dark), %.1f MB of quads and palettes; far range %d, K %.0f, "
                        + "camera %.0f %.0f %.0f, render distance %d%s", resident.size(), geometry, q, border, dark, b / 1048576.0, v == null ? 0 : v.farRange(),
                v == null ? 0.0 : v.k(), v == null ? 0.0 : v.x(), v == null ? 0.0 : v.y(), v == null ? 0.0 : v.z(), v == null ? 0 : v.renderDistance(),
                v != null && v.keepInside() ? ", the chunk terrain's nodes kept for the far shadow map" : ""));
        for (int level = 0; level < Node.LEVELS; level++) {
            if (residentCount[level] == 0) {
                continue;
            }
            double inner = v == null ? 0 : level == 0 ? 0 : v.k() * (1 << level);
            double outer = v == null ? 0 : level == Node.LEVELS - 1 ? v.farRange() : Math.min(v.k() * (2 << level), v.farRange());
            lines.add(String.format("  level %d (%.0f to %.0f blocks): %d resident, %d not stored, %d empty, %d waiting, %d left out for lack of room, %d with geometry; %d quads (%d border, %d dark, %d translucent), "
                            + "%d palette entries, %.2f MB; %.0f us a node meshed (%d meshes)", level, inner, outer, residentCount[level],
                    statusCount[level * STATUSES + ABSENT], statusCount[level * STATUSES + EMPTY], statusCount[level * STATUSES + WAITING],
                    statusCount[level * STATUSES + LEFT_OUT], statusCount[level * STATUSES + MESHED], quads[level],
                    borderQuads[level], darkQuads[level], translucentQuads[level], paletteEntries[level], bytes[level] / 1048576.0,
                    meshesPerLevel[level] == 0 ? 0.0 : meshNanosPerLevel[level] / 1.0e3 / meshesPerLevel[level], meshesPerLevel[level]));
        }
        lines.add(String.format("Meshing: %d meshes, %.0f us each on average, at most %.0f us; %d jobs made, %.0f us of the worker each; %d nodes needed no job (not stored "
                        + "or uniform air); %d stale results; the set worked out %d times, %.2f ms each; disk: %d blobs read for jobs, %.0f us each", meshes,
                meshes == 0 ? 0.0 : meshNanos / 1.0e3 / meshes, meshMaxNanos / 1.0e3, jobs, jobs == 0 ? 0.0 : jobNanos / 1.0e3 / jobs, noJob, stale, recomputes,
                recomputes == 0 ? 0.0 : recomputeNanos / 1.0e6 / recomputes, store.stored.rawReads,
                store.stored.rawReads == 0 ? 0.0 : store.stored.rawReadNanos / 1.0e3 / store.stored.rawReads));
        lines.add(roofs.describe());
        if (lastFillNanos >= 0) {
            lines.add(String.format("Last fill: %.1f s, %d jobs; the mesher's processor %.1f s, the worker's %.1f s", lastFillNanos / 1.0e9, lastFillJobs,
                    lastFillMesherCpu / 1.0e9, lastFillWorkerCpu / 1.0e9));
        }
        return lines.toArray(new String[0]);
    }
}
