package com.rinkynooble.shaderscompanion.client.world;

import com.rinkynooble.shaderscompanion.client.game.ClientCalls;
import com.rinkynooble.shaderscompanion.client.gl.Gl;
import com.rinkynooble.shaderscompanion.client.gl.PixelTransfer;
import com.rinkynooble.shaderscompanion.client.pack.CompanionTexture;
import com.rinkynooble.shaderscompanion.client.pack.Feature;
import com.rinkynooble.shaderscompanion.client.pack.TextureDemand;
import com.rinkynooble.shaderscompanion.client.pack.TextureNames;
import java.nio.FloatBuffer;
import java.util.Arrays;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.system.MemoryUtil;

/**
 * Where rain falls to, for shader packs (API.md, "Rain cover"): Minecraft's {@code MOTION_BLOCKING} heightmap, the one
 * the game stops rain and its splashes at (glass and other see-through blocks included), for a {@link #SIZE} x
 * {@link #SIZE} block window around the camera. A column's texel is its block coordinates modulo SIZE, so the window
 * follows the camera without moving data; each texel carries a tag of its column's SIZE-block tile, so a pack can tell
 * a column from the one SIZE blocks away that last used the texel. Chunks entering the window are read at once, and
 * every chunk again in turn (the whole window every {@link #CHUNKS} frames) for blocks placed or broken; a chunk is
 * uploaded only when it changed.
 */
public final class RainCover {
    /** Window size in blocks. */
    static final int SIZE = 512;
    static final int PROTOCOL = 1;
    /** A texel whose column isn't loaded. */
    static final float UNKNOWN = -1.0F;
    /** Added to heights so they are positive: heights from -2048 to 2047 fit the 12 bits. */
    private static final int HEIGHT_OFFSET = 2048;
    private static final int CHUNKS = SIZE / 16;
    /** Chunks re-read each frame for changes. */
    private static final int REFRESH_PER_FRAME = CHUNKS;
    /** Chunks newly in the window read each frame, at most (a teleport refills the window over a few frames). */
    private static final int ENTERING_PER_FRAME = 128;

    private static final TextureDemand demand = new TextureDemand();
    /** The height rain falls to around the camera. */
    private static final CompanionTexture TEXTURE = new CompanionTexture(demand, GL30C.GL_R32F, GL11C.GL_RED, GL11C.GL_FLOAT, GL11C.GL_NEAREST);
    private static final Feature feature = new Feature("Rain Shelter Mapping", null, demand, RainCover::unlink);
    private static final float[] texels = new float[SIZE * SIZE];
    /** The chunks the texture holds. */
    private static final RingWindow window = new RingWindow(CHUNKS, 1, CHUNKS);
    private static FloatBuffer upload;
    private static ClientLevel level;
    private static int cursor;
    /** Chunks uploaded in the last frame (for the status line). */
    private static int uploaded;

    private RainCover() {
    }

    public static void name(TextureNames names) {
        names.flat("rain_cover", TEXTURE);
    }

    public static void allocate() {
        TEXTURE.allocate(1, 1);
    }

    /** Called from the frame hook before the world is rendered. */
    public static void update(Camera camera) {
        feature.frame(() -> work(Minecraft.getInstance(), camera));
    }

    public static String status() {
        return feature.off() != null ? feature.off()
                : String.format("%d x %d blocks around the camera, %d chunks uploaded last frame", SIZE, SIZE, uploaded);
    }

    private static void work(Minecraft mc, Camera camera) {
        uploaded = 0;
        try (PixelTransfer transfer = PixelTransfer.bind2D(TEXTURE.glId())) {
            if (level != mc.level) {
                start(mc.level);
            }
            int cameraChunkX = Mth.floor(ClientCalls.position(camera).x) >> 4;
            int cameraChunkZ = Mth.floor(ClientCalls.position(camera).z) >> 4;
            // Nearest the camera first
            int entering = 0;
            for (int i = 0; i < window.cells() && entering < ENTERING_PER_FRAME; i++) {
                int chunkX = cameraChunkX + window.x(i);
                int chunkZ = cameraChunkZ + window.z(i);
                if (window.find(chunkX, 0, chunkZ) < 0) {
                    read(chunkX, chunkZ);
                    entering++;
                }
            }
            for (int i = 0; i < REFRESH_PER_FRAME; i++) {
                cursor = (cursor + 1) % window.cells();
                read(cameraChunkX + window.x(cursor), cameraChunkZ + window.z(cursor));
            }
        }
    }

    /** A new world: every texel unknown until its chunk is read, then the header that marks the texture as usable. */
    private static void start(ClientLevel world) {
        level = world;
        Arrays.fill(texels, UNKNOWN);
        window.clear();
        // The texture is bound by the caller; allocate() binds and puts it back itself
        TEXTURE.allocate(SIZE, SIZE + 1);
        Gl.bindTexture(TEXTURE.glId());
        FloatBuffer all = MemoryUtil.memAllocFloat(SIZE * SIZE);
        try {
            all.put(texels).flip();
            GL11C.glTexSubImage2D(GL11C.GL_TEXTURE_2D, 0, 0, 0, SIZE, SIZE, GL11C.GL_RED, GL11C.GL_FLOAT, all);
        } finally {
            MemoryUtil.memFree(all);
        }
        // The row above the window: magic, protocol and window size
        FloatBuffer header = MemoryUtil.memAllocFloat(3);
        try {
            header.put(CompanionTexture.MAGIC).put(PROTOCOL).put(SIZE).flip();
            GL11C.glTexSubImage2D(GL11C.GL_TEXTURE_2D, 0, 0, SIZE, 3, 1, GL11C.GL_RED, GL11C.GL_FLOAT, header);
        } finally {
            MemoryUtil.memFree(header);
        }
        feature.link();
    }

    /** One texel of 0 again: the pack sees the wrong size and no magic, and a later start fills the window from scratch. */
    private static void unlink() {
        level = null;
        TEXTURE.allocate(1, 1);
    }

    /** Reads a chunk's rain heights into its place and uploads them if anything changed there (the texture is bound). */
    private static void read(int chunkX, int chunkZ) {
        boolean changed = window.find(chunkX, 0, chunkZ) < 0;
        window.take(chunkX, 0, chunkZ);
        LevelChunk chunk = level.getChunkSource().getChunk(chunkX, chunkZ, false);
        Heightmap heights = chunk == null ? null : chunk.getOrCreateHeightmapUnprimed(Heightmap.Types.MOTION_BLOCKING);
        int tag = (chunkX >> 5 & 15) | (chunkZ >> 5 & 15) << 4;
        int x0 = RingWindow.place(chunkX, CHUNKS) * 16;
        int z0 = RingWindow.place(chunkZ, CHUNKS) * 16;
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                float value = UNKNOWN;
                if (heights != null) {
                    // The lowest free height above the column's highest block that stops rain
                    int height = Mth.clamp(heights.getFirstAvailable(x, z) + HEIGHT_OFFSET, 0, 4095);
                    value = height | tag << 12;
                }
                int i = (z0 + z) * SIZE + x0 + x;
                if (texels[i] != value) {
                    texels[i] = value;
                    changed = true;
                }
            }
        }
        if (!changed) {
            return;
        }
        if (upload == null) {
            upload = MemoryUtil.memAllocFloat(256);
        }
        upload.clear();
        for (int z = 0; z < 16; z++) {
            upload.put(texels, (z0 + z) * SIZE + x0, 16);
        }
        upload.flip();
        GL11C.glTexSubImage2D(GL11C.GL_TEXTURE_2D, 0, x0, z0, 16, 16, GL11C.GL_RED, GL11C.GL_FLOAT, upload);
        uploaded++;
    }
}
