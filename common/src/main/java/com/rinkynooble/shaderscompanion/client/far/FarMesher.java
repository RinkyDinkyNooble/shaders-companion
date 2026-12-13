package com.rinkynooble.shaderscompanion.client.far;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.zip.DataFormatException;

/**
 * The far terrain's mesher: one thread for the game ("Shaders Companion far mesher", a daemon at the lowest priority)
 * that turns {@link MeshJob}s into {@link NodeMesh}es ({@link NodeMesher}) and hands them back to the job's
 * {@link FarResidency}. It never touches the store's nodes: a job carries copies, blobs or face layers.
 */
final class FarMesher {
    /** The thread's cache of neighbours' face layers. */
    private static final long LAYER_CACHE_BYTES = 16L << 20;

    final Thread thread;
    private final LinkedBlockingQueue<MeshJob> jobs = new LinkedBlockingQueue<>();
    final Pool pool = new Pool();
    private boolean loggedFailure;
    /** Nodes whose blobs don't decode, for the store's worker to look at ({@link FarNodes#recheck}). */
    final Queue<Long> damaged = new ConcurrentLinkedQueue<>();
    /** Jobs that threw (the node gets an empty mesh). */
    private volatile long failures;
    private volatile long[] statistics = new long[4];

    FarMesher() {
        thread = new Thread(this::run, "Shaders Companion far mesher");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        thread.start();
    }

    void submit(MeshJob job) {
        jobs.add(job);
    }

    /** Drops the jobs of a residency that closed. */
    void forget(FarResidency sink) {
        jobs.removeIf(job -> {
            if (job.sink == sink) {
                pool.give(job);
                return true;
            }
            return false;
        });
    }

    private void run() {
        NodeMesher mesher = new NodeMesher(LAYER_CACHE_BYTES, damaged);
        while (true) {
            MeshJob job;
            try {
                job = jobs.take();
            } catch (InterruptedException e) {
                continue;
            }
            NodeMesh mesh;
            try {
                mesh = mesher.mesh(job);
            } catch (Throwable t) {
                failures++;
                if (t instanceof DataFormatException) {
                    damaged.add(job.key);
                }
                if (!loggedFailure) {
                    loggedFailure = true;
                    ShadersCompanion.LOGGER.error("Shaders Companion far mesher: meshing node {} {} {} at level {} failed (it stays empty)", Node.keyX(job.key),
                            Node.keyY(job.key), Node.keyZ(job.key), job.level, t);
                }
                mesh = NodeMesh.empty(job.key, job.version);
            }
            pool.give(job);
            statistics = mesher.statistics();
            FarResidency sink = job.sink;
            if (sink != null) {
                sink.meshed(mesh);
            }
        }
    }

    /** For {@code far stats}. */
    String describe(double processorSeconds) {
        long[] s = statistics;
        return String.format("Mesher thread: %.1f s of processor time so far, %d jobs failed; %d blobs decoded, neighbours' face layers %d from its cache, %d decoded; "
                + "%d dark air voxels left open beside unknown terrain or broken light", processorSeconds, failures, s[0], s[1], s[2], s[3]);
    }

    /** Arrays for the jobs' copies of nodes in memory, given back once meshed (a full node's arrays are 160 KB). */
    static final class Pool {
        private final ConcurrentLinkedQueue<int[]> states = new ConcurrentLinkedQueue<>();
        private final ConcurrentLinkedQueue<byte[]> lights = new ConcurrentLinkedQueue<>();

        int[] takeState() {
            int[] a = states.poll();
            return a != null ? a : new int[Node.VOXELS];
        }

        byte[] takeLight() {
            byte[] a = lights.poll();
            return a != null ? a : new byte[Node.VOXELS];
        }

        void give(MeshJob job) {
            if (job.state != null && states.size() < 8) {
                states.add(job.state);
            }
            if (job.light != null && lights.size() < 8) {
                lights.add(job.light);
            }
            job.state = null;
            job.light = null;
        }
    }
}
