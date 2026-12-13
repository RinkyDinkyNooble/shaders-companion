package com.rinkynooble.shaderscompanion.client;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.client.far.StateColors;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.Arrays;
import java.util.function.IntSupplier;
import net.irisshaders.iris.api.v0.IrisApi;
import net.irisshaders.iris.shaderpack.materialmap.WorldRenderingSettings;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.BiomeColors;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.lighting.LayerLightEventListener;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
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
 * a change went unnoticed. Shapes, emission and flags are worked out once per block state.
 */
public final class Lattice {
    static final int PROTOCOL = 1;
    static final int MAGIC = 4242;
    /** Window height in blocks; the width is the config's {@code latticeSize}. */
    static final int HEIGHT = 128;
    static final String CELLS = "lattice_cells";
    static final String SHAPE = "lattice_shape";
    static final String DETAIL = "lattice_detail";

    // Cell bits
    private static final int WATER = 1 << 12;
    private static final int LAVA = 1 << 13;
    private static final int SEE_THROUGH = 1 << 14;
    private static final int NO_COLLISION = 1 << 15;
    private static final int CLASS_SHIFT = 16;
    private static final int CLASS_BITS = 0x0FFF0000;
    private static final int STATE_BITS = 0x0FFFFF00;
    private static final int VALID = 1 << 31;
    /** Smallest overlap of a shape box with a cell, per axis, that fills the cell (so panes and carpets keep a cell). */
    private static final double CELL_OVERLAP = 1.0 / 64.0;
    /** The blocks' colours, the cells' second channel (the info's texel 5). */
    private static final int COLOUR_MAGIC = 4245;
    private static final int COLOUR_PROTOCOL = 1;
    private static final long NONE = Long.MIN_VALUE;

    // Air flags ({@link #airTexture}, for the fog's near field, FogNear): whether a block stops air along an axis (its shape
    // covers the whole block seen along it: walls, glass, panes, closed doors, slabs from above), whether no air is in it,
    // whether nothing that stops air lies between it and the sky, and whether its quarter-block shape is part of the block
    // (a way through it is as wide as that leaves open)
    static final int AIR_STOPS_X = 1;
    static final int AIR_STOPS_Y = 2;
    static final int AIR_STOPS_Z = 4;
    static final int AIR_NONE = 8;
    static final int AIR_UNDER_SKY = 16;
    static final int AIR_PARTIAL = 32;
    /** How far down from the rain's height the open sky is followed through leaves and plants, in blocks. */
    private static final int SKY_DESCENT = 48;
    private static final int COLUMNS = 16;
    private static final long COLUMN_NANOS = 10_000_000_000L;

    private static final TextureDemand demand = new TextureDemand(CompanionTexture.LATTICE);
    private static final TextureDemand fieldDemand = new TextureDemand(CompanionTexture.LATTICE_FIELD);
    private static int cellsTexture;
    private static int shapeTexture;
    private static int detailTexture;
    private static int airTexture;
    private static int size;
    private static int log2Size;
    private static int sectionsXZ;
    private static final int SECTIONS_Y = HEIGHT / 16;
    private static long[] slotSection;
    private static boolean[] slotDirty;
    private static long[] slotHash;
    /** Per slot: a hash of the shapes and the flags that matter to the openness field. */
    private static long[] slotShapeHash;
    private static long[] slotColourHash;
    /** Per slot: a block's colour was missing when the section was read. */
    private static boolean[] slotColourless;
    /** Per slot: whether the section has a block with a fine detail (LatticeDetail.fine). */
    private static boolean[] slotFine;
    /** Section offsets from the camera's section covering the window, nearest first (x, y, z per entry). */
    private static int[] offsets;
    private static int refreshCursor;
    private static ClientLevel level;
    private static boolean idle;
    private static boolean failed;
    /** Set when Minecraft's block models were baked again (the detail follows the models). */
    private static volatile boolean modelsChanged;
    /**
     * The pipeline's block state to id map the material classes were read from: Oculus builds a new one with every
     * pipeline (a pack loaded or reloaded, an option changed), and the classes in it change with the pack's options.
     */
    private static Object2IntMap<BlockState> classIds;
    private static int infoX = Integer.MIN_VALUE;
    private static int infoY;
    private static int infoZ;
    private static boolean infoField;
    private static int fieldCentreX;
    private static int fieldCentreY;
    private static int fieldCentreZ;

    // Per block state: shape cells, cell bits (emission and flags), detail (LatticeDetail), whether worked out
    private static long[] stateShape = new long[0];
    private static int[] stateBits = new int[0];
    private static int[] stateDetail = new int[0];
    private static byte[] stateAir = new byte[0];
    private static boolean[] stateKnown = new boolean[0];
    // Per block state: its colour (StateColors.blockColour), and whether that is worked out, for good or for a section's tints
    private static final byte COLOUR_UNKNOWN = 0;
    private static final byte COLOUR_KNOWN = 1;
    private static final byte COLOUR_TINTED = 2;
    private static int[] stateColour = new int[0];
    private static byte[] stateColourKind = new byte[0];
    private static int[] stateColourStamp = new int[0];
    /** The faces (StateColors.faces) and their tint kinds, seventh, of the states whose colour is the biome's. */
    private static final Int2ObjectOpenHashMap<int[]> tintedFaces = new Int2ObjectOpenHashMap<>();
    /** States seen when the frame had no time left for their colour. */
    private static final IntArrayList coloursWaiting = new IntArrayList();
    private static final int[] faces = new int[6];
    /** The section being read: its number, its biome's grass, foliage and water colours (once asked for), whether a block's colour is still missing. */
    private static int sectionStamp;
    private static int tintsStamp;
    private static final int[] tints = new int[3];
    private static final BlockPos.MutableBlockPos sectionMiddle = new BlockPos.MutableBlockPos();
    private static boolean sectionColourless;
    /** When this frame's time for the lattice is up. */
    private static long frameEnds;
    private static long colourNanos;
    private static long coloursKnown;

    private static IntBuffer cellsUpload;
    private static IntBuffer shapeUpload;
    private static IntBuffer detailUpload;
    private static ByteBuffer airUpload;
    /** Per chunk column (modulo {@link #COLUMNS}): the lowest height open to the sky of its 256 columns, and when it was read. */
    private static final int[][] openSky = new int[COLUMNS * COLUMNS][];
    private static final long[] openSkyChunk = new long[COLUMNS * COLUMNS];
    private static final long[] openSkyNanos = new long[COLUMNS * COLUMNS];
    private static final int[] columnSky = new int[256];
    /** A section and the blocks around it (18 x 18 x 18, x fastest): whether each has a fine detail, then near one. */
    private static final boolean[] fineAround = new boolean[18 * 18 * 18];
    private static final LevelChunkSection[] sectionsAround = new LevelChunkSection[27];
    /** Whether the section {@link #fill} read last has a block with a fine detail. */
    private static boolean sectionFine;
    private static final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

    // For the status line
    /** Why there is no lattice now; null while it is kept. */
    private static String off = "not started";
    private static int builtLastFrame;
    private static int uploadedLastFrame;
    private static long nanosLastFrame;
    private static double nanosPerSection;
    private static int waiting;
    private static int filled;
    private static long statesKnown;
    // The fill after a start: wall time from the start, frames and processor time until every section is read
    private static long fillStart;
    private static int fillFrames;
    private static long fillNanos;

    private Lattice() {
    }

    /**
     * The texture a shader pack binds for {@code shaderscompanion:<location>} as a 3D texture (Oculus binds a mod's
     * textures as 2D; {@code LatticeTextureMixin} asks here first), or null for the mod's other textures. Each bind
     * counts as a request, so the lattice is kept only while the pack reads it.
     */
    public static IntSupplier textureForPack(String location) {
        if (CELLS.equals(location)) {
            return () -> {
                CompanionTexture.countRequest(CompanionTexture.LATTICE);
                return cellsTexture;
            };
        }
        if (SHAPE.equals(location)) {
            return () -> {
                CompanionTexture.countRequest(CompanionTexture.LATTICE);
                return shapeTexture;
            };
        }
        if (DETAIL.equals(location)) {
            return () -> {
                CompanionTexture.countRequest(CompanionTexture.LATTICE);
                return detailTexture;
            };
        }
        if (LatticeDetail.DISTANCE.equals(location)) {
            return () -> {
                CompanionTexture.countRequest(CompanionTexture.LATTICE);
                return LatticeDetail.atlas();
            };
        }
        if (LatticeField.OPEN_A.equals(location)) {
            return () -> {
                CompanionTexture.countRequest(CompanionTexture.LATTICE_FIELD);
                CompanionTexture.countRequest(CompanionTexture.LATTICE);
                return LatticeField.openA();
            };
        }
        if (LatticeField.OPEN_B.equals(location)) {
            return () -> {
                CompanionTexture.countRequest(CompanionTexture.LATTICE_FIELD);
                CompanionTexture.countRequest(CompanionTexture.LATTICE);
                return LatticeField.openB();
            };
        }
        return null;
    }

    static int cellsTexture() {
        return cellsTexture;
    }

    static int shapeTexture() {
        return shapeTexture;
    }

    /** The air flags (R8UI, the window and addressing of the cells), for {@link FogNear}; 0 while there is no lattice. */
    static int airTexture() {
        return airTexture;
    }

    /** Whether the window holds this section as the world has it now. */
    static boolean holds(int x, int y, int z) {
        if (slotSection == null || level == null) {
            return false;
        }
        int slot = slot(x, y, z);
        return slotSection[slot] == SectionPos.asLong(x, y, z) && !slotDirty[slot];
    }

    /** The lattice is kept this frame (its info names the window). */
    static boolean kept() {
        return level != null && !idle && !failed && cellsTexture != 0 && infoX != Integer.MIN_VALUE;
    }

    static int width() {
        return size;
    }

    static int windowMinX() {
        return infoX;
    }

    static int windowMinY() {
        return infoY;
    }

    static int windowMinZ() {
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
                    int nx = x + dx;
                    int ny = y + dy;
                    int nz = z + dz;
                    long hash = 0;
                    if (Math.abs(2 * (nx - cameraX) + 1) <= sectionsXZ && Math.abs(2 * (ny - cameraY) + 1) <= SECTIONS_Y
                            && Math.abs(2 * (nz - cameraZ) + 1) <= sectionsXZ) {
                        int slot = slot(nx, ny, nz);
                        if (slotSection[slot] != SectionPos.asLong(nx, ny, nz) || slotDirty[slot]) {
                            return Long.MIN_VALUE;
                        }
                        hash = slotShapeHash[slot];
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

    /** A section's blocks or light changed (render thread). */
    public static void markSection(int x, int y, int z) {
        if (slotDirty != null) {
            slotDirty[slot(x, y, z)] = true;
            forgetOpenSky(x, z);
        }
    }

    private static void forgetOpenSky(int chunkX, int chunkZ) {
        openSkyNanos[Math.floorMod(chunkZ, COLUMNS) * COLUMNS + Math.floorMod(chunkX, COLUMNS)] = 0L;
    }

    /** A chunk loaded or unloaded: every section of its column (render thread). */
    public static void markChunk(int x, int z) {
        if (slotDirty == null) {
            return;
        }
        forgetOpenSky(x, z);
        for (int y = 0; y < SECTIONS_Y; y++) {
            slotDirty[slot(x, y, z)] = true;
        }
    }

    /** Minecraft's block models were baked again (resource reload): every block state is worked out again. */
    public static void modelsChanged() {
        modelsChanged = true;
    }

    /** Lets the world go (it is unloading); the next frame starts the window over. */
    public static void forgetWorld() {
        level = null;
    }

    /** Called from the frame hook before the world is rendered. */
    public static void update(Camera camera) {
        if (failed) {
            return;
        }
        try {
            updateUnguarded(Minecraft.getInstance(), camera);
        } catch (Throwable t) {
            failed = true;
            off = "stopped after an error: " + t;
            ShadersCompanion.LOGGER.error("Shaders Companion stopped building the lattice after an error", t);
        }
    }

    private static void updateUnguarded(Minecraft mc, Camera camera) {
        builtLastFrame = 0;
        uploadedLastFrame = 0;
        nanosLastFrame = 0;
        if (mc.level == null || !Config.ENABLED.get() || !Config.LATTICE.get() || !IrisApi.getInstance().isShaderPackInUse()) {
            demand.reset();
            unlink();
            off = mc.level == null ? "no world loaded" : !Config.ENABLED.get() || !Config.LATTICE.get() ? "turned off" : "no shader pack in use";
            return;
        }
        if (!demand.update()) {
            idle = true;
            off = "the shader pack doesn't read it";
            return;
        }
        long start = System.nanoTime();
        int blockX = Mth.floor(camera.getPosition().x);
        int blockY = Mth.floor(camera.getPosition().y);
        int blockZ = Mth.floor(camera.getPosition().z);
        int cameraX = blockX >> 4;
        int cameraY = blockY >> 4;
        int cameraZ = blockZ >> 4;
        try (PixelTransfer transfer = PixelTransfer.save3D()) {
            GL11C.glPixelStorei(GL12C.GL_UNPACK_IMAGE_HEIGHT, 0);
            GL11C.glPixelStorei(GL12C.GL_UNPACK_SKIP_IMAGES, 0);
            int wantedSize = Config.LATTICE_SIZE.get();
            if (level != mc.level || wantedSize != size) {
                start(mc.level, wantedSize);
            } else if (idle) {
                // Not kept while unread: read everything again
                Arrays.fill(slotDirty, true);
            }
            idle = false;
            if (modelsChanged) {
                modelsChanged = false;
                Arrays.fill(stateKnown, false);
                statesKnown = 0;
                Arrays.fill(stateColourKind, COLOUR_UNKNOWN);
                tintedFaces.clear();
                coloursWaiting.clear();
                coloursKnown = 0;
                LatticeDetail.reset();
                Arrays.fill(slotDirty, true);
            }
            Object2IntMap<BlockState> ids = WorldRenderingSettings.INSTANCE.getBlockStateIds();
            if (ids != classIds) {
                classIds = ids;
                reclass();
            }

            long budget = Config.LATTICE_BUDGET.get() * 1000L;
            frameEnds = start + budget;
            catchUpColours(start + budget / 2);
            waiting = 0;
            filled = 0;
            for (int i = 0; i < offsets.length; i += 3) {
                int x = cameraX + offsets[i];
                int y = cameraY + offsets[i + 1];
                int z = cameraZ + offsets[i + 2];
                int slot = slot(x, y, z);
                if (slotSection[slot] == SectionPos.asLong(x, y, z) && !slotDirty[slot]) {
                    filled++;
                    continue;
                }
                if (System.nanoTime() - start > budget) {
                    waiting++;
                    continue;
                }
                build(slot, x, y, z, false);
                filled++;
            }
            // One section read again in turn, uploaded only if it changed
            if (System.nanoTime() - start <= budget) {
                refreshCursor = (refreshCursor + 3) % offsets.length;
                int x = cameraX + offsets[refreshCursor];
                int y = cameraY + offsets[refreshCursor + 1];
                int z = cameraZ + offsets[refreshCursor + 2];
                build(slot(x, y, z), x, y, z, true);
            }
            LatticeDetail.update();
            int minX = (cameraX - sectionsXZ / 2) * 16;
            int minY = (cameraY - SECTIONS_Y / 2) * 16;
            int minZ = (cameraZ - sectionsXZ / 2) * 16;
            boolean field = fieldDemand.update() && LatticeField.available();
            int centreX = LatticeField.centre(blockX);
            int centreY = LatticeField.centre(blockY);
            int centreZ = LatticeField.centre(blockZ);
            if (minX != infoX || minY != infoY || minZ != infoZ || field != infoField
                    || centreX != fieldCentreX || centreY != fieldCentreY || centreZ != fieldCentreZ) {
                infoField = field;
                fieldCentreX = centreX;
                fieldCentreY = centreY;
                fieldCentreZ = centreZ;
                writeInfo(MAGIC, minX, minY, minZ);
            }
            if (field) {
                LatticeField.update(centreX, centreY, centreZ, cameraX, cameraY, cameraZ);
            }
        }
        nanosLastFrame = System.nanoTime() - start;
        int sections = offsets.length / 3;
        if (fillStart != 0) {
            fillFrames++;
            fillNanos += nanosLastFrame;
            if (filled == sections) {
                ShadersCompanion.LOGGER.info("Shaders Companion: the lattice read its {} sections in {} ms over {} frames ({} ms of processor time, {} block states, {} ms of it for the colours of {})",
                        sections, (System.nanoTime() - fillStart) / 1000000, fillFrames, String.format("%.1f", fillNanos / 1.0e6), statesKnown,
                        String.format("%.1f", colourNanos / 1.0e6), coloursKnown);
                fillStart = 0;
            }
        }
        off = null;
    }

    static String status() {
        if (off != null || level == null) {
            return off != null ? off : "no world loaded";
        }
        return String.format("%d x %d x %d blocks, %d of %d sections%s; built %d last frame (%.2f ms, %.0f us per section), %d uploaded; %d block states; %d MB",
                size, HEIGHT, size, filled, offsets.length / 3, waiting > 0 ? " (" + waiting + " waiting)" : "", builtLastFrame, nanosLastFrame / 1.0e6,
                nanosPerSection / 1.0e3, uploadedLastFrame, statesKnown, (long) size * HEIGHT * size * 20 / (1024 * 1024))
                + "; " + LatticeDetail.status() + (infoField ? "; " + LatticeField.status() : "");
    }

    private static int slot(int x, int y, int z) {
        return (Math.floorMod(y, SECTIONS_Y) * sectionsXZ + Math.floorMod(z, sectionsXZ)) * sectionsXZ + Math.floorMod(x, sectionsXZ);
    }

    /** A new world or window size: textures allocated and cleared (every texel unknown), every slot empty. */
    private static void start(ClientLevel world, int newSize) {
        level = world;
        if (newSize != size || cellsTexture == 0) {
            size = newSize;
            log2Size = Integer.numberOfTrailingZeros(size);
            sectionsXZ = size / 16;
            int slots = sectionsXZ * sectionsXZ * SECTIONS_Y;
            slotSection = new long[slots];
            slotDirty = new boolean[slots];
            slotHash = new long[slots];
            slotShapeHash = new long[slots];
            slotColourHash = new long[slots];
            slotColourless = new boolean[slots];
            slotFine = new boolean[slots];
            offsets = LatticeField.nearestFirst(sectionsXZ / 2, SECTIONS_Y / 2, sectionsXZ / 2);
            refreshCursor = 0;
            if (cellsTexture == 0) {
                cellsTexture = GL11C.glGenTextures();
                shapeTexture = GL11C.glGenTextures();
                detailTexture = GL11C.glGenTextures();
                airTexture = GL11C.glGenTextures();
            }
            allocate(cellsTexture, GL30C.GL_RG32UI, GL30C.GL_RG_INTEGER);
            allocate(shapeTexture, GL30C.GL_RG32UI, GL30C.GL_RG_INTEGER);
            allocate(detailTexture, GL30C.GL_R32UI, GL30C.GL_RED_INTEGER);
            allocate(airTexture, GL30C.GL_R8UI, GL30C.GL_RED_INTEGER);
            if (cellsUpload == null) {
                cellsUpload = MemoryUtil.memAllocInt(8192);
                shapeUpload = MemoryUtil.memAllocInt(8192);
                detailUpload = MemoryUtil.memAllocInt(4096);
                airUpload = MemoryUtil.memAlloc(4096);
            }
        }
        clear(cellsTexture, GL30C.GL_RG_INTEGER, 2);
        clear(shapeTexture, GL30C.GL_RG_INTEGER, 2);
        clear(detailTexture, GL30C.GL_RED_INTEGER, 1);
        clear(airTexture, GL30C.GL_RED_INTEGER, 1);
        LatticeDetail.ensureLayers(1);
        Arrays.fill(slotSection, NONE);
        Arrays.fill(slotDirty, false);
        Arrays.fill(slotHash, 0L);
        Arrays.fill(slotShapeHash, 0L);
        Arrays.fill(slotColourHash, 0L);
        Arrays.fill(slotColourless, false);
        Arrays.fill(slotFine, false);
        infoX = Integer.MIN_VALUE;
        LatticeField.reset();
        FogNear.reset();
        Arrays.fill(openSkyNanos, 0L);
        fillStart = System.nanoTime();
        fillFrames = 0;
        fillNanos = 0;
        colourNanos = 0;
    }

    private static void allocate(int texture, int internalFormat, int format) {
        GL11C.glBindTexture(GL12C.GL_TEXTURE_3D, texture);
        GL12C.glTexImage3D(GL12C.GL_TEXTURE_3D, 0, internalFormat, size, HEIGHT, size, 0, format, GL11C.GL_UNSIGNED_INT, (IntBuffer) null);
        GL11C.glTexParameteri(GL12C.GL_TEXTURE_3D, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_NEAREST);
        GL11C.glTexParameteri(GL12C.GL_TEXTURE_3D, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_NEAREST);
        GL11C.glTexParameteri(GL12C.GL_TEXTURE_3D, GL12C.GL_TEXTURE_MAX_LEVEL, 0);
    }

    /** Zeroes a whole texture: every texel unknown (the caller restores the 3D binding). */
    private static void clear(int texture, int format, int components) {
        if (Gl.hasClearTexImage()) {
            GL44C.glClearTexImage(texture, 0, format, GL11C.GL_UNSIGNED_INT, (IntBuffer) null);
            return;
        }
        try (PixelTransfer transfer = PixelTransfer.save3D()) {
            IntBuffer zeros = MemoryUtil.memCallocInt(size * HEIGHT * components);
            try {
                GL11C.glBindTexture(GL12C.GL_TEXTURE_3D, texture);
                for (int z = 0; z < size; z++) {
                    GL12C.glTexSubImage3D(GL12C.GL_TEXTURE_3D, 0, 0, 0, z, size, HEIGHT, 1, format, GL11C.GL_UNSIGNED_INT, zeros);
                }
            } finally {
                MemoryUtil.memFree(zeros);
            }
        }
    }

    /**
     * Marks the lattice unusable (the pack falls back) and deletes its textures, the openness field's and the detail
     * atlas, so a later start creates and fills them again.
     */
    private static void unlink() {
        if (level != null) {
            level = null;
            writeInfo(0, 0, 0, 0);
        }
        if (cellsTexture != 0) {
            Gl.deleteTexture(cellsTexture);
            Gl.deleteTexture(shapeTexture);
            Gl.deleteTexture(detailTexture);
            Gl.deleteTexture(airTexture);
            cellsTexture = 0;
            shapeTexture = 0;
            detailTexture = 0;
            airTexture = 0;
            LatticeField.release();
            LatticeDetail.release();
        }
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
        try (PixelTransfer transfer = PixelTransfer.bind2D(CubeTextures.LATTICE_INFO.glId())) {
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
     * Reads a section into its slot and uploads it. A refresh uploads only when the slot already holds this section
     * and its contents changed.
     */
    private static void build(int slot, int sectionX, int sectionY, int sectionZ, boolean refresh) {
        long start = System.nanoTime();
        long key = SectionPos.asLong(sectionX, sectionY, sectionZ);
        boolean sameSection = slotSection[slot] == key;
        boolean wasFine = sameSection && slotFine[slot];
        slotSection[slot] = key;
        slotDirty[slot] = false;
        int parity = ((sectionX * 16 >> log2Size) & 1) | ((sectionY * 16 >> 7) & 1) << 1 | ((sectionZ * 16 >> log2Size) & 1) << 2;
        int tag = VALID | parity << 28;
        sectionFine = false;
        sectionColourless = false;
        sectionStamp++;
        sectionMiddle.set(sectionX * 16 + 8, sectionY * 16 + 8, sectionZ * 16 + 8);
        fill(sectionX, sectionY, sectionZ, tag);
        slotColourless[slot] = sectionColourless;
        slotFine[slot] = sectionFine;
        if (sectionFine != wasFine) {
            // The neighbours' blocks next to this section may have a fine detail beside them now, or no longer
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        if ((dx | dy | dz) != 0) {
                            markSection(sectionX + dx, sectionY + dy, sectionZ + dz);
                        }
                    }
                }
            }
        }
        long hash = hash();
        long colourHash = colourHash();
        slotShapeHash[slot] = shapeHash();
        boolean changed = !(refresh || sameSection) || hash != slotHash[slot];
        if (changed || colourHash != slotColourHash[slot]) {
            slotHash[slot] = hash;
            slotColourHash[slot] = colourHash;
            int x0 = Math.floorMod(sectionX, sectionsXZ) * 16;
            int y0 = Math.floorMod(sectionY, SECTIONS_Y) * 16;
            int z0 = Math.floorMod(sectionZ, sectionsXZ) * 16;
            GL11C.glBindTexture(GL12C.GL_TEXTURE_3D, cellsTexture);
            GL12C.glTexSubImage3D(GL12C.GL_TEXTURE_3D, 0, x0, y0, z0, 16, 16, 16, GL30C.GL_RG_INTEGER, GL11C.GL_UNSIGNED_INT, cellsUpload);
            GL11C.glBindTexture(GL12C.GL_TEXTURE_3D, shapeTexture);
            GL12C.glTexSubImage3D(GL12C.GL_TEXTURE_3D, 0, x0, y0, z0, 16, 16, 16, GL30C.GL_RG_INTEGER, GL11C.GL_UNSIGNED_INT, shapeUpload);
            GL11C.glBindTexture(GL12C.GL_TEXTURE_3D, detailTexture);
            GL12C.glTexSubImage3D(GL12C.GL_TEXTURE_3D, 0, x0, y0, z0, 16, 16, 16, GL30C.GL_RED_INTEGER, GL11C.GL_UNSIGNED_INT, detailUpload);
            GL11C.glBindTexture(GL12C.GL_TEXTURE_3D, airTexture);
            GL12C.glTexSubImage3D(GL12C.GL_TEXTURE_3D, 0, x0, y0, z0, 16, 16, 16, GL30C.GL_RED_INTEGER, GL11C.GL_UNSIGNED_BYTE, airUpload);
            if (changed) {
                FogNear.sectionChanged(sectionX, sectionY, sectionZ);
            }
            uploadedLastFrame++;
        }
        builtLastFrame++;
        long nanos = System.nanoTime() - start;
        nanosPerSection = nanosPerSection == 0 ? nanos : nanosPerSection * 0.95 + nanos * 0.05;
    }

    /** Fills the upload buffers with a section, x fastest, then y, then z (the texture's layout). */
    private static void fill(int sectionX, int sectionY, int sectionZ, int tag) {
        cellsUpload.clear();
        shapeUpload.clear();
        detailUpload.clear();
        airUpload.clear();
        LevelChunk chunk = level.getChunkSource().getChunk(sectionX, sectionZ, false);
        int index = level.getSectionIndexFromSectionY(sectionY);
        if (chunk == null || index < 0) {
            // Not loaded, or below the world: unknown
            for (int i = 0; i < 4096; i++) {
                cellsUpload.put(2 * i, 0);
                cellsUpload.put(2 * i + 1, 0);
                shapeUpload.put(2 * i, 0);
                shapeUpload.put(2 * i + 1, 0);
                detailUpload.put(i, 0);
                airUpload.put(i, (byte) 0);
            }
            return;
        }
        if (index >= level.getSectionsCount()) {
            // Above the world: open air
            int air = tag | (level.dimensionType().hasSkyLight() ? 15 << 4 : 0);
            for (int i = 0; i < 4096; i++) {
                cellsUpload.put(2 * i, air);
                cellsUpload.put(2 * i + 1, 0);
                shapeUpload.put(2 * i, 0);
                shapeUpload.put(2 * i + 1, 0);
                detailUpload.put(i, tag);
                airUpload.put(i, (byte) AIR_UNDER_SKY);
            }
            return;
        }
        LevelChunkSection section = chunk.getSection(index);
        SectionPos sectionPos = SectionPos.of(sectionX, sectionY, sectionZ);
        LayerLightEventListener blockListener = level.getLightEngine().getLayerListener(LightLayer.BLOCK);
        LayerLightEventListener skyListener = level.getLightEngine().getLayerListener(LightLayer.SKY);
        DataLayer blockLight = blockListener.getDataLayerData(sectionPos);
        DataLayer skyLight = skyListener.getDataLayerData(sectionPos);
        if (skyLight == null) {
            // No sky light data stored here: every column holds the light it gets from above
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    columnSky[x + 16 * z] = skyListener.getLightValue(pos.set(sectionX * 16 + x, sectionY * 16 + 15, sectionZ * 16 + z));
                }
            }
        }
        // Closed doors keep light out (DoorLight): the light engine's data still holds what came through them
        boolean doors = DoorLight.hasSection(SectionPos.asLong(sectionX, sectionY, sectionZ));
        boolean onlyAir = section.hasOnlyAir();
        int[] skyHeights = openSky(chunk, sectionX, sectionZ);
        BlockState lastState = null;
        int lastId = -1;
        int lastColour = 0;
        int i = 0;
        for (int z = 0; z < 16; z++) {
            for (int y = 0; y < 16; y++) {
                for (int x = 0; x < 16; x++, i++) {
                    long shape = 0;
                    int bits = 0;
                    int detail = LatticeDetail.NONE;
                    int colour = 0;
                    int air = sectionY * 16 + y >= skyHeights[x + 16 * z] ? AIR_UNDER_SKY : 0;
                    if (!onlyAir) {
                        BlockState state = section.getBlockState(x, y, z);
                        if (state != lastState) {
                            lastState = state;
                            lastId = stateId(state, sectionX * 16 + x, sectionY * 16 + y, sectionZ * 16 + z);
                            lastColour = state.isAir() ? 0 : colourOf(lastId);
                        }
                        shape = stateShape[lastId];
                        bits = stateBits[lastId];
                        detail = stateDetail[lastId];
                        colour = lastColour;
                        air |= stateAir[lastId];
                    }
                    int block = blockLight == null ? 0 : blockLight.get(x, y, z);
                    int sky = skyLight == null ? columnSky[x + 16 * z] : skyLight.get(x, y, z);
                    if (doors) {
                        long at = BlockPos.asLong(sectionX * 16 + x, sectionY * 16 + y, sectionZ * 16 + z);
                        block = DoorLight.light(LightLayer.BLOCK, at, block);
                        sky = DoorLight.light(LightLayer.SKY, at, sky);
                    }
                    int light = block | sky << 4;
                    cellsUpload.put(2 * i, tag | light | bits);
                    cellsUpload.put(2 * i + 1, colour);
                    shapeUpload.put(2 * i, (int) shape);
                    shapeUpload.put(2 * i + 1, (int) (shape >>> 32));
                    detailUpload.put(i, tag | detail);
                    airUpload.put(i, (byte) air);
                }
            }
        }
        if (!onlyAir) {
            markNearFine(sectionX, sectionY, sectionZ);
        }
    }

    /**
     * The lowest height open to the sky of a chunk's 256 columns (x + 16 z): the rain's height (glass stops rain), followed
     * down through leaves, plants and whatever else lets air through from above, so a forest's floor counts as outside.
     * Kept a few seconds per chunk column, since its sections are read one by one.
     */
    private static int[] openSky(LevelChunk chunk, int chunkX, int chunkZ) {
        int slot = Math.floorMod(chunkZ, COLUMNS) * COLUMNS + Math.floorMod(chunkX, COLUMNS);
        long key = SectionPos.asLong(chunkX, 0, chunkZ);
        long now = System.nanoTime();
        if (openSky[slot] != null && openSkyChunk[slot] == key && openSkyNanos[slot] != 0L && now - openSkyNanos[slot] < COLUMN_NANOS) {
            return openSky[slot];
        }
        int[] heights = openSky[slot] == null ? openSky[slot] = new int[256] : openSky[slot];
        openSkyChunk[slot] = key;
        openSkyNanos[slot] = now;
        if (level.dimensionType().hasCeiling()) {
            // A closed dimension has no outside
            Arrays.fill(heights, Integer.MAX_VALUE);
            return heights;
        }
        Heightmap rain = chunk.getOrCreateHeightmapUnprimed(Heightmap.Types.MOTION_BLOCKING);
        int bottom = level.getMinBuildHeight();
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                int top = rain.getFirstAvailable(x, z);
                int y = top;
                while (y > bottom && top - y < SKY_DESCENT) {
                    BlockState state = chunk.getBlockState(at.set(chunkX * 16 + x, y - 1, chunkZ * 16 + z));
                    if (!state.isAir()) {
                        // (stateId first: it may replace the array)
                        int id = stateId(state, at.getX(), y - 1, at.getZ());
                        if (!state.getFluidState().isEmpty() || (stateAir[id] & AIR_STOPS_Y) != 0) {
                            break;
                        }
                    }
                    y--;
                }
                // Nothing solid that far down: the rain's height as it is
                heights[x + 16 * z] = top - y >= SKY_DESCENT ? top : y;
            }
        }
        return heights;
    }

    /** The air flags of a block state from its shape's cells: what it stops, whether any air is in it. */
    private static byte airOf(BlockState state, long shape, boolean collides) {
        if (!state.getFluidState().isEmpty() && shape == 0L) {
            return (byte) (AIR_STOPS_X | AIR_STOPS_Y | AIR_STOPS_Z | AIR_NONE);
        }
        if (shape == 0L || !collides && !DoorLight.isDoor(state) || state.is(BlockTags.LEAVES)) {
            return 0;
        }
        int flags = shape == -1L ? AIR_NONE : AIR_PARTIAL;
        // Seen along y: the four layers of 16 cells over each other; along x and z: each row of 4 cells in x (or z) has one filled
        long down = shape | shape >>> 16 | shape >>> 32 | shape >>> 48;
        if ((down & 0xFFFFL) == 0xFFFFL) {
            flags |= AIR_STOPS_Y;
        }
        long alongX = (shape | shape >>> 1 | shape >>> 2 | shape >>> 3) & 0x1111111111111111L;
        if (alongX == 0x1111111111111111L) {
            flags |= AIR_STOPS_X;
        }
        long alongZ = (shape | shape >>> 4 | shape >>> 8 | shape >>> 12) & 0x000F000F000F000FL;
        if (alongZ == 0x000F000F000F000FL) {
            flags |= AIR_STOPS_Z;
        }
        return (byte) flags;
    }

    /**
     * Sets {@link LatticeDetail#NEAR_FINE} on the section's blocks that have a fine detail in or next to them, reading the
     * blocks around the section from the world (unloaded ones count as not fine), except in neighbours the lattice holds
     * as they are without a fine detail.
     */
    private static void markNearFine(int sectionX, int sectionY, int sectionZ) {
        boolean any = false;
        for (int z = 0; z < 16; z++) {
            for (int y = 0; y < 16; y++) {
                for (int x = 0; x < 16; x++) {
                    boolean fine = LatticeDetail.fine(detailUpload.get((z * 16 + y) * 16 + x));
                    fineAround[((z + 1) * 18 + y + 1) * 18 + x + 1] = fine;
                    any |= fine;
                }
            }
        }
        sectionFine = any;
        for (int dy = -1; dy <= 1; dy++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    int nx = sectionX + dx;
                    int ny = sectionY + dy;
                    int nz = sectionZ + dz;
                    int neighbour = slot(nx, ny, nz);
                    boolean knownPlain = (dx | dy | dz) != 0 && slotSection[neighbour] == SectionPos.asLong(nx, ny, nz)
                            && !slotDirty[neighbour] && !slotFine[neighbour];
                    LevelChunk chunk = knownPlain ? null : level.getChunkSource().getChunk(nx, nz, false);
                    int index = level.getSectionIndexFromSectionY(ny);
                    sectionsAround[(dy + 1) * 9 + (dz + 1) * 3 + dx + 1] = chunk == null || index < 0 || index >= level.getSectionsCount()
                            ? null : chunk.getSection(index);
                }
            }
        }
        for (int z = -1; z <= 16; z++) {
            for (int y = -1; y <= 16; y++) {
                boolean edge = z < 0 || z > 15 || y < 0 || y > 15;
                for (int x = -1; x <= 16; x += edge ? 1 : 17) {
                    LevelChunkSection section = sectionsAround[((y >> 4) + 1) * 9 + ((z >> 4) + 1) * 3 + (x >> 4) + 1];
                    boolean fine = false;
                    if (section != null && !section.hasOnlyAir()) {
                        BlockState state = section.getBlockState(x & 15, y & 15, z & 15);
                        fine = !state.isAir() && LatticeDetail.fine(stateDetail[stateId(state, sectionX * 16 + x, sectionY * 16 + y, sectionZ * 16 + z)]);
                    }
                    fineAround[((z + 1) * 18 + y + 1) * 18 + x + 1] = fine;
                    any |= fine;
                }
            }
        }
        if (!any) {
            return;
        }
        // Grown by one block along each axis in turn
        for (int axis = 0; axis < 3; axis++) {
            int step = axis == 0 ? 1 : axis == 1 ? 18 : 18 * 18;
            boolean[] from = fineAround.clone();
            for (int i = 0; i < from.length; i++) {
                int c = axis == 0 ? i % 18 : axis == 1 ? i / 18 % 18 : i / (18 * 18);
                fineAround[i] = from[i] || (c > 0 && from[i - step]) || (c < 17 && from[i + step]);
            }
        }
        for (int z = 0; z < 16; z++) {
            for (int y = 0; y < 16; y++) {
                for (int x = 0; x < 16; x++) {
                    if (fineAround[((z + 1) * 18 + y + 1) * 18 + x + 1]) {
                        int i = (z * 16 + y) * 16 + x;
                        detailUpload.put(i, detailUpload.get(i) | LatticeDetail.NEAR_FINE);
                    }
                }
            }
        }
    }

    private static long hash() {
        long h = 0x9E3779B97F4A7C15L;
        for (int i = 0; i < 4096; i++) {
            h = (h ^ cellsUpload.get(2 * i)) * 0x100000001B3L;
        }
        for (int i = 0; i < 8192; i++) {
            h = (h ^ shapeUpload.get(i)) * 0x100000001B3L;
        }
        for (int i = 0; i < 4096; i++) {
            h = (h ^ detailUpload.get(i)) * 0x100000001B3L;
            h = (h ^ airUpload.get(i)) * 0x100000001B3L;
        }
        return h;
    }

    /** The blocks' colours, apart: they come late and change nothing for the fog's near field. */
    private static long colourHash() {
        long h = 0x9E3779B97F4A7C15L;
        for (int i = 0; i < 4096; i++) {
            h = (h ^ cellsUpload.get(2 * i + 1)) * 0x100000001B3L;
        }
        return h;
    }

    /** Shapes and the plant and see-through flags: what the openness field reads. */
    private static long shapeHash() {
        long h = 0xC2B2AE3D27D4EB4FL;
        for (int i = 0; i < 4096; i++) {
            h = (h ^ (cellsUpload.get(2 * i) & (SEE_THROUGH | NO_COLLISION))) * 0x100000001B3L;
            h = (h ^ shapeUpload.get(2 * i)) * 0x100000001B3L;
            h = (h ^ shapeUpload.get(2 * i + 1)) * 0x100000001B3L;
        }
        return h;
    }

    /** The block state's id, its shape and bits worked out the first time it is seen. */
    private static int stateId(BlockState state, int x, int y, int z) {
        int id = Block.BLOCK_STATE_REGISTRY.getId(state);
        if (id < 0) {
            id = 0;
        }
        if (id >= stateKnown.length) {
            int length = Math.max(id + 1, Math.max(Block.BLOCK_STATE_REGISTRY.size(), stateKnown.length * 2));
            stateShape = Arrays.copyOf(stateShape, length);
            stateBits = Arrays.copyOf(stateBits, length);
            stateDetail = Arrays.copyOf(stateDetail, length);
            stateAir = Arrays.copyOf(stateAir, length);
            stateKnown = Arrays.copyOf(stateKnown, length);
            stateColour = Arrays.copyOf(stateColour, length);
            stateColourKind = Arrays.copyOf(stateColourKind, length);
            stateColourStamp = Arrays.copyOf(stateColourStamp, length);
        }
        if (!stateKnown[id]) {
            stateKnown[id] = true;
            statesKnown++;
            describe(id, state, pos.set(x, y, z));
            if (stateColourKind[id] == COLOUR_UNKNOWN && !state.isAir()) {
                if (System.nanoTime() < frameEnds) {
                    workOutColour(id, state);
                } else {
                    coloursWaiting.add(id);
                }
            }
        }
        return id;
    }

    /** A known state's colour in the section being read, 0 while it isn't worked out. */
    private static int colourOf(int id) {
        byte kind = stateColourKind[id];
        if (kind == COLOUR_UNKNOWN) {
            sectionColourless = true;
            return 0;
        }
        if (kind == COLOUR_TINTED && stateColourStamp[id] != sectionStamp) {
            if (tintsStamp != sectionStamp) {
                tintsStamp = sectionStamp;
                tints[0] = level.getBlockTint(sectionMiddle, BiomeColors.GRASS_COLOR_RESOLVER);
                tints[1] = level.getBlockTint(sectionMiddle, BiomeColors.FOLIAGE_COLOR_RESOLVER);
                tints[2] = level.getBlockTint(sectionMiddle, BiomeColors.WATER_COLOR_RESOLVER);
            }
            int[] known = tintedFaces.get(id);
            stateColour[id] = StateColors.blockColour(known, known[6], tints);
            stateColourStamp[id] = sectionStamp;
        }
        return stateColour[id];
    }

    private static void workOutColour(int id, BlockState state) {
        if (state.is(Blocks.BARRIER)) {
            // Nobody sees it, and its particle sprite is the item's red sign
            stateColour[id] = 0;
            stateColourKind[id] = COLOUR_KNOWN;
            return;
        }
        long start = System.nanoTime();
        int kinds = 0;
        try {
            kinds = StateColors.faces(Minecraft.getInstance(), state, faces, 0);
        } catch (RuntimeException e) {
            // A model or tint provider that needs more than is at hand: grey
            Arrays.fill(faces, state.canOcclude() ? 0xFF808080 : 0x55808080);
        }
        if (kinds == 0) {
            stateColour[id] = StateColors.blockColour(faces, 0, tints);
            stateColourKind[id] = COLOUR_KNOWN;
        } else {
            int[] known = Arrays.copyOf(faces, 7);
            known[6] = kinds;
            tintedFaces.put(id, known);
            stateColourStamp[id] = 0;
            stateColourKind[id] = COLOUR_TINTED;
        }
        coloursKnown++;
        colourNanos += System.nanoTime() - start;
    }

    /** The colours an earlier frame had no time for; with the last of them, the sections that miss one are read again. */
    private static void catchUpColours(long until) {
        if (coloursWaiting.isEmpty()) {
            return;
        }
        do {
            int id = coloursWaiting.popInt();
            BlockState state = Block.BLOCK_STATE_REGISTRY.byId(id);
            if (state != null && stateColourKind[id] == COLOUR_UNKNOWN) {
                workOutColour(id, state);
            }
        } while (!coloursWaiting.isEmpty() && System.nanoTime() < until);
        if (coloursWaiting.isEmpty()) {
            for (int slot = 0; slot < slotColourless.length; slot++) {
                slotDirty[slot] |= slotColourless[slot];
            }
        }
    }

    private static void describe(int id, BlockState state, BlockPos blockPos) {
        long shape;
        boolean collides;
        int detail;
        try {
            shape = cells(state.getShape(level, blockPos, CollisionContext.empty()));
            collides = !state.getCollisionShape(level, blockPos, CollisionContext.empty()).isEmpty();
            detail = LatticeDetail.describe(state, level, blockPos, collides);
        } catch (RuntimeException e) {
            // A modded block that needs more of the world than is at hand: a full block if it hides its neighbours
            shape = state.canOcclude() ? -1L : 0L;
            collides = shape != 0;
            detail = shape != 0 ? LatticeDetail.FULL | LatticeDetail.FIELD_EXACT : LatticeDetail.NONE;
        }
        int emission;
        try {
            emission = Mth.clamp(state.getLightEmission(level, blockPos), 0, 15);
        } catch (RuntimeException e) {
            emission = Mth.clamp(state.getLightEmission(), 0, 15);
        }
        FluidState fluid = state.getFluidState();
        int bits = emission << 8;
        if (fluid.is(FluidTags.WATER)) {
            bits |= WATER;
        } else if (fluid.is(FluidTags.LAVA)) {
            bits |= LAVA;
        }
        // Doors and trapdoors hide nothing by Minecraft's rules, but one can't see through them (glass ones aside)
        if (shape != 0 && !state.canOcclude() && !DoorLight.isDoor(state)) {
            bits |= SEE_THROUGH;
        }
        if (shape != 0 && !collides) {
            bits |= NO_COLLISION;
        }
        bits |= Materials.classOf(classIds, state) << CLASS_SHIFT;
        stateShape[id] = shape;
        stateBits[id] = bits & STATE_BITS;
        stateDetail[id] = detail;
        stateAir[id] = airOf(state, shape, collides);
    }

    /** The pipeline's id map changed: every known block state takes its class from the new one, every section is read again. */
    private static void reclass() {
        boolean changed = false;
        for (int id = 0; id < stateKnown.length; id++) {
            if (!stateKnown[id]) {
                continue;
            }
            BlockState state = Block.BLOCK_STATE_REGISTRY.byId(id);
            int bits = (stateBits[id] & ~CLASS_BITS) | (state == null ? 0 : Materials.classOf(classIds, state) << CLASS_SHIFT);
            changed |= bits != stateBits[id];
            stateBits[id] = bits;
            if (state != null && state.getBlock() instanceof LiquidBlock && stateColourKind[id] != COLOUR_UNKNOWN) {
                // The fluid table was made again: a modded liquid's colour may differ
                int before = stateColour[id];
                workOutColour(id, state);
                changed |= stateColourKind[id] == COLOUR_KNOWN && stateColour[id] != before;
            }
        }
        if (changed) {
            Arrays.fill(slotDirty, true);
        }
    }

    /** A shape as 4 x 4 x 4 cells: bit x + 4 z + 16 y for the cell at (x, y, z), each cell a quarter block. */
    static long cells(VoxelShape shape) {
        if (shape.isEmpty()) {
            return 0L;
        }
        long[] cells = {0L};
        shape.forAllBoxes((minX, minY, minZ, maxX, maxY, maxZ) -> {
            for (int y = 0; y < 4; y++) {
                if (!overlaps(minY, maxY, y)) {
                    continue;
                }
                for (int z = 0; z < 4; z++) {
                    if (!overlaps(minZ, maxZ, z)) {
                        continue;
                    }
                    for (int x = 0; x < 4; x++) {
                        if (overlaps(minX, maxX, x)) {
                            cells[0] |= 1L << (x + 4 * z + 16 * y);
                        }
                    }
                }
            }
        });
        return cells[0];
    }

    private static boolean overlaps(double min, double max, int cell) {
        return Math.min(max, (cell + 1) * 0.25) - Math.max(min, cell * 0.25) > CELL_OVERLAP;
    }
}
