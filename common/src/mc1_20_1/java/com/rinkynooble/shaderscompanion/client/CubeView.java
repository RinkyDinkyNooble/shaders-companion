package com.rinkynooble.shaderscompanion.client;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.client.far.FarViews;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import java.nio.FloatBuffer;
import java.util.ArrayDeque;
import java.util.EnumMap;
import java.util.Map;
import me.jellysquid.mods.sodium.client.render.SodiumWorldRenderer;
import me.jellysquid.mods.sodium.client.render.chunk.ChunkUpdateType;
import me.jellysquid.mods.sodium.client.render.chunk.RenderSection;
import me.jellysquid.mods.sodium.client.render.chunk.RenderSectionManager;
import me.jellysquid.mods.sodium.client.render.chunk.region.RenderRegion;
import me.jellysquid.mods.sodium.client.render.chunk.region.RenderRegionManager;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.lwjgl.system.MemoryUtil;

/**
 * Runs the mod's views each frame: six cube faces around the camera, and the mirror view ({@link MirrorView}) when the
 * screen shows a reflecting surface, drawn by {@link ViewRenderer} as surface data (see API.md). Runs once per frame
 * before the world is rendered, outside Oculus's world pass, and restores every GL state it touches. Also collects the
 * entities the views draw and writes the cube's info texture.
 */
public final class CubeView {
    // Face directions: forward and up; right = forward x up. Face i sits at column i % 3, row i / 3 of the atlas.
    static final int[][] FORWARD = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
    static final int[][] UP = {{0, 1, 0}, {0, 1, 0}, {0, 0, 1}, {0, 0, -1}, {0, 1, 0}, {0, 1, 0}};
    static final int[][] RIGHT = new int[6][];
    static final String[] FACE_NAMES = {"+X", "-X", "+Y", "-Y", "+Z", "-Z"};

    static final float NEAR = 0.05F;
    /** Sections a frame asks Embeddium to build at once, which the frame waits for. */
    private static final int URGENT_BUILDS = 2;

    /** CPU time per frame for drawing entities and block entities into the cube, nearest first. */
    private static final long ENTITY_BUDGET_NANOS = 1_000_000L;
    private static final long BLOCK_ENTITY_BUDGET_NANOS = 500_000L;

    static {
        for (int i = 0; i < 6; i++) {
            int[] f = FORWARD[i];
            int[] u = UP[i];
            RIGHT[i] = new int[]{f[1] * u[2] - f[2] * u[1], f[2] * u[0] - f[0] * u[2], f[0] * u[1] - f[1] * u[0]};
        }
    }

    // Status for the debug overlay and the status command.
    static int faceSize;
    static int frameCounter;
    static long cpuNanos;
    /** CPU time for the local player before this frame and the mobs and block entities collected after the last one. */
    static long playerNanos;
    static long collectNanos;
    static long mirrorNanos;
    static int sectionsQueued;
    static int entitiesDrawn;
    static int blockEntitiesDrawn;
    static int entitiesReused;
    static boolean mirrorPlayerDrawn;
    private static boolean hookCalled;

    /** The cube and what the mirror view shares with it: an error here takes both away, one in {@link MirrorView}'s own work only that. */
    private static final Feature feature = new Feature("Surround Reflections", CubeView::unlink);
    private static final TextureDemand demand = new TextureDemand(CompanionTexture.CUBE);
    /** Whether the cube's info says there is one. */
    private static boolean cubeLinked;
    private static int nextFace;
    private static final double[][] faceOrigin = new double[6][3];
    private static final int[] faceFrame = {-1, -1, -1, -1, -1, -1};
    private static float lastFar;
    private static float lastMaxDistance;
    /** Mobs and block entities, collected after the world is drawn for the next frame's views. */
    private static final EntityCapture entities = new EntityCapture();
    /** The camera those vertices are relative to, and the frame hook's count when they were collected. */
    private static Vec3 entityCamera = Vec3.ZERO;
    private static long entityHookFrame = -2;
    private static Object entityLevel;
    /** The local player in first person, collected before the world is drawn for this frame's mirror view. */
    private static final EntityCapture playerEntities = new EntityCapture();
    private static long hookFrame;
    /** Set while this frame drew views, so entities are collected after it for the next one. */
    private static boolean collectAfterFrame;

    private static final ViewTarget cubeTarget = new ViewTarget("cube", CubeTextures.ALBEDO, CubeTextures.DATA, CubeTextures.DISTANCE, CubeTextures.PREVIEW);
    private static final FloatBuffer infoBuffer = MemoryUtil.memAllocFloat(CubeTextures.INFO_WIDTH * 4);

    private CubeView() {
    }

    /**
     * Called from the frame hook, on the render thread, before the world is rendered.
     *
     * @param view the main view's rotation, the pose the world is about to be drawn with
     */
    public static void renderFrame(Camera camera, float partialTick, Matrix4f view) {
        hookCalled = true;
        hookFrame++;
        collectAfterFrame = false;
        // Whether the pack reads the views, for the far store's next frame (set again below while it does)
        FarViews.viewsRead(false);
        String off = Feature.offForAll();
        if (off != null) {
            demand.reset();
            MirrorView.resetDemand();
            feature.stop(off);
            return;
        }
        // A pack that doesn't read the cube (or the mirror view) never asks for its textures: it isn't drawn then
        boolean cube = demand.update();
        boolean mirror = MirrorView.updateDemand();
        if (!cube && !mirror) {
            feature.stop("the shader pack doesn't read the cube");
            return;
        }
        if (!cube) {
            unlinkCube();
        }
        feature.run(() -> drawViews(Minecraft.getInstance(), camera, partialTick, view, cube, mirror));
    }

    /**
     * Called from the frame hook after the world is rendered: collects the mobs and block entities for the next
     * frame's views. Drawing them here, after the game's own draw, leaves entity renderers that keep per-frame
     * animation state as they are without this mod.
     */
    public static void collectEntitiesAfterFrame(Camera camera, float partialTick) {
        long start = System.nanoTime();
        if (collectAfterFrame) {
            feature.run(() -> collectForNextFrame(Minecraft.getInstance(), camera, partialTick));
        }
        collectNanos = System.nanoTime() - start;
    }

    private static void collectForNextFrame(Minecraft mc, Camera camera, float partialTick) throws IllegalAccessException {
        SodiumWorldRenderer worldRenderer = SodiumWorldRenderer.instanceNullable();
        RenderSectionManager sections = worldRenderer == null ? null : SodiumAccess.sectionManager(worldRenderer);
        if (mc.level == null || sections == null) {
            return;
        }
        // The faces the next frame draws, and this frame's whole mirror view (the next one's is close to it, and
        // its drawn part may be larger)
        int faces = cubeLinked ? Config.FACES_PER_FRAME.get() : 0;
        BoxTest seen = MirrorView.active() ? MirrorView.seenWhole() : BoxTest.NONE;
        for (int i = 0; i < faces; i++) {
            int face = (nextFace + i) % 6;
            seen = seen.or((minX, minY, minZ, maxX, maxY, maxZ) -> boxInFace(face, minX, minY, minZ, maxX, maxY, maxZ));
        }
        GlState saved = GlState.capture();
        try {
            collectEntities(mc, camera, partialTick, seen, SodiumAccess.regions(sections));
        } finally {
            saved.restore();
        }
        entityCamera = camera.getPosition();
        entityHookFrame = hookFrame;
        entityLevel = mc.level;
    }

    /** Draws this frame's faces and mirror view, as far as the pack reads them, and writes their infos. */
    private static void drawViews(Minecraft mc, Camera camera, float partialTick, Matrix4f view, boolean cube, boolean mirrorWanted) throws IllegalAccessException {
        FarViews.viewsRead(true);
        SodiumWorldRenderer worldRenderer = SodiumWorldRenderer.instanceNullable();
        RenderSectionManager sections = worldRenderer == null ? null : SodiumAccess.sectionManager(worldRenderer);
        String problem = sections == null ? "Embeddium has no world renderer yet" : ViewRenderer.checkVertexType(SodiumAccess.vertexType(sections));
        if (problem != null) {
            feature.stop(problem);
            return;
        }

        long start = System.nanoTime();
        GlState saved = GlState.capture();
        try {
            Vec3 cameraPos = camera.getPosition();
            int size = Config.FACE_SIZE.get();
            ViewRenderer.ensureResources();
            if (cube) {
                ensureCube(size);
            }
            GpuTimer.begin();

            float maxDistance = Config.MAX_DISTANCE.get() > 0 ? Config.MAX_DISTANCE.get() : mc.options.getEffectiveRenderDistance() * 16.0F;
            RenderRegionManager regions = SodiumAccess.regions(sections);
            requestBuilds(sections, regions, cameraPos, maxDistance);
            int faces = cube ? Config.FACES_PER_FRAME.get() : 0;

            // The far terrain in the views reaches the far range (FarViews); the far plane is far enough for the range's
            // corners and for the full build height straight up or down
            int farRange = FarViews.range();
            float far = Math.max(maxDistance, farRange) * 1.75F + 512.0F;
            lastFar = far;
            lastMaxDistance = maxDistance;
            boolean mirror = mirrorWanted && MirrorView.update(mc, camera, view, new Matrix4f(RenderSystem.getProjectionMatrix()), NEAR, far, maxDistance);
            long entityStart = System.nanoTime();
            collectLocalPlayer(mc, camera, partialTick, mirror ? MirrorView.seen() : BoxTest.NONE);
            // The mobs and block entities collected after the last frame, when that was the frame before this one
            boolean current = entityHookFrame == hookFrame - 1 && entityLevel == mc.level;
            if (!current) {
                ViewRenderer.clearEntities();
                entitiesDrawn = 0;
                blockEntitiesDrawn = 0;
                entitiesReused = 0;
            }
            ViewRenderer.setEntityOffset((float) (entityCamera.x - cameraPos.x), (float) (entityCamera.y - cameraPos.y), (float) (entityCamera.z - cameraPos.z));
            playerNanos = System.nanoTime() - entityStart;

            ViewRenderer.beginFrame(NEAR, far);
            boolean farViews = FarViews.beginFrame(faces + (mirror ? MirrorView.activePlanes() : 0));
            long mirrorStart;
            try {
                if (cube) {
                    cubeTarget.bind();
                }
                for (int i = 0; i < faces; i++) {
                    int face = nextFace;
                    nextFace = (nextFace + 1) % 6;
                    drawFace(face, size, cameraPos, maxDistance, far, regions, farViews);
                    faceOrigin[face][0] = cameraPos.x;
                    faceOrigin[face][1] = cameraPos.y;
                    faceOrigin[face][2] = cameraPos.z;
                    faceFrame[face] = frameCounter;
                }
                mirrorStart = System.nanoTime();
                if (mirror) {
                    MirrorView.draw(cameraPos, regions, farViews);
                }
            } finally {
                if (farViews) {
                    FarViews.endFrame();
                }
            }
            mirrorNanos = System.nanoTime() - mirrorStart;
            frameCounter++;
            // The far terrain's range in the views' info (0 when they hold none this frame)
            float farInfoRange = FarViews.drewThisFrame() ? (float) farRange : 0.0F;
            if (cube) {
                writeInfo(cameraPos, farInfoRange);
                cubeLinked = true;
            }
            if (mirrorWanted) {
                MirrorView.writeInfo(frameCounter, NEAR, far, maxDistance, farInfoRange);
            }
            feature.link();
            collectAfterFrame = true;
        } finally {
            GpuTimer.end();
            saved.restore();
            cpuNanos = System.nanoTime() - start;
        }
    }

    /** For the debug overlay and the status command. */
    static String status() {
        return !hookCalled ? "frame hook not running (another mod may block it)" : feature.off() != null ? feature.off()
                : cubeLinked ? "drawing" : "drawing the mirror view only";
    }

    static float lastMaxDistance() {
        return lastMaxDistance;
    }

    /** The entity captures' render types with vertex memory, and that memory, for the status line. */
    static String entityMemory() {
        return String.format("%d render types, %.1f MB", entities.sinkCount() + playerEntities.sinkCount(),
                (entities.sinkBytes() + playerEntities.sinkBytes()) / 1048576.0);
    }

    /** Frames drawn since the game started. */
    public static int framesDrawn() {
        return frameCounter;
    }

    /** Neither view is there any more, and everything that refers to the world goes (its entities and block entities). */
    private static void unlink() {
        unlinkCube();
        MirrorView.stopWithCube();
        entities.forget();
        playerEntities.forget();
        ViewRenderer.forgetEntities();
        entityLevel = null;
        collectAfterFrame = false;
    }

    /** Marks the cube unusable: the info texture's face size goes to 0, which packs read as "not linked"; its memory goes. */
    private static void unlinkCube() {
        if (!cubeLinked && !cubeTarget.holdsMemory()) {
            return;
        }
        cubeLinked = false;
        infoBuffer.clear();
        infoBuffer.put(CubeTextures.MAGIC).put(CubeTextures.PROTOCOL).put(0.0F).put(0.0F);
        for (int i = 1; i < CubeTextures.INFO_WIDTH; i++) {
            infoBuffer.put(0.0F).put(0.0F).put(0.0F).put(-1.0F);
        }
        infoBuffer.flip();
        CubeTextures.INFO.writeRow(infoBuffer, CubeTextures.INFO_WIDTH);
        cubeTarget.shrink();
    }

    /** The cube's textures at this face size; every face counts as never drawn after a change. */
    private static void ensureCube(int size) {
        if (cubeTarget.ensureSize(size * 3, size * 2)) {
            faceSize = size;
            for (int i = 0; i < 6; i++) {
                faceFrame[i] = -1;
            }
            ShadersCompanion.LOGGER.info("Shaders Companion: cube faces of {} pixels ({} x {} atlas)", size, size * 3, size * 2);
        }
    }

    /** Collects the local player in first person for this frame's mirror view (boxes relative to the camera) and uploads it. */
    private static void collectLocalPlayer(Minecraft mc, Camera camera, float partialTick, BoxTest mirrorSeen) {
        ViewRenderer.clearPlayer();
        mirrorPlayerDrawn = false;
        playerEntities.begin(mc.level, false);
        if (mirrorSeen == BoxTest.NONE || !Config.ENTITIES.get()) {
            return;
        }
        playerEntities.collectLocalPlayer(mc, camera, partialTick, mirrorSeen);
        mirrorPlayerDrawn = playerEntities.mirrorPlayerDrawn;
        ViewRenderer.setPlayer(playerEntities);
    }

    /**
     * Collects the mobs and block entities the given views can see (boxes relative to the camera) and uploads them
     * once; the next frame's views then draw them.
     */
    private static void collectEntities(Minecraft mc, Camera camera, float partialTick, BoxTest seen, RenderRegionManager regions) {
        ViewRenderer.clearEntities();
        entitiesDrawn = 0;
        blockEntitiesDrawn = 0;
        entitiesReused = 0;
        entities.begin(mc.level, Config.ENTITY_LOD.get());
        if (seen == BoxTest.NONE) {
            return;
        }
        if (Config.ENTITIES.get()) {
            entities.collect(mc, camera, partialTick, seen, Config.ENTITY_DISTANCE.get(), Config.MAX_ENTITIES.get(), ENTITY_BUDGET_NANOS);
        }
        if (Config.BLOCK_ENTITIES.get()) {
            entities.collectBlockEntities(mc, camera, partialTick, seen, regions.getLoadedRegions(),
                    Config.BLOCK_ENTITY_DISTANCE.get(), Config.MAX_BLOCK_ENTITIES.get(), BLOCK_ENTITY_BUDGET_NANOS);
        }
        entitiesDrawn = entities.entitiesDrawn;
        blockEntitiesDrawn = entities.blockEntitiesDrawn;
        entitiesReused = entities.reused;
        ViewRenderer.setEntities(entities);
    }

    private static void drawFace(int face, int size, Vec3 camera, float maxDistance, float far, RenderRegionManager regions, boolean farViews) {
        int x = (face % 3) * size;
        int y = (face / 3) * size;
        GlStateManager._viewport(x, y, size, size);
        GlStateManager._scissorBox(x, y, size, size);
        cubeTarget.clear(0.0F);

        int[] f = FORWARD[face];
        int[] u = UP[face];
        Matrix4f viewProjection = new Matrix4f()
                .setPerspective((float) Math.toRadians(90.0), 1.0F, NEAR, far)
                .lookAt(0.0F, 0.0F, 0.0F, f[0], f[1], f[2], u[0], u[1], u[2]);
        double maxDistanceSq = (double) maxDistance * maxDistance;
        BoxTest seen = (minX, minY, minZ, maxX, maxY, maxZ) -> boxVisible(face, minX, minY, minZ, maxX, maxY, maxZ, maxDistanceSq);
        // The face's origin is the camera: its own matrix culls the far terrain, with no cut plane
        ViewRenderer.drawView(viewProjection, seen, farViews ? new ViewRenderer.Far(null, null, false) : null, camera, camera, ViewRenderer.NO_CLIP,
                ViewRenderer.NO_OFFSET, regions, false, null);
    }

    /**
     * Embeddium builds only the sections its main view or Oculus's shadow pass has seen, so terrain behind the player
     * may have no mesh. Queues the unbuilt sections within the cube's range for building, the way Embeddium's own
     * visibility pass does (same queues, same size limits); this frame's chunk update then submits them. With its "Always
     * Defer Chunk Updates" off, a change near the player is marked urgent: those wait for nothing but the visibility pass
     * too, so they are taken as well, a few a frame, since Embeddium finishes that queue before the frame goes on.
     */
    private static void requestBuilds(RenderSectionManager sections, RenderRegionManager regions, Vec3 camera, float maxDistance)
            throws IllegalAccessException {
        Map<ChunkUpdateType, ArrayDeque<RenderSection>> queues = SodiumAccess.taskLists(sections);
        if (queues == null) {
            return;
        }
        double maxDistanceSq = (double) maxDistance * maxDistance;
        // What is queued already, per queue, once it is asked for: a queue can hold thousands of sections
        Map<ChunkUpdateType, ReferenceOpenHashSet<RenderSection>> known = new EnumMap<>(ChunkUpdateType.class);
        int queued = 0;
        int urgent = 0;
        for (RenderRegion region : regions.getLoadedRegions()) {
            double rx = region.getOriginX() - camera.x;
            double ry = region.getOriginY() - camera.y;
            double rz = region.getOriginZ() - camera.z;
            if (nearestDistanceSq(rx, ry, rz, rx + 128.0, ry + 64.0, rz + 128.0) > maxDistanceSq) {
                continue;
            }
            for (int index = 0; index < RenderRegion.REGION_SIZE; index++) {
                RenderSection section = region.getSection(index);
                if (section == null || section.isDisposed() || section.getBuildCancellationToken() != null) {
                    continue;
                }
                ChunkUpdateType type = section.getPendingUpdate();
                boolean isUrgent = type == ChunkUpdateType.IMPORTANT_REBUILD;
                if (type != ChunkUpdateType.INITIAL_BUILD && type != ChunkUpdateType.REBUILD && !(isUrgent && urgent < URGENT_BUILDS)) {
                    continue;
                }
                double sx = (section.getChunkX() << 4) - camera.x;
                double sy = (section.getChunkY() << 4) - camera.y;
                double sz = (section.getChunkZ() << 4) - camera.z;
                if (nearestDistanceSq(sx, sy, sz, sx + 16.0, sy + 16.0, sz + 16.0) > maxDistanceSq) {
                    continue;
                }
                ArrayDeque<RenderSection> queue = queues.get(type);
                if (queue != null && queue.size() < type.getMaximumQueueSize()
                        && known.computeIfAbsent(type, t -> new ReferenceOpenHashSet<>(queue)).add(section)) {
                    queue.add(section);
                    queued++;
                    urgent += isUrgent ? 1 : 0;
                }
            }
        }
        sectionsQueued = queued;
    }

    /** Squared horizontal distance from the origin to a box: the range is a column, like Embeddium's render distance. */
    static double nearestDistanceSq(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        double dx = Math.max(Math.max(minX, -maxX), 0.0);
        double dz = Math.max(Math.max(minZ, -maxZ), 0.0);
        return dx * dx + dz * dz;
    }

    /** Whether a box (relative to the capture origin) can be seen by a cube face: inside its four side planes and within range. */
    static boolean boxVisible(int face, double minX, double minY, double minZ, double maxX, double maxY, double maxZ, double maxDistanceSq) {
        return nearestDistanceSq(minX, minY, minZ, maxX, maxY, maxZ) <= maxDistanceSq && boxInFace(face, minX, minY, minZ, maxX, maxY, maxZ);
    }

    /** Whether a box (relative to the capture origin) is inside a cube face's four side planes. */
    static boolean boxInFace(int face, double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        int[] f = FORWARD[face];
        int[] r = RIGHT[face];
        int[] u = UP[face];
        return inside(f[0] - r[0], f[1] - r[1], f[2] - r[2], minX, minY, minZ, maxX, maxY, maxZ)
                && inside(f[0] + r[0], f[1] + r[1], f[2] + r[2], minX, minY, minZ, maxX, maxY, maxZ)
                && inside(f[0] - u[0], f[1] - u[1], f[2] - u[2], minX, minY, minZ, maxX, maxY, maxZ)
                && inside(f[0] + u[0], f[1] + u[1], f[2] + u[2], minX, minY, minZ, maxX, maxY, maxZ);
    }

    private static boolean inside(int nx, int ny, int nz, double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        double px = nx >= 0 ? maxX : minX;
        double py = ny >= 0 ? maxY : minY;
        double pz = nz >= 0 ? maxZ : minZ;
        return nx * px + ny * py + nz * pz >= 0.0;
    }

    /**
     * Writes the info texture: header, each face's capture origin relative to this frame's camera, and the projection
     * with the ranges (the far terrain's 0 when the faces drawn this frame hold none).
     */
    private static void writeInfo(Vec3 camera, float farInfoRange) {
        infoBuffer.clear();
        infoBuffer.put(CubeTextures.MAGIC).put(CubeTextures.PROTOCOL).put(faceSize).put(frameCounter % 4096);
        for (int face = 0; face < 6; face++) {
            if (faceFrame[face] < 0) {
                infoBuffer.put(0.0F).put(0.0F).put(0.0F).put(-1.0F);
            } else {
                infoBuffer.put((float) (faceOrigin[face][0] - camera.x))
                        .put((float) (faceOrigin[face][1] - camera.y))
                        .put((float) (faceOrigin[face][2] - camera.z))
                        .put(frameCounter - 1 - faceFrame[face]);
            }
        }
        infoBuffer.put(NEAR).put(lastFar).put(lastMaxDistance).put(farInfoRange);
        infoBuffer.flip();
        CubeTextures.INFO.writeRow(infoBuffer, CubeTextures.INFO_WIDTH);
    }
}
