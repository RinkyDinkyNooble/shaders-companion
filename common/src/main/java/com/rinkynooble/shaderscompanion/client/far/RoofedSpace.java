package com.rinkynooble.shaderscompanion.client.far;

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.Arrays;
import java.util.function.LongConsumer;
import java.util.zip.DataFormatException;

/**
 * Finds the dark air ({@link VoxelClass#FILL}) under wide roofs. Sky light ends 14 blocks in from a roof's edge, so the
 * middle of a hall on pillars, or of the space under a broad deck, is as dark as a cave, but one looks through it from side
 * to side: it must be drawn as air ({@link DarkAir}).
 * <p>
 * What tells it from a cave is how it joins the open. Dark air is <b>roofed space</b> when one gets there from <b>broad
 * daylight</b>, a place the sky shines into that is some {@link #BROAD} blocks wide both ways (a street is), through air, lit
 * or not, within {@link #REACH} blocks, going sideways and up only. Shafts and ravines are narrower than that, and most caves
 * lead down.
 * <p>
 * It is looked for in a node's voxels and those of the 26 nodes around it, for a node of level {@link #LEVEL} or coarser;
 * finer nodes take it from the node of that level they lie in. So the levels in sight agree on it, it is found once
 * for 73 of them, and a way in has to be some 4 to 8 blocks wide to count, which small tunnels aren't. Every voxel's answer
 * is the same whichever node asks. Worker thread only.
 */
final class RoofedSpace {
    /** The finest level it is looked for at. */
    static final int LEVEL = 2;
    /** Voxels around a node that its answer covers too, on every side: as far as {@link DarkAir} goes on from them. */
    static final int PAD = 5;
    /** The rows of an answer, each way. */
    static final int SPAN = Node.SIZE + 2 * PAD;
    /** How wide broad daylight is, in blocks ({@link #broad}). */
    static final int BROAD = 16;
    /** How far from broad daylight roofed space goes, in blocks. With {@link #PAD} and {@link #BROAD} it fits in a node at {@link #LEVEL}. */
    static final int REACH = 88;
    /** Nodes whose air is kept (12 KB each at most). */
    private static final int AIR_KEPT = 1024;
    /** Voxels looked at, each way: three nodes. */
    private static final int WIDE = 3 * Node.SIZE;
    private static final int ROWS = WIDE * WIDE;
    /** From one of them to those sideways and above, in {@link #at}'s order. */
    private static final int[] ONWARD = {-1, 1, -WIDE, WIDE, ROWS};

    /** A node's air, which of it is dark and which has full sky light: a bit a voxel, row z + 32 y, bit x. */
    private record Air(int[] air, int[] dark, int[] sunlit) {
        private static final int[] NONE = new int[Node.SIZE * Node.SIZE];
        private static final int[] ALL = new int[Node.SIZE * Node.SIZE];

        static {
            Arrays.fill(ALL, -1);
        }

        static final Air UNKNOWN = new Air(NONE, NONE, NONE);
        static final Air SKY = new Air(ALL, NONE, ALL);

        static Air uniform(int voxelClass, int light) {
            return voxelClass == VoxelClass.FILL ? new Air(ALL, ALL, NONE) : voxelClass != VoxelClass.AIR ? UNKNOWN : full(light) ? SKY : new Air(ALL, NONE, NONE);
        }
    }

    /** The answer for a node, kept while meshes rest on it. */
    private static final class Kept {
        /** The roofed space, a bit a voxel: row z + SPAN y, bit x, from {@link #PAD} voxels before the node on; null when there is none. */
        long[] rows;
        /** Voxels it was found from have changed. */
        boolean outdated;
        /** Still in use ({@link #keep}). */
        boolean used = true;
    }

    private final FarNodes store;
    private final Long2ObjectOpenHashMap<Kept> kept = new Long2ObjectOpenHashMap<>();
    private final Long2ObjectLinkedOpenHashMap<Air> airs = new Long2ObjectLinkedOpenHashMap<>();
    private final NodeCodec codec = new NodeCodec(NodeCodec.DEFAULT_LEVEL);
    // Scratch: a node decoded, the three nodes' rows of air (3 ints each), what is reached, the voxels to go on from
    private final int[] state = new int[Node.VOXELS];
    private final byte[] light = new byte[Node.VOXELS];
    private final short[] biome = new short[Node.BIOME_CELLS];
    private final int[] air = new int[3 * ROWS];
    private final int[] dark = new int[3 * ROWS];
    private final int[] sunlit = new int[3 * ROWS];
    private final int[] reached = new int[3 * ROWS];
    private int[] queue = new int[4096];
    private int queued;
    // Statistics
    private long found;
    private long nanos;

    RoofedSpace(FarNodes store) {
        this.store = store;
    }

    /** The node whose answer another one takes: itself, or the one of {@link #LEVEL} it lies in. */
    static long nodeFor(long key) {
        int up = LEVEL - Node.keyLevel(key);
        return up <= 0 ? key : Node.key(LEVEL, Node.keyX(key) >> up, Node.keyY(key) >> up, Node.keyZ(key) >> up);
    }

    /** The roofed space in and around a node of {@link #LEVEL} or coarser ({@link Kept#rows}), or null; found when it isn't known. Don't change what it returns. */
    long[] in(long key) {
        Kept known = kept.get(key);
        if (known == null) {
            known = new Kept();
            known.rows = find(key);
            kept.put(key, known);
        } else if (known.outdated) {
            known.rows = find(key);
            known.outdated = false;
        }
        return known.rows;
    }

    /** A node's voxels changed: the answers found from them are out of date, and {@code outdated} takes their nodes. */
    void changed(long key, LongConsumer outdated) {
        int level = Node.keyLevel(key);
        if (level < LEVEL) {
            return;
        }
        airs.remove(key);
        for (int i = 0; i < 27; i++) {
            long around = Node.key(level, Node.keyX(key) + i % 3 - 1, Node.keyY(key) + i / 9 - 1, Node.keyZ(key) + i / 3 % 3 - 1);
            Kept known = kept.get(around);
            if (known != null && !known.outdated) {
                known.outdated = true;
                outdated.accept(around);
            }
        }
    }

    /**
     * Looks again at a node whose answer is out of date; returns the box around the voxels it changed for (min x, y, z, max x, y, z,
     * inclusive, from the node's first voxel), or null when it is as it was.
     */
    int[] lookAgain(long key) {
        Kept known = kept.get(key);
        if (known == null || !known.outdated) {
            return null;
        }
        long[] before = known.rows;
        long[] now = in(key);
        if (before == null && now == null) {
            return null;
        }
        int[] box = {SPAN, SPAN, SPAN, -1, -1, -1};
        for (int row = 0; row < SPAN * SPAN; row++) {
            long differs = (before == null ? 0 : before[row]) ^ (now == null ? 0 : now[row]);
            if (differs != 0) {
                int y = row / SPAN;
                int z = row % SPAN;
                box[0] = Math.min(box[0], Long.numberOfTrailingZeros(differs));
                box[1] = Math.min(box[1], y);
                box[2] = Math.min(box[2], z);
                box[3] = Math.max(box[3], 63 - Long.numberOfLeadingZeros(differs));
                box[4] = Math.max(box[4], y);
                box[5] = Math.max(box[5], z);
            }
        }
        if (box[3] < 0) {
            return null;
        }
        for (int i = 0; i < 6; i++) {
            box[i] -= PAD;
        }
        return box;
    }

    /** An answer is still in use: {@link #dropUnused} keeps it once. */
    void keep(long key) {
        Kept known = kept.get(key);
        if (known != null) {
            known.used = true;
        }
    }

    /** Lets go of the answers nobody asked to keep since the last time. */
    void dropUnused() {
        kept.values().removeIf(known -> {
            boolean unused = !known.used;
            known.used = false;
            return unused;
        });
    }

    /** For {@code far stats}. */
    String describe() {
        long spaces = kept.values().stream().filter(known -> known.rows != null).count();
        return String.format("Space under wide roofs: looked for around %d nodes, there in %d; looked %d times, %.0f us each", kept.size(), spaces, found,
                found == 0 ? 0.0 : nanos / 1.0e3 / found);
    }

    /**
     * {@link #BROAD} in voxels of a level. A coarse voxel is as bright as the brightest of its blocks, so a shaft can make the
     * two voxels it lies across sunlit: three mean that one between them is sunlit from side to side.
     */
    static int broad(int level) {
        return Math.max(3, BROAD >> level);
    }

    private static boolean full(int light) {
        return (light & 0xF0) == 0xF0;
    }

    // Finding it

    private long[] find(long key) {
        long start = System.nanoTime();
        int level = Node.keyLevel(key);
        VoxelRules rules = new VoxelRules(store.meshClasses(), store.states.size(), store.caveFill, 0, 0);
        boolean anyDark = false;
        for (int i = 0; i < 27; i++) {
            Air of = air(rules, level, Node.keyX(key) + i % 3 - 1, Node.keyY(key) + i / 9 - 1, Node.keyZ(key) + i / 3 % 3 - 1);
            anyDark |= of.dark != Air.NONE;
            for (int y = 0; y < Node.SIZE; y++) {
                int to = 3 * (WIDE * (i / 9 * Node.SIZE + y) + i / 3 % 3 * Node.SIZE) + i % 3;
                for (int from = y * Node.SIZE; from < (y + 1) * Node.SIZE; from++, to += 3) {
                    air[to] = of.air[from];
                    dark[to] = of.dark[from];
                    sunlit[to] = of.sunlit[from];
                }
            }
        }
        long[] out = anyDark && besideLight() && broadDaylight(broad(level)) ? spread(Math.max(1, REACH >> level)) : null;
        found++;
        nanos += System.nanoTime() - start;
        return out;
    }

    /** Whether dark air lies beside or above lit air anywhere, so that a way in could be there. */
    private boolean besideLight() {
        for (int at = 0; at < 3 * ROWS; at++) {
            reached[at] = air[at] & ~dark[at];
        }
        for (int y = 0, at = 0; y < WIDE; y++) {
            for (int z = 0; z < WIDE; z++) {
                for (int word = 0; word < 3; word++, at++) {
                    if (dark[at] != 0 && (dark[at] & besideReached(y, z, word, at)) != 0) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** The voxels of a row's int that lie beside or above a {@link #reached} one. */
    private int besideReached(int y, int z, int word, int at) {
        int out = reached[at] << 1 | reached[at] >>> 1;
        out |= word > 0 ? reached[at - 1] >>> 31 : 0;
        out |= word < 2 ? reached[at + 1] << 31 : 0;
        out |= z > 0 ? reached[at - 3] : 0;
        out |= z < WIDE - 1 ? reached[at + 3] : 0;
        return y > 0 ? out | reached[at - 3 * WIDE] : out;
    }

    /** Marks as {@link #reached} the air the sky shines into, wherever that is this many voxels wide both ways; returns whether there is any. */
    private boolean broadDaylight(int size) {
        // Which voxels are the lowest corner of such a square: along x, then along z (rows in rising order: those read are as they were)
        for (int at = 0; at < 3 * ROWS; at += 3) {
            int a = sunlit[at];
            int b = sunlit[at + 1];
            int c = sunlit[at + 2];
            for (int i = 1; i < size; i++) {
                a &= sunlit[at] >>> i | sunlit[at + 1] << 32 - i;
                b &= sunlit[at + 1] >>> i | sunlit[at + 2] << 32 - i;
                c &= sunlit[at + 2] >>> i;
            }
            reached[at] = a;
            reached[at + 1] = b;
            reached[at + 2] = c;
        }
        int any = 0;
        int last = 3 * (WIDE - size);
        for (int layer = 0; layer < 3 * ROWS; layer += 3 * WIDE) {
            for (int at = layer; at < layer + 3 * WIDE; at++) {
                if (at >= layer + last + 3) {
                    reached[at] = 0;
                }
                for (int i = 1; i < size && reached[at] != 0; i++) {
                    reached[at] &= reached[at + 3 * i];
                }
                any |= reached[at];
            }
        }
        if (any == 0) {
            return false;
        }
        // And from the corners the squares again (in falling order)
        for (int layer = 0; layer < 3 * ROWS; layer += 3 * WIDE) {
            for (int at = layer + 3 * WIDE - 1; at >= layer; at--) {
                for (int i = 1; i < size && at - 3 * i >= layer; i++) {
                    reached[at] |= reached[at - 3 * i];
                }
            }
        }
        for (int at = 0; at < 3 * ROWS; at += 3) {
            int a = reached[at];
            int b = reached[at + 1];
            int c = reached[at + 2];
            for (int i = 1; i < size; i++) {
                a |= reached[at] << i;
                b |= reached[at + 1] << i | reached[at] >>> 32 - i;
                c |= reached[at + 2] << i | reached[at + 1] >>> 32 - i;
            }
            reached[at] = a;
            reached[at + 1] = b;
            reached[at + 2] = c;
        }
        return true;
    }

    /** Goes this many voxels on from broad daylight, and returns the dark air it gets to in and around the node, or null. */
    private long[] spread(int steps) {
        // The first step, row by row
        queued = 0;
        for (int y = 0, at = 0; y < WIDE; y++) {
            for (int z = 0; z < WIDE; z++) {
                for (int word = 0; word < 3; word++, at++) {
                    int more = air[at] & ~reached[at];
                    for (int bits = more == 0 ? 0 : more & besideReached(y, z, word, at); bits != 0; bits &= bits - 1) {
                        enqueue((y * WIDE + z) * WIDE + 32 * word + Integer.numberOfTrailingZeros(bits));
                    }
                }
            }
        }
        for (int i = 0; i < queued; i++) {
            reached[word(queue[i])] |= 1 << queue[i] % WIDE;
        }
        // The rest voxel by voxel: few, but in a hall
        long[] out = null;
        int from = 0;
        for (int step = 1; from < queued; step++) {
            int until = queued;
            for (; from < until; from++) {
                int at = queue[from];
                if ((dark[word(at)] >>> at % WIDE & 1) != 0) {
                    out = take(at, out);
                }
                for (int i = 0; step < steps && i < ONWARD.length; i++) {
                    int to = at + ONWARD[i];
                    if (inside(at, i) && ((air[word(to)] & ~reached[word(to)]) >>> to % WIDE & 1) != 0) {
                        reached[word(to)] |= 1 << to % WIDE;
                        enqueue(to);
                    }
                }
            }
        }
        return out;
    }

    /** The int of a voxel's bit; the bit is its x (Java's shifts take the low 5 bits of it). */
    private static int word(int at) {
        return at / WIDE * 3 + at % WIDE / 32;
    }

    private static boolean inside(int at, int onward) {
        return switch (onward) {
            case 0 -> at % WIDE > 0;
            case 1 -> at % WIDE < WIDE - 1;
            case 2 -> at / WIDE % WIDE > 0;
            case 3 -> at / WIDE % WIDE < WIDE - 1;
            default -> at / ROWS < WIDE - 1;
        };
    }

    private void enqueue(int at) {
        if (queued == queue.length) {
            queue = Arrays.copyOf(queue, 2 * queued);
        }
        queue[queued++] = at;
    }

    /** Puts a voxel into the answer when it is in or around the node. */
    private static long[] take(int at, long[] out) {
        int first = Node.SIZE - PAD;
        int x = at % WIDE - first;
        int z = at / WIDE % WIDE - first;
        int y = at / ROWS - first;
        if (x < 0 || y < 0 || z < 0 || x >= SPAN || y >= SPAN || z >= SPAN) {
            return out;
        }
        long[] rows = out != null ? out : new long[SPAN * SPAN];
        rows[z + SPAN * y] |= 1L << x;
        return rows;
    }

    // The nodes' air

    private Air air(VoxelRules rules, int level, int x, int y, int z) {
        if (y > Math.floorDiv(store.maxY - 1, Node.SIZE << level)) {
            return Air.SKY;
        }
        if (y < Math.floorDiv(store.minY, Node.SIZE << level)) {
            return Air.UNKNOWN;
        }
        long key = Node.key(level, x, y, z);
        Air known = airs.getAndMoveToLast(key);
        if (known == null) {
            known = read(rules, key);
            airs.putAndMoveToLast(key, known);
            if (airs.size() > AIR_KEPT) {
                airs.removeFirst();
            }
        }
        return known;
    }

    private Air read(VoxelRules rules, long key) {
        Node node = store.peek(key);
        if (node == null) {
            EncodedNode encoded = store.stored.encoded(key);
            if (encoded == null) {
                return Air.UNKNOWN;
            }
            if (encoded.blob() == null) {
                return Air.uniform(rules.classOf(encoded.uniformState(), encoded.uniformLight()), encoded.uniformLight());
            }
            node = new Node(Node.keyLevel(key), Node.keyX(key), Node.keyY(key), Node.keyZ(key));
            try {
                codec.decodeInto(encoded.blob(), node, state, light, biome);
            } catch (DataFormatException | RuntimeException e) {
                // Damaged: the mesher, which reads it too, has it looked at
                return Air.UNKNOWN;
            }
        }
        if (node.compact()) {
            return Air.uniform(rules.classOf(node.uniformState, node.uniformLight), node.uniformLight);
        }
        int[] air = new int[Node.SIZE * Node.SIZE];
        int[] dark = new int[Node.SIZE * Node.SIZE];
        int[] sunlit = new int[Node.SIZE * Node.SIZE];
        int skyRow = NodeSides.skyRow(node.level, node.y, store.maxY);
        int anyAir = 0;
        int anyDark = 0;
        for (int row = 0; row < air.length; row++) {
            boolean sky = row >> 5 >= skyRow;
            for (int x = 0; x < Node.SIZE; x++) {
                int i = row << 5 | x;
                int c = rules.classOf(node.state[i], node.light[i]);
                if (c == VoxelClass.AIR || c == VoxelClass.FILL || sky && c == VoxelClass.UNKNOWN) {
                    air[row] |= 1 << x;
                    dark[row] |= c == VoxelClass.FILL ? 1 << x : 0;
                    sunlit[row] |= c == VoxelClass.UNKNOWN || full(node.light[i]) ? 1 << x : 0;
                }
            }
            anyAir |= air[row];
            anyDark |= dark[row];
        }
        return anyAir == 0 ? Air.UNKNOWN : new Air(air, anyDark == 0 ? Air.NONE : dark, sunlit);
    }
}
