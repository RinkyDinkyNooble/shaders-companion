package com.rinkynooble.shaderscompanion.client.fog;

import com.rinkynooble.shaderscompanion.client.game.ClientCalls;
import com.rinkynooble.shaderscompanion.client.gl.Gl;
import com.rinkynooble.shaderscompanion.client.gl.PixelTransfer;
import com.rinkynooble.shaderscompanion.client.gl.Texture3D;
import java.nio.ShortBuffer;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.system.MemoryUtil;

/**
 * The fog's ground map (API.md, "Fog", {@code fog_map}): a texel per chunk over 8 km around the camera, in world space,
 * in {@link FogMap#SLICES} slices of one 3D texture: how high fog reaches there, where the ground is and how much fog the
 * place collects; how much of each of the dimension's styles ({@link FogConfig.Style}) its biomes have; their tint;
 * whether rain or snow falls there while it rains. A chunk's texel is its coordinates modulo the size, so the window
 * follows the camera without moving data.
 * <p>
 * This is the texture, and when it is made anew: the land is {@link FogLand}'s, the numbers are {@link FogMap}'s, worked
 * out on the fog's worker a moment after the land known, the settings or the camera's place changed. Render thread only.
 */
final class FogGround {
    /** Blocks per texel: a chunk. */
    static final int TEXEL = 16;
    static final int SIZE = FogMap.SIZE;
    /** The least time between two maps. */
    private static final long PAUSE_NANOS = 500_000_000L;
    /** Chunks from its centre at which the map is made anew around the camera. */
    private static final int MOVED = 16;
    /**
     * The camera moving more chunks than this in a frame was put somewhere else. A map then waits this long for the land
     * there, and for as long after it maps aren't eased, while more chunks come in.
     */
    private static final int JUMP = 2;
    private static final long ARRIVE_NANOS = 2_000_000_000L;

    /** A map the worker made. {@code arrived}: the arrival whose land it holds, -1 for none. */
    private record Result(FogMap map, FogPlaces places, int centreX, int centreZ, long arrived, FogMap.Made made) {
    }

    // One of each per world, null without one
    private static ClientLevel level;
    private static FogLand land;
    private static FogMap map;
    private static FogPlaces places;

    /** The camera's chunk, the centre of the map last made, and that of the one in the texture. */
    private static int cameraX;
    private static int cameraZ;
    private static int madeX;
    private static int madeZ;
    private static int shownX;
    private static int shownZ;
    /** Since when the camera has been where the land isn't in the map yet, after joining or a teleport; 0 otherwise. */
    private static long arrived;
    private static long easeFrom;
    /** A map is due though the land didn't change: other settings, or the last one didn't go all the way. */
    private static boolean again;
    /** The settings changed since the last map that was shown whole, with all of it arrived at its values. */
    private static boolean changing;
    private static boolean filled;

    private static long lastMade;
    private static final AtomicBoolean making = new AtomicBoolean();
    private static volatile Result result;
    private static Result uploading;
    private static int uploadPiece;
    private static ShortBuffer upload;
    private static int texture;
    private static boolean allocated;
    // For the status line
    private static int maps;
    private static int piecesSent;
    private static volatile long makeMillis;

    private FogGround() {
    }

    /** At startup (render thread): one empty texel. */
    static void placeholder() {
        texture = Texture3D.placeholder(GL30C.GL_RGBA16F, GL11C.GL_REPEAT, 0, 0, 0, 0);
    }

    /** No longer read: the video memory goes. */
    static void release() {
        if (allocated) {
            allocated = false;
            Gl.deleteTexture(texture);
            placeholder();
        }
    }

    static int texture() {
        return texture;
    }

    /** The placeholder grows to the whole map. */
    private static void allocate() {
        if (!allocated) {
            allocated = true;
            try (PixelTransfer transfer = PixelTransfer.save3D()) {
                GL11C.glBindTexture(GL12C.GL_TEXTURE_3D, texture);
                GL12C.glTexImage3D(GL12C.GL_TEXTURE_3D, 0, GL30C.GL_RGBA16F, SIZE, SIZE, FogMap.SLICES, 0, GL11C.GL_RGBA, GL30C.GL_HALF_FLOAT, (ShortBuffer) null);
                GL11C.glTexParameteri(GL12C.GL_TEXTURE_3D, GL12C.GL_TEXTURE_WRAP_R, GL12C.GL_CLAMP_TO_EDGE);
            }
        }
    }

    static int centreBlockX() {
        return shownX * TEXEL;
    }

    static int centreBlockZ() {
        return shownZ * TEXEL;
    }

    /** Whether the map holds a first result for this world. */
    static boolean filled() {
        return filled;
    }

    static void start(FogConfig.Profile profile, FogPlaces styles, ClientLevel world) {
        level = world;
        places = styles;
        land = new FogLand(world, profile, styles);
        map = new FogMap();
        arrived = System.nanoTime();
        again = false;
        changing = false;
        filled = false;
        uploading = null;
        maps = 0;
        piecesSent = 0;
        allocate();
    }

    /** Other settings for the same world: the next map is made with them and eased in from the one shown. */
    static void change(FogConfig.Profile profile, FogPlaces styles) {
        places = styles;
        land.use(profile, styles);
        again = true;
        changing = true;
    }

    /** Whether a map with the settings of the last {@link #change} is shown, with nothing left of those before. */
    static boolean changed() {
        return !changing;
    }

    static void stop() {
        if (level != null) {
            level = null;
            land = null;
            map = null;
            filled = false;
            uploading = null;
            // Also that of a job still running, which comes after this line
            Fog.WORKER.execute(() -> result = null);
        }
    }

    /** Each client tick. */
    static void tick() {
        if (land != null) {
            land.tick(cameraX, cameraZ);
        }
    }

    /** Each frame: a map made when one is due, a piece of the last one uploaded. */
    static void frame(double x, double z) {
        if (land == null) {
            return;
        }
        long now = System.nanoTime();
        int chunkX = (int) Math.floor(x / TEXEL);
        int chunkZ = (int) Math.floor(z / TEXEL);
        boolean jumped = Math.max(Math.abs(chunkX - cameraX), Math.abs(chunkZ - cameraZ)) > JUMP;
        cameraX = chunkX;
        cameraZ = chunkZ;
        boolean known = arrived == 0L && !jumped || land.knownAround(cameraX, cameraZ);
        if (jumped && !known) {
            arrived = now;
        }
        boolean moved = Math.abs(cameraX - madeX) >= MOVED || Math.abs(cameraZ - madeZ) >= MOVED;
        boolean due = again || land.changed || moved || arrived != 0L && known;
        boolean ready = (known || now - arrived > ARRIVE_NANOS) && now - lastMade > PAUSE_NANOS && result == null && uploading == null;
        if (due && ready && making.compareAndSet(false, true)) {
            if (moved || !filled) {
                madeX = cameraX;
                madeZ = cameraZ;
            }
            make(now, known ? arrived : -1L);
        }
        if (uploading == null && result != null) {
            uploading = result.map == map ? result : null;
            result = null;
            uploadPiece = 0;
        }
        if (uploading != null) {
            uploadNext(now);
        }
    }

    /** Has the worker make the next map. */
    private static void make(long now, long arrival) {
        again = false;
        land.changed = false;
        lastMade = now;
        FogLand from = land;
        FogMap into = map;
        FogLand.Look look = land.look();
        FogPlaces styles = places;
        int x = madeX;
        int z = madeZ;
        boolean ease = filled && arrived == 0L && now - easeFrom > 0L;
        // For where no land is known at all: what falls where the camera is
        BlockPos eye = ClientCalls.block(ClientCalls.camera());
        byte here = land.falls(level.getBiome(eye), cameraX, cameraZ, eye.getY());
        Fog.WORKER.execute(() -> {
            try {
                long start = System.nanoTime();
                result = new Result(into, styles, x, z, arrival, into.make(from, look, x, z, here, ease));
                makeMillis = (System.nanoTime() - start) / 1_000_000;
            } catch (Throwable t) {
                Fog.failed(t);
            } finally {
                making.set(false);
            }
        });
    }

    /** Uploads the next piece of rows with a change in it; after the last the map counts as shown. */
    private static void uploadNext(long now) {
        int[] changed = uploading.made.changed();
        while (uploadPiece < changed.length && changed[uploadPiece] == 0) {
            uploadPiece++;
        }
        if (uploadPiece < changed.length) {
            upload(changed[uploadPiece], uploadPiece);
            uploadPiece++;
        }
        if (uploadPiece < changed.length) {
            return;
        }
        again |= !uploading.made.settled();
        changing &= !uploading.made.settled() || uploading.places != places;
        shownX = uploading.centreX;
        shownZ = uploading.centreZ;
        if (arrived != 0L && uploading.arrived == arrived) {
            arrived = 0L;
            easeFrom = now + ARRIVE_NANOS;
        }
        uploading = null;
        filled = true;
        maps++;
    }

    /** {@code slices}: a bit for each slice of the piece to send. */
    private static void upload(int slices, int piece) {
        if (upload == null) {
            upload = MemoryUtil.memAllocShort(SIZE * FogMap.ROWS * 4);
        }
        try (PixelTransfer transfer = PixelTransfer.save3D()) {
            GL11C.glBindTexture(GL12C.GL_TEXTURE_3D, texture);
            for (int slice = 0; slice < FogMap.SLICES; slice++) {
                if ((slices >> slice & 1) != 0) {
                    upload.clear();
                    upload.put(uploading.map.texels, (slice * SIZE + piece * FogMap.ROWS) * SIZE * 4, SIZE * FogMap.ROWS * 4).flip();
                    GL12C.glTexSubImage3D(GL12C.GL_TEXTURE_3D, 0, 0, piece * FogMap.ROWS, slice, SIZE, FogMap.ROWS, 1, GL11C.GL_RGBA, GL30C.GL_HALF_FLOAT, upload);
                    piecesSent++;
                }
            }
        }
    }

    // What is shown

    static String status() {
        return land == null ? "ground map not started" : String.format(Locale.ROOT, "ground map %s (%s; %d maps, %d MB uploaded, the last worked out in %d ms)",
                filled ? "ready" : "filling", land.status(), maps, (long) piecesSent * SIZE * FogMap.ROWS * 8 >> 20, makeMillis);
    }

    /** {@link FogMap#valuesAt} at a block, or null without a map. */
    static float[] valuesAt(int blockX, int blockZ) {
        return filled ? map.valuesAt(blockX >> 4, blockZ >> 4) : null;
    }

    /**
     * The share of the rain that falls at a place (world x and z) at or near the camera, as the texture gives it: between the
     * four nearest chunks. NaN where the map holds another place, or only a guess since the camera has just arrived.
     */
    static float rainAt(double x, double z) {
        if (arrived != 0L || !filled) {
            return Float.NaN;
        }
        double u = x / TEXEL - 0.5;
        double v = z / TEXEL - 0.5;
        int chunkX = (int) Math.floor(u);
        int chunkZ = (int) Math.floor(v);
        float partX = (float) (u - chunkX);
        float partZ = (float) (v - chunkZ);
        float north = map.valueAt(chunkX, chunkZ, FogMap.FALLS) * (1.0F - partX) + map.valueAt(chunkX + 1, chunkZ, FogMap.FALLS) * partX;
        float south = map.valueAt(chunkX, chunkZ + 1, FogMap.FALLS) * (1.0F - partX) + map.valueAt(chunkX + 1, chunkZ + 1, FogMap.FALLS) * partX;
        return north * (1.0F - partZ) + south * partZ;
    }

    /** The map around the camera as pictures ({@link FogMap#picture}, {@link FogMap#rainPicture}), or null without one. */
    static int[] picture() {
        return filled ? map.picture(shownX, shownZ) : null;
    }

    static int[] rainPicture() {
        return filled ? map.rainPicture(shownX, shownZ) : null;
    }
}
