package com.rinkynooble.shaderscompanion.client;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import java.nio.FloatBuffer;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.material.FogType;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.system.MemoryUtil;

/**
 * The mirror view: the world seen from the camera mirrored in the flat reflecting surfaces on screen (water levels and
 * glass walls), at screen resolution, so a shader pack can show sharp reflections on them, the player's own included.
 * {@link MirrorPlaneSearch} picks the planes, up to as many as the pack asks for (it binds the info texture as
 * mirror_info_N for N planes, plain mirror_info for one); each has its own view ({@link MirrorPlaneView}) in a tile of
 * the shared textures, with its own row of the info texture (see API.md). The textures hold as many tiles as planes are
 * mirrored, side by side: four screens' worth of them take a gigabyte at 4K.
 */
final class MirrorView {
    /** Most planes a pack can ask for. */
    static final int MAX_PLANES = 4;
    /** The views' field of view is this much wider than the screen's (as a tangent), so slightly bent reflection rays at the screen's edge stay in it. */
    static final float MARGIN = 1.1F;

    static long cpuNanos;
    /** Why no plane is mirrored now, while {@link #active} is false. */
    private static String inactive = "";

    /** The mirror views' own work; what they share with the cube is under {@link CubeView}'s. */
    private static final Feature feature = new Feature("Planar Mirrors", MirrorView::unlink);
    /** Whether the pack reads the mirror view, and its surfaces behind water and glass. */
    private static final TextureDemand demand = new TextureDemand(CompanionTexture.MIRROR);
    private static final TextureDemand behindDemand = new TextureDemand(CompanionTexture.MIRROR_BEHIND);

    /** The views' textures, and the copy of their opaque surfaces taken before water and glass are drawn over them. */
    private static final ViewTarget target = new ViewTarget("mirror", CubeTextures.MIRROR_ALBEDO, CubeTextures.MIRROR_DATA, CubeTextures.MIRROR_DISTANCE);
    private static final ViewTarget behindTarget = new ViewTarget("mirror behind", false, CubeTextures.MIRROR_BEHIND_ALBEDO,
            CubeTextures.MIRROR_BEHIND_DATA, CubeTextures.MIRROR_BEHIND_DISTANCE);
    private static final MirrorPlaneView[] views = new MirrorPlaneView[MAX_PLANES];
    /** Whether the pack reads mirror_info_N, for N from 2 (index N). */
    private static final TextureDemand[] planeDemands = new TextureDemand[MAX_PLANES + 1];
    private static boolean active;
    private static final FloatBuffer infoBuffer = MemoryUtil.memAllocFloat(CubeTextures.MIRROR_INFO_WIDTH * 4 * MAX_PLANES);

    /** The textures keep a tile no plane has needed for this long. */
    private static final long KEEP_TILE_NANOS = 10_000_000_000L;

    /** This frame's tiles in the textures, and when the last of them was last needed. */
    private static int tiles;
    private static long tilesNeeded;
    // This frame's slots (the planes the pack asks for) and each tile's size (the screen's at mirrorScale)
    private static int slots = 1;
    private static int tileWidth;
    private static int tileHeight;
    private static int maxTextureSize;

    static {
        for (int slot = 0; slot < MAX_PLANES; slot++) {
            views[slot] = new MirrorPlaneView(slot);
        }
        for (int planes = 2; planes <= MAX_PLANES; planes++) {
            planeDemands[planes] = new TextureDemand(CompanionTexture.mirrorPlanesGroup(planes));
        }
    }

    private MirrorView() {
    }

    /**
     * Counts this frame's requests: whether the pack reads the mirror view (and the config has it on), and how many
     * planes it asks for (the most of the names it binds; 1 by default).
     */
    static boolean updateDemand() {
        boolean read = demand.update();
        behindDemand.update();
        slots = 1;
        for (int n = 2; n <= MAX_PLANES; n++) {
            if (planeDemands[n].update()) {
                slots = n;
            }
        }
        if (read && Config.MIRROR.get()) {
            return true;
        }
        feature.stop(read ? "turned off in the config (" + Config.MIRROR.name() + ")" : "the shader pack doesn't read the mirror view");
        return false;
    }

    /** No shader pack in use: the next request counts as new. */
    static void resetDemand() {
        demand.reset();
        behindDemand.reset();
        for (int n = 2; n <= MAX_PLANES; n++) {
            planeDemands[n].reset();
        }
    }

    /**
     * Finds this frame's mirror planes and sets up a view for each. Returns false when there is no reflecting surface
     * worth mirroring in view (or the camera is under water).
     *
     * @param view       the main view's rotation (the pose the world is drawn with)
     * @param projection the main view's projection
     */
    static boolean update(Minecraft mc, Camera camera, Matrix4f view, Matrix4f projection, float near, float far, float maxDistance) {
        long start = System.nanoTime();
        deactivate();
        feature.run(() -> setUp(mc, camera, view, projection, near, far, maxDistance));
        cpuNanos = System.nanoTime() - start;
        return active;
    }

    private static void deactivate() {
        active = false;
        for (MirrorPlaneView planeView : views) {
            planeView.deactivate();
        }
    }

    private static void setUp(Minecraft mc, Camera camera, Matrix4f view, Matrix4f projection, float near, float far, float maxDistance) {
        // From here on there is something to take back, also if the cube's faces fail before this frame's views are drawn: the
        // shadow pass keeps casters for them
        feature.link();
        try {
            MirrorPlaneSearch.checkLevel(mc.level);
            if (camera.getFluidInCamera() != FogType.NONE) {
                inactive = "camera under water, in lava or in powder snow";
                MirrorPlaneSearch.forget();
                return;
            }
            Vec3 cameraPos = ClientCalls.position(camera);
            MirrorPlaneSearch.find(mc, camera, cameraPos, view, projection, slots);
            var screen = ClientCalls.screen();
            if (maxTextureSize == 0) {
                maxTextureSize = GL11C.glGetInteger(GL11C.GL_MAX_TEXTURE_SIZE);
            }
            // The tiles side by side stay within the largest texture the driver allows (four at 5K would not)
            tileWidth = Math.max(16, Math.min(screen.width * Config.MIRROR_SCALE.get() / 100, maxTextureSize / slots));
            tileHeight = Math.max(16, screen.height * Config.MIRROR_SCALE.get() / 100);
            boolean shadows = Config.MIRROR_SHADOWS.get();
            if (shadows) {
                MirrorShadows.begin();
            }
            for (int slot = 0; slot < slots; slot++) {
                long plane = MirrorPlaneSearch.plane(slot);
                if (plane != MirrorPlaneSearch.NO_PLANE) {
                    views[slot].setUp(plane, cameraPos, view, projection, near, far, maxDistance, tileWidth, tileHeight);
                    active = true;
                    if (shadows) {
                        views[slot].addShadowVolume();
                    }
                }
            }
            inactive = "no reflecting surface in view";
        } finally {
            if (!active && tilesFor(0) == 0) {
                freeTextures();
            }
            if (!active || !Config.MIRROR_SHADOWS.get()) {
                MirrorShadows.clear();
            }
        }
    }

    /**
     * Draws this frame's views, each into its tile; the rest of every tile says "not drawn". While the pack reads them,
     * the opaque surfaces are copied before water and glass are drawn over them: what lies behind those, for shading
     * them as water and glass.
     */
    static void draw(Vec3 camera, SodiumTerrain terrain, boolean farViews) {
        feature.run(() -> drawTiles(camera, terrain, behindDemand.wanted(), farViews));
    }

    /**
     * How many tiles the textures hold this frame, for this many planes: more at once, one less when the last of them
     * wasn't needed for a while.
     */
    private static int tilesFor(int planes) {
        long now = System.nanoTime();
        if (planes >= tiles) {
            tiles = planes;
            tilesNeeded = now;
        } else if (now - tilesNeeded > KEEP_TILE_NANOS) {
            tiles--;
            tilesNeeded = now;
        }
        return tiles;
    }

    private static void drawTiles(Vec3 camera, SodiumTerrain terrain, boolean behind, boolean farViews) {
        int width = tileWidth * tilesFor(activePlanes());
        if (target.ensureSize(width, tileHeight)) {
            ShadersCompanion.LOGGER.debug("Shaders Companion: mirror view of {} x {} pixels ({} of {} tiles of {} x {})", width, tileHeight, tiles, slots, tileWidth, tileHeight);
        }
        if (behind) {
            behindTarget.ensureSize(width, tileHeight);
        } else if (behindTarget.holdsMemory()) {
            behindTarget.shrink();
        }
        target.bind();
        Gl.viewport(0, 0, width, tileHeight);
        Gl.scissorBox(0, 0, width, tileHeight);
        // Outside the parts of the screen the mirrors cover, the distance says "not drawn" (-1)
        target.clear(-1.0F);
        int tile = 0;
        for (int slot = 0; slot < slots; slot++) {
            if (views[slot].active()) {
                views[slot].draw(target, behind ? behindTarget : null, tile++ * tileWidth, camera, terrain, farViews);
            }
        }
    }

    /** For the debug overlay and the status command. */
    static String status() {
        return feature.off() != null ? feature.off() : active ? describe() : inactive;
    }

    private static String describe() {
        StringBuilder planes = new StringBuilder();
        int count = 0;
        for (int slot = 0; slot < slots; slot++) {
            if (views[slot].active()) {
                planes.append(count++ == 0 ? "" : "; ").append(views[slot].describe());
            }
        }
        return String.format("mirroring %s%s (%d of %d planes), %d switches, %d shadow casters kept for them", planes, MirrorPlaneSearch.describeRival(),
                count, slots, MirrorPlaneSearch.switches, MirrorShadows.keptLastFrame);
    }

    static boolean active() {
        return active;
    }

    /** The planes drawn this frame. */
    static int activePlanes() {
        int count = 0;
        for (int slot = 0; slot < slots; slot++) {
            count += views[slot].active() ? 1 : 0;
        }
        return count;
    }

    /** Boxes relative to the camera that the drawn part of any view can see (see {@link MirrorPlaneView#seen()}). */
    static BoxTest seen() {
        BoxTest seen = BoxTest.NONE;
        for (int slot = 0; slot < slots; slot++) {
            if (views[slot].active()) {
                seen = seen.or(views[slot].seen());
            }
        }
        return seen;
    }

    /**
     * As {@link #seen()} for the whole views, not only their drawn parts: for the entities collected for the next frame,
     * whose drawn parts may be larger (they grow at once while the view turns).
     */
    static BoxTest seenWhole() {
        BoxTest seen = BoxTest.NONE;
        for (int slot = 0; slot < slots; slot++) {
            if (views[slot].active()) {
                seen = seen.or(views[slot].seenWhole());
            }
        }
        return seen;
    }

    /**
     * Writes the info texture, one row per slot: a view's row (see {@link MirrorPlaneView#writeRow}), or a header of
     * size 0 for an empty slot, all relative to this frame's camera.
     */
    static void writeInfo(int frameCounter, float near, float far, float terrainRange, float farRange) {
        if (feature.failing()) {
            return;
        }
        infoBuffer.clear();
        int tile = 0;
        for (int slot = 0; slot < MAX_PLANES; slot++) {
            if (active && slot < slots && views[slot].active()) {
                views[slot].writeRow(infoBuffer, frameCounter, near, far, terrainRange, farRange, tile++ * tileWidth);
            } else {
                putEmptyRow();
            }
        }
        infoBuffer.flip();
        CubeTextures.MIRROR_INFO.writeRows(infoBuffer, CubeTextures.MIRROR_INFO_WIDTH, MAX_PLANES);
    }

    private static void putEmptyRow() {
        infoBuffer.put(CubeTextures.MAGIC).put(CubeTextures.MIRROR_PROTOCOL).put(0.0F).put(0.0F);
        for (int i = 4; i < CubeTextures.MIRROR_INFO_WIDTH * 4; i++) {
            infoBuffer.put(0.0F);
        }
    }

    /** The frame's shared work stopped ({@link CubeView}), and with it the mirror view. */
    static void stopWithCube() {
        feature.stop("nothing is drawn (see the first line)");
    }

    /** Marks the mirror view unusable (size 0 in every row) and frees its textures. */
    private static void unlink() {
        deactivate();
        MirrorShadows.clear();
        MirrorPlaneSearch.checkLevel(null);
        infoBuffer.clear();
        for (int slot = 0; slot < MAX_PLANES; slot++) {
            putEmptyRow();
        }
        infoBuffer.flip();
        CubeTextures.MIRROR_INFO.writeRows(infoBuffer, CubeTextures.MIRROR_INFO_WIDTH, MAX_PLANES);
        freeTextures();
    }

    private static void freeTextures() {
        tiles = 0;
        target.shrink();
        behindTarget.shrink();
    }
}
