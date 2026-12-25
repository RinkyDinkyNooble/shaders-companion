package com.rinkynooble.shaderscompanion.client.lattice;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.client.game.ClientCalls;
import com.rinkynooble.shaderscompanion.client.gl.Gl;
import com.rinkynooble.shaderscompanion.client.gl.PixelTransfer;
import com.rinkynooble.shaderscompanion.client.gl.Program;
import com.rinkynooble.shaderscompanion.client.light.DoorLight;
import com.rinkynooble.shaderscompanion.client.material.BlockHeat;
import com.rinkynooble.shaderscompanion.client.pack.CompanionTexture;
import com.rinkynooble.shaderscompanion.client.pack.Feature;
import com.rinkynooble.shaderscompanion.client.pack.TextureDemand;
import com.rinkynooble.shaderscompanion.client.pack.TextureNames;
import com.rinkynooble.shaderscompanion.client.settings.Config;
import com.rinkynooble.shaderscompanion.client.world.RingWindow;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntSupplier;
import net.irisshaders.iris.shaderpack.materialmap.WorldRenderingSettings;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL44C;
import org.lwjgl.system.MemoryUtil;

/**
 * The lattice (API.md, "Lattice"): a copy of the blocks around the camera for shader packs, built from the client's
 * world rather than from what is drawn. Per block: its shape in 4 x 4 x 4 cells (from the block's outline shape, so
 * modded blocks keep their own shape), the light engine's block and sky light, the block's own light emission and a
 * few flags. Three 3D textures (cells, shapes and detail) cover a window of {@link #size} x {@link #HEIGHT} x
 * {@link #size} blocks around the camera; a block's texel is its position modulo the window, so the window follows the
 * camera without moving data, and each texel carries the parity of its window tile per axis, so a pack can tell a block
 * from the one a window away that last used the texel. Work is done per 16-block section, nearest the camera first,
 * within a time budget per frame: when a section enters the window, when a block in it changes, when its light changes
 * or its chunk loads or unloads; one section is read again each frame in turn and uploaded only if it changed, in case
 * a change went unnoticed. {@link LatticeReader} reads a section; what a block looks like is worked out once
 * ({@link BlockLooks}, {@link BlockColours}).
 */
public final class Lattice {
    static final int PROTOCOL = 1;
    static final int MAGIC = 4242;
    /** Window height in blocks; the width is the config's {@code latticeSize}. */
    public static final int HEIGHT = 128;
    private static final int SECTIONS_Y = HEIGHT / 16;
    /** Cell bit: the texel holds a block (API.md, "lattice_cells"). */
    private static final int VALID = 1 << 31;
    /** The blocks' colours, the cells' second channel (the info's texel 5). */
    private static final int COLOUR_MAGIC = 4245;
    private static final int COLOUR_PROTOCOL = 1;

    /** Whether the pack reads the lattice, and its openness field. */
    private static final TextureDemand demand = new TextureDemand();
    private static final TextureDemand fieldDemand = new TextureDemand();
    private static final Feature feature = new Feature("World-Space Ambient Occlusion (the lattice)", Config.LATTICE, demand, Lattice::unlink);
    /** The lattice's, its openness field's and its detail's magic, protocol, sizes and window corners (five texels). */
    private static final CompanionTexture INFO = new CompanionTexture(demand, GL30C.GL_RGBA32I, GL30C.GL_RGBA_INTEGER, GL11C.GL_INT, GL11C.GL_NEAREST);

    /** Something kept for the same window beside the lattice. */
    public interface Follower {
        /** The window starts over: another world, or another size. */
        void startedOver();

        /** A section's blocks or light changed in the textures. */
        void sectionChanged(int x, int y, int z);
    }

    /** One of the window's 3D textures. */
    private static final class Layer {
        /** The name a pack binds it by, null for none. */
        final String location;
        final int internalFormat;
        final int format;
        final int type;
        final int bytesPerTexel;
        /** 0 while there is no lattice. */
        int texture;

        Layer(String location, int internalFormat, int format, int type, int bytesPerTexel) {
            this.location = location;
            this.internalFormat = internalFormat;
            this.format = format;
            this.type = type;
            this.bytesPerTexel = bytesPerTexel;
        }
    }

    private static final Layer CELLS = new Layer("lattice_cells", GL30C.GL_RG32UI, GL30C.GL_RG_INTEGER, GL11C.GL_UNSIGNED_INT, 8);
    private static final Layer SHAPE = new Layer("lattice_shape", GL30C.GL_RG32UI, GL30C.GL_RG_INTEGER, GL11C.GL_UNSIGNED_INT, 8);
    private static final Layer DETAIL = new Layer("lattice_detail", GL30C.GL_R32UI, GL30C.GL_RED_INTEGER, GL11C.GL_UNSIGNED_INT, 4);
    /** The blocks' air flags and their heat ({@link BlockLooks}), for the mod's own fog and hot air. */
    private static final Layer AIR = new Layer(null, GL30C.GL_RG8UI, GL30C.GL_RG_INTEGER, GL11C.GL_UNSIGNED_BYTE, 2);
    private static final List<Layer> LAYERS = List.of(CELLS, SHAPE, DETAIL, AIR);

    /** What the lattice knows of the section in one of the window's slots. */
    private static final class Slot {
        /** Its blocks or light changed since it was read, or it isn't read to the end. */
        boolean dirty;
        long hash;
        /** A hash of the shapes and the flags that matter to the openness field. */
        long shapeHash;
        long colourHash;
        /** A block's colour was missing when it was read. */
        boolean colourless;
        /** It has a block with a fine detail ({@link LatticeDetail#fine}). */
        boolean fine;
        /** It has a block that heats the air. */
        boolean hot;
    }

    /** Window width in blocks. */
    private static int size;
    /** The sections the textures hold, and what is known of each; null before the first start. */
    private static RingWindow window;
    private static Slot[] slots;
    /** The level the window is in; null while there is no lattice. */
    private static ClientLevel level;
    private static final BlockDescriber describer = new BlockDescriber();
    private static final BlockLooks looks = new BlockLooks(describer);
    private static final BlockColours colours = new BlockColours();
    private static final OpenSky openSky = new OpenSky(looks);
    private static final LatticeReader reader = new LatticeReader(looks, colours, openSky);
    private static final List<Follower> followers = new ArrayList<>();
    private static int refreshCursor;
    /** Set when Minecraft's block models were baked again (the looks follow the models). */
    private static volatile boolean modelsChanged;
    private static boolean heatChanged;

    // The info texture as last written: the window's lowest corner, and the openness field's middle
    private static int infoX;
    private static int infoY;
    private static int infoZ;
    private static boolean infoField;
    private static int fieldCentreX;
    private static int fieldCentreY;
    private static int fieldCentreZ;

    // For the status line
    private static int readLastFrame;
    private static int uploadedLastFrame;
    private static long nanosLastFrame;
    private static double nanosPerSection;
    private static int waiting;
    private static int filled;
    // The fill after a start: wall time from the start, frames and processor time until every section is read
    private static long fillStart;
    private static int fillFrames;
    private static long fillNanos;

    private Lattice() {
    }

    /** Names the textures for shader packs (no GL work); the lattice is kept only while a pack reads one of them. */
    public static void name(TextureNames names) {
        names.flat("lattice_info", INFO);
        for (Layer layer : LAYERS) {
            if (layer.location != null) {
                names.volume(layer.location, demand.counting(() -> layer.texture));
            }
        }
        names.volume(LatticeDetail.DISTANCE, demand.counting(LatticeDetail::atlas));
        names.volume(LatticeField.OPEN_A, needing(fieldDemand.counting(LatticeField::openA)));
        names.volume(LatticeField.OPEN_B, needing(fieldDemand.counting(LatticeField::openB)));
    }

    /** A texture that is nothing without the lattice: a pack's asking for it keeps the lattice too. */
    public static IntSupplier needing(IntSupplier texture) {
        return demand.counting(texture);
    }

    /** At startup (render thread). */
    public static void allocate() {
        INFO.allocate(8, 1);
        DoorLight.listen(Lattice::markSection);
    }

    public static void follow(Follower follower) {
        followers.add(follower);
    }

    /** The uniforms of a shader that reads the lattice's textures, for the program in use: where the window is. */
    public static void uniforms(Program program) {
        program.set("u_LatticeMin", infoX, infoY, infoZ);
        program.set("u_LatticeSize", size, HEIGHT, size);
        program.set("u_Log2Width", Integer.numberOfTrailingZeros(size));
    }

    public static int cellsTexture() {
        return CELLS.texture;
    }

    public static int shapeTexture() {
        return SHAPE.texture;
    }

    /** The air flags and the blocks' heat (RG8UI, the window and addressing of the cells); 0 while there is no lattice. */
    public static int airTexture() {
        return AIR.texture;
    }

    /** Whether the window holds this section as the world has it now. */
    public static boolean holds(int x, int y, int z) {
        return upToDate(x, y, z) != null;
    }

    /** Whether the window holds this section and a block in it heats the air (as it was read last, though it may have changed since). */
    public static boolean hot(int x, int y, int z) {
        if (level == null) {
            return false;
        }
        int slot = window.find(x, y, z);
        return slot >= 0 && slots[slot].hot;
    }

    /** Whether the window holds this section as the world has it now, and it has no block with a fine detail. */
    static boolean holdsPlain(int x, int y, int z) {
        Slot slot = upToDate(x, y, z);
        return slot != null && !slot.fine;
    }

    /** The slot that holds this section as the world has it now, or null. */
    private static Slot upToDate(int x, int y, int z) {
        if (level == null) {
            return null;
        }
        int slot = window.find(x, y, z);
        return slot < 0 || slots[slot].dirty ? null : slots[slot];
    }

    /** The lattice is kept this frame (its info names the window). */
    public static boolean kept() {
        return feature.linked();
    }

    public static int width() {
        return size;
    }

    /** The window's lowest block while the lattice is {@link #kept}. */
    public static int minX() {
        return infoX;
    }

    public static int minY() {
        return infoY;
    }

    public static int minZ() {
        return infoZ;
    }

    /**
     * A stamp of the shapes in a section and its 26 neighbours (the openness field bakes the section again when it
     * changes), or {@link Long#MIN_VALUE} while the section itself is outside the window (a 64-block window doesn't
     * cover the whole field) or any of them inside the window isn't read yet. Neighbours outside the window count as
     * unchanging.
     */
    static long neighbourhoodStamp(int x, int y, int z, int cameraX, int cameraY, int cameraZ) {
        long stamp = 0x9E3779B97F4A7C15L;
        for (int dy = -1; dy <= 1; dy++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    long hash = 0;
                    if (window.reaches(x + dx - cameraX, y + dy - cameraY, z + dz - cameraZ)) {
                        Slot slot = upToDate(x + dx, y + dy, z + dz);
                        if (slot == null) {
                            return Long.MIN_VALUE;
                        }
                        hash = slot.shapeHash;
                    } else if ((dx | dy | dz) == 0) {
                        return Long.MIN_VALUE;
                    }
                    stamp = (stamp ^ hash) * 0x100000001B3L + 0x632BE59BD9B4E019L;
                }
            }
        }
        return stamp == Long.MIN_VALUE ? stamp + 1 : stamp;
    }

    /** A block changed (render thread): its section, and the sections it touches (their blocks' near-fine flags). */
    public static void markBlock(BlockPos blockPos) {
        int x = blockPos.getX();
        int y = blockPos.getY();
        int z = blockPos.getZ();
        for (int dy = (y & 15) == 0 ? -1 : 0; dy <= ((y & 15) == 15 ? 1 : 0); dy++) {
            for (int dz = (z & 15) == 0 ? -1 : 0; dz <= ((z & 15) == 15 ? 1 : 0); dz++) {
                for (int dx = (x & 15) == 0 ? -1 : 0; dx <= ((x & 15) == 15 ? 1 : 0); dx++) {
                    markSection((x >> 4) + dx, (y >> 4) + dy, (z >> 4) + dz);
                }
            }
        }
    }

    /**
     * A section's blocks or light changed (render thread). Only if the window holds it: its slot is another section's
     * otherwise, and a section is read anyway when it comes into the window.
     */
    public static void markSection(int x, int y, int z) {
        if (level == null) {
            return;
        }
        int slot = window.find(x, y, z);
        if (slot >= 0) {
            slots[slot].dirty = true;
        }
        openSky.forget(x, z);
    }

    /** A chunk loaded or unloaded: every section of its column that the window holds, above and below the world too (render thread). */
    public static void markChunk(int x, int z) {
        if (level == null) {
            return;
        }
        for (int i = 0; i < SECTIONS_Y; i++) {
            int slot = window.findInColumn(x, i, z);
            if (slot >= 0) {
                slots[slot].dirty = true;
            }
        }
        openSky.forget(x, z);
    }

    /** Every section the window holds is read again. */
    private static void markAll() {
        for (Slot slot : slots) {
            slot.dirty = true;
        }
    }

    /** Blocks heat the air otherwise than before ({@link BlockHeat}): their heat is taken again, the rest of what is known of them stays. */
    public static void heatChanged() {
        heatChanged = true;
    }

    /** Minecraft's block models were baked again (resource reload): every block state is worked out again. */
    public static void modelsChanged() {
        modelsChanged = true;
    }

    /** Called from the frame hook before the world is rendered. */
    public static void update(Camera camera) {
        feature.frame(() -> work(Minecraft.getInstance(), camera));
    }

    private static void work(Minecraft mc, Camera camera) {
        long start = System.nanoTime();
        Vec3 at = ClientCalls.position(camera);
        int blockX = Mth.floor(at.x);
        int blockY = Mth.floor(at.y);
        int blockZ = Mth.floor(at.z);
        int cameraX = blockX >> 4;
        int cameraY = blockY >> 4;
        int cameraZ = blockZ >> 4;
        try (PixelTransfer transfer = PixelTransfer.save3D()) {
            int wantedSize = Config.LATTICE_SIZE.get();
            boolean started = level != mc.level || wantedSize != size;
            if (started) {
                start(mc.level, wantedSize);
            }
            if (modelsChanged) {
                modelsChanged = false;
                looks.reset();
                colours.reset();
                markAll();
            }
            if (heatChanged) {
                heatChanged = false;
                if (looks.reheat(BlockHeat::of)) {
                    markAll();
                }
            }
            Object2IntMap<BlockState> ids = WorldRenderingSettings.INSTANCE.getBlockStateIds();
            if (ids != looks.classIds()) {
                // The classes follow the pack's options, the liquids' colours the fluid table made with the map
                boolean classes = looks.reclass(ids);
                if (colours.liquidsAgain() || classes) {
                    markAll();
                }
            }
            readSections(start, cameraX, cameraY, cameraZ);
            LatticeDetail.update();

            int minX = (cameraX - size / 32) * 16;
            int minY = (cameraY - SECTIONS_Y / 2) * 16;
            int minZ = (cameraZ - size / 32) * 16;
            boolean field = LatticeField.ready(fieldDemand.update());
            int centreX = LatticeField.centre(blockX);
            int centreY = LatticeField.centre(blockY);
            int centreZ = LatticeField.centre(blockZ);
            if (started || minX != infoX || minY != infoY || minZ != infoZ || field != infoField
                    || centreX != fieldCentreX || centreY != fieldCentreY || centreZ != fieldCentreZ) {
                infoField = field;
                fieldCentreX = centreX;
                fieldCentreY = centreY;
                fieldCentreZ = centreZ;
                writeInfo(MAGIC, minX, minY, minZ);
                feature.link();
            }
            if (field && !LatticeField.update(centreX, centreY, centreZ, cameraX, cameraY, cameraZ)) {
                // Its textures went with the error
                infoField = false;
                writeInfo(MAGIC, minX, minY, minZ);
            }
        }
        nanosLastFrame = System.nanoTime() - start;
        if (fillStart != 0) {
            fillFrames++;
            fillNanos += nanosLastFrame;
            if (filled == window.cells()) {
                ShadersCompanion.LOGGER.info("Shaders Companion: the lattice read its {} sections in {} ms over {} frames ({} ms of processor time, {} block looks, {})",
                        filled, (System.nanoTime() - fillStart) / 1000000, fillFrames, String.format("%.1f", fillNanos / 1.0e6), looks.count(), colours.describe());
                fillStart = 0;
            }
        }
    }

    /** Reads the sections that came into the window or changed, nearest the camera first, as far as the frame's time goes. */
    private static void readSections(long start, int cameraX, int cameraY, int cameraZ) {
        long budget = Config.LATTICE_BUDGET.get() * 1000L;
        looks.beginFrame(start + budget);
        if (colours.beginFrame(start + budget / 2, start + budget)) {
            for (Slot slot : slots) {
                slot.dirty |= slot.colourless;
            }
        }
        readLastFrame = 0;
        uploadedLastFrame = 0;
        waiting = 0;
        filled = 0;
        for (int i = 0; i < window.cells(); i++) {
            int x = cameraX + window.x(i);
            int y = cameraY + window.y(i);
            int z = cameraZ + window.z(i);
            if (upToDate(x, y, z) == null && System.nanoTime() - start <= budget) {
                read(x, y, z);
            }
            if (upToDate(x, y, z) == null) {
                waiting++;
            } else {
                filled++;
            }
        }
        // One section read again in turn, uploaded only if it changed
        if (System.nanoTime() - start <= budget) {
            refreshCursor = (refreshCursor + 1) % window.cells();
            read(cameraX + window.x(refreshCursor), cameraY + window.y(refreshCursor), cameraZ + window.z(refreshCursor));
        }
    }

    public static String status() {
        if (feature.off() != null) {
            return feature.off();
        }
        long bytes = 0;
        for (Layer layer : LAYERS) {
            bytes += (long) size * HEIGHT * size * layer.bytesPerTexel;
        }
        return String.format("%d x %d x %d blocks, %d of %d sections%s; read %d last frame (%.2f ms, %.0f us per section), %d uploaded; %d block looks; %d MB",
                size, HEIGHT, size, filled, window.cells(), waiting > 0 ? " (" + waiting + " waiting)" : "", readLastFrame, nanosLastFrame / 1.0e6,
                nanosPerSection / 1.0e3, uploadedLastFrame, looks.count(), bytes / (1024 * 1024))
                + "; " + LatticeDetail.status() + "; " + LatticeField.status();
    }

    /** A new world or window size: textures allocated and cleared (every texel unknown), every slot empty. */
    private static void start(ClientLevel world, int newSize) {
        if (newSize != size || CELLS.texture == 0) {
            size = newSize;
            window = new RingWindow(size / 16, SECTIONS_Y, size / 16);
            refreshCursor = 0;
            for (Layer layer : LAYERS) {
                allocate(layer);
            }
        }
        window.clear();
        slots = new Slot[window.cells()];
        for (int i = 0; i < slots.length; i++) {
            slots[i] = new Slot();
        }
        for (Layer layer : LAYERS) {
            clear(layer);
        }
        LatticeDetail.ensureLayers(1);
        LatticeField.reset();
        followers.forEach(Follower::startedOver);
        describer.start(world);
        if (LatticeDetail.full()) {
            // With the shapes of worlds before this one
            looks.reset();
        }
        openSky.clear();
        colours.count();
        level = world;
        fillStart = System.nanoTime();
        fillFrames = 0;
        fillNanos = 0;
    }

    /** Gives a layer its texture at the window's size (the caller restores the 3D binding). */
    private static void allocate(Layer layer) {
        if (layer.texture == 0) {
            layer.texture = GL11C.glGenTextures();
        }
        GL11C.glBindTexture(GL12C.GL_TEXTURE_3D, layer.texture);
        GL12C.glTexImage3D(GL12C.GL_TEXTURE_3D, 0, layer.internalFormat, size, HEIGHT, size, 0, layer.format, GL11C.GL_UNSIGNED_INT, (IntBuffer) null);
        GL11C.glTexParameteri(GL12C.GL_TEXTURE_3D, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_NEAREST);
        GL11C.glTexParameteri(GL12C.GL_TEXTURE_3D, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_NEAREST);
        GL11C.glTexParameteri(GL12C.GL_TEXTURE_3D, GL12C.GL_TEXTURE_MAX_LEVEL, 0);
    }

    /** Zeroes a layer: every texel unknown (the caller restores the 3D binding). */
    private static void clear(Layer layer) {
        if (Gl.hasClearTexImage()) {
            GL44C.glClearTexImage(layer.texture, 0, layer.format, GL11C.GL_UNSIGNED_INT, (IntBuffer) null);
            return;
        }
        IntBuffer zeros = MemoryUtil.memCallocInt(size * HEIGHT * 2);
        try {
            GL11C.glBindTexture(GL12C.GL_TEXTURE_3D, layer.texture);
            for (int z = 0; z < size; z++) {
                GL12C.glTexSubImage3D(GL12C.GL_TEXTURE_3D, 0, 0, 0, z, size, HEIGHT, 1, layer.format, GL11C.GL_UNSIGNED_INT, zeros);
            }
        } finally {
            MemoryUtil.memFree(zeros);
        }
    }

    /**
     * Marks the lattice unusable (the pack falls back) and deletes its textures, the openness field's and the detail
     * atlas, so a later start creates and fills them again.
     */
    private static void unlink() {
        level = null;
        describer.start(null);
        colours.forgetLevel();
        writeInfo(0, 0, 0, 0);
        for (Layer layer : LAYERS) {
            if (layer.texture != 0) {
                Gl.deleteTexture(layer.texture);
                layer.texture = 0;
            }
        }
        LatticeField.release();
        LatticeDetail.release();
    }

    /**
     * The info texture: magic, protocol and window size, then the window's lowest corner in blocks; then the openness
     * field's magic (0 while it isn't baked), protocol, width and reach in quarter blocks, then its lowest corner; then
     * the detail's magic, protocol and samples per block; then the block colours' magic and protocol.
     */
    private static void writeInfo(int magic, int minX, int minY, int minZ) {
        infoX = minX;
        infoY = minY;
        infoZ = minZ;
        try (PixelTransfer transfer = PixelTransfer.bind2D(INFO.glId())) {
            IntBuffer info = MemoryUtil.memAllocInt(24);
            try {
                info.put(magic).put(PROTOCOL).put(size).put(HEIGHT).put(minX).put(minY).put(minZ).put(0)
                        .put(magic != 0 && infoField ? LatticeField.MAGIC : 0).put(LatticeField.PROTOCOL).put(LatticeField.WIDTH).put((int) (LatticeField.REACH * 4))
                        .put(LatticeField.windowMin(fieldCentreX)).put(LatticeField.windowMin(fieldCentreY)).put(LatticeField.windowMin(fieldCentreZ)).put(0)
                        .put(magic != 0 && LatticeDetail.atlas() != 0 ? LatticeDetail.MAGIC : 0).put(LatticeDetail.PROTOCOL).put(LatticeDetail.RES).put(0)
                        .put(magic != 0 ? COLOUR_MAGIC : 0).put(COLOUR_PROTOCOL).put(0).put(0).flip();
                GL11C.glTexSubImage2D(GL11C.GL_TEXTURE_2D, 0, 0, 0, 6, 1, GL30C.GL_RGBA_INTEGER, GL11C.GL_INT, info);
            } finally {
                MemoryUtil.memFree(info);
            }
        }
    }

    /**
     * Reads a section into its slot, and uploads it if it is new there or its contents changed. One with more new shapes than
     * the frame has time for ({@link BlockLooks#unfinished}) is read again next frame; until it is done, the textures keep
     * what they hold of it, or have those blocks as their state looks elsewhere.
     */
    private static void read(int x, int y, int z) {
        long start = System.nanoTime();
        boolean here = window.find(x, y, z) >= 0;
        Slot slot = slots[window.take(x, y, z)];
        int width = size / 16;
        int parity = (Math.floorDiv(x, width) & 1) | (Math.floorDiv(y, SECTIONS_Y) & 1) << 1 | (Math.floorDiv(z, width) & 1) << 2;
        reader.read(level, x, y, z, VALID | parity << 28);
        slot.dirty = reader.unfinished();
        if (!slot.dirty || !here) {
            keep(x, y, z, slot, here);
        }
        readLastFrame++;
        long nanos = System.nanoTime() - start;
        nanosPerSection = nanosPerSection == 0 ? nanos : nanosPerSection * 0.95 + nanos * 0.05;
    }

    /** Takes over what was read of a section, {@code here} if its slot held it before. */
    private static void keep(int x, int y, int z, Slot slot, boolean here) {
        boolean wasFine = here && slot.fine;
        slot.colourless = reader.colourless();
        slot.fine = reader.fine();
        slot.hot = reader.hot();
        if (slot.fine != wasFine) {
            // The neighbours' blocks next to this section may have a fine detail beside them now, or no longer
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        if ((dx | dy | dz) != 0) {
                            markSection(x + dx, y + dy, z + dz);
                        }
                    }
                }
            }
        }
        long hash = reader.hash();
        long colourHash = reader.colourHash();
        slot.shapeHash = reader.shapeHash();
        boolean changed = !here || hash != slot.hash;
        if (changed || colourHash != slot.colourHash) {
            slot.hash = hash;
            slot.colourHash = colourHash;
            upload(CELLS, x, y, z, MemoryUtil.memAddress(reader.cells));
            upload(SHAPE, x, y, z, MemoryUtil.memAddress(reader.shapes));
            upload(DETAIL, x, y, z, MemoryUtil.memAddress(reader.details));
            upload(AIR, x, y, z, MemoryUtil.memAddress(reader.air));
            if (changed) {
                for (Follower follower : followers) {
                    follower.sectionChanged(x, y, z);
                }
            }
            uploadedLastFrame++;
        }
    }

    private static void upload(Layer layer, int x, int y, int z, long texels) {
        GL11C.glBindTexture(GL12C.GL_TEXTURE_3D, layer.texture);
        GL12C.nglTexSubImage3D(GL12C.GL_TEXTURE_3D, 0, RingWindow.place(x, size / 16) * 16, RingWindow.place(y, SECTIONS_Y) * 16, RingWindow.place(z, size / 16) * 16,
                16, 16, 16, layer.format, layer.type, texels);
    }
}
