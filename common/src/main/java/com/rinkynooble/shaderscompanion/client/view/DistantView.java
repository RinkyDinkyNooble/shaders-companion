package com.rinkynooble.shaderscompanion.client.view;

import com.rinkynooble.shaderscompanion.client.far.FarRenderer;
import com.rinkynooble.shaderscompanion.client.far.FarTerrain;
import com.rinkynooble.shaderscompanion.client.far.LayerGuest;
import com.rinkynooble.shaderscompanion.client.game.ClientCalls;
import com.rinkynooble.shaderscompanion.client.gl.Gl;
import com.rinkynooble.shaderscompanion.client.gl.GlState;
import com.rinkynooble.shaderscompanion.client.gl.Program;
import com.rinkynooble.shaderscompanion.client.gl.Shaders;
import com.rinkynooble.shaderscompanion.client.pack.Feature;
import com.rinkynooble.shaderscompanion.client.settings.Config;
import com.rinkynooble.shaderscompanion.client.world.Distant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL32C;

/**
 * Distant entities ({@link Distant}) in the far terrain's picture: their own renderers' vertices ({@link EntityCapture}),
 * collected after the world is drawn, for the next frame, and drawn into the far terrain's opaque layer with a program of
 * their own ({@code far_entity}). There far hills hide them, and the shader pack lights them with the land. Only those the
 * camera can see that cover a pixel or more; the farther ones' vertices are made anew every few frames and moved in
 * between. Render thread only.
 */
public final class DistantView {
    /** Render thread time a frame for drawing them anew; past it only kept vertices are used. */
    private static final long BUDGET_NANOS = 2_000_000L;
    /** Less high and wide than this many pixels, an entity isn't drawn. */
    private static final double LEAST_PIXELS = 1.0;
    /** What the camera may turn or move until the next frame, as a share of the distance. */
    private static final double SPARE = 0.1;

    private static final Feature feature = new Feature("Distant entities", DistantView::unlink);
    private static final EntityCapture capture = new EntityCapture();
    private static List<EntityCapture.Batch> batches = List.of();
    private static Vec3 collectedAt = Vec3.ZERO;
    private static Object collectedIn;
    /** The last frame's layer, which says what the camera saw; null when none was drawn since the last collection. */
    private static LayerGuest.Layers layers;
    private static Program program;
    private static int vertexArray;
    private static int buffer;
    private static int drawn;
    private static int quads;
    private static long nanos;

    private DistantView() {
    }

    /** Once, when the GL work of the client starts. */
    public static void init() {
        FarRenderer.guest = DistantView::draw;
    }

    // After the world

    /** Collects the vertices for the next frame's far terrain. */
    public static void collectAfterFrame(Camera camera, float partialTick) {
        LayerGuest.Layers seen = layers;
        layers = null;
        batches = List.of();
        drawn = 0;
        if (seen == null || !Config.ENABLED.get() || FarTerrain.drawMode() == FarTerrain.MODE_NONE) {
            return;
        }
        List<Distant.Stand> stands = Distant.stands.get();
        if (stands.isEmpty()) {
            return;
        }
        long start = System.nanoTime();
        feature.run(() -> collect(Minecraft.getInstance(), camera, partialTick, stands, seen));
        nanos = System.nanoTime() - start;
    }

    private static void collect(Minecraft mc, Camera camera, float partialTick, List<Distant.Stand> stands, LayerGuest.Layers seen) {
        Vec3 origin = ClientCalls.position(camera);
        FrustumIntersection frustum = new FrustumIntersection(new Matrix4f().set(seen.viewProjection()), false);
        List<EntityCapture.Placed> placed = new ArrayList<>();
        for (Distant.Stand stand : stands) {
            Entity entity = stand.entity();
            double distance = entity.position().distanceTo(origin);
            AABB box = EntityDraw.cullingBox(entity).move(-origin.x, -origin.y, -origin.z);
            double size = Math.max(box.getYsize(), Math.max(box.getXsize(), box.getZsize()));
            if (!(size * seen.pixels() / Math.max(distance, 1.0) >= LEAST_PIXELS) || !inSight(frustum, box.inflate(1.0 + distance * SPARE))) {
                continue;
            }
            boolean far = Math.hypot(entity.getX() - origin.x, entity.getZ() - origin.z) > seen.chunkRadius() + 16.0;
            placed.add(new EntityCapture.Placed(entity, stand.light(), far ? raise(stand.ground(), distance, seen.k()) : 0.0));
        }
        placed.sort(Comparator.comparingDouble(one -> one.entity().distanceToSqr(origin)));
        capture.begin(mc.level, true);
        if (placed.isEmpty()) {
            return;
        }
        capture.collect(mc, camera, partialTick, placed, BUDGET_NANOS);
        GlState saved = GlState.capture();
        try {
            if (vertexArray == 0) {
                buffer = GL15C.glGenBuffers();
                vertexArray = ViewRenderer.createEntityVertexArray(buffer);
            }
            batches = ViewRenderer.upload(capture, vertexArray, buffer);
        } finally {
            saved.restore();
        }
        drawn = capture.entitiesDrawn;
        collectedAt = origin;
        collectedIn = mc.level;
    }

    /** Whether the camera sees some of a box, by the sides of its view: the matrix has no usable near and far plane. */
    private static boolean inSight(FrustumIntersection frustum, AABB box) {
        int hit = frustum.intersectAab((float) box.minX, (float) box.minY, (float) box.minZ, (float) box.maxX, (float) box.maxY, (float) box.maxZ);
        return hit == FrustumIntersection.INSIDE || hit == FrustumIntersection.INTERSECT || hit == FrustumIntersection.PLANE_NZ || hit == FrustumIntersection.PLANE_PZ;
    }

    /**
     * How far something on the ground is raised to stand on the far terrain's: that is made of whole voxels, 2^L blocks at
     * level L, and flat ground reaches its voxel's top. 0 for what isn't on the ground (NaN).
     */
    static double raise(double ground, double distance, double k) {
        if (Double.isNaN(ground)) {
            return 0.0;
        }
        double voxel = Math.pow(2.0, Math.max(0.0, Math.floor(Math.log(Math.max(1.0, distance / k)) / Math.log(2.0))));
        // Places are sent in 32nds of a block: what stands a hair above its block's top stands on it
        return Math.max(0.0, Math.ceil((ground - 0.05) / voxel) * voxel - ground);
    }

    // In the far terrain's draw

    private static void draw(LayerGuest.Layers now) {
        layers = now;
        if (batches.isEmpty() || collectedIn != Minecraft.getInstance().level) {
            return;
        }
        feature.run(() -> drawInto(now));
    }

    private static void drawInto(LayerGuest.Layers now) {
        if (program == null) {
            String depth = now.logDepth() == 0.0F ? "" : "#define LOG_DEPTH\n";
            program = new Program("distant entities", Shaders.compile(GL20C.GL_VERTEX_SHADER, "far_entity.vsh", EntityVertices.DEFINES + depth),
                    Shaders.compile(GL20C.GL_FRAGMENT_SHADER, "far_entity.fsh", depth));
        }
        program.use();
        program.setMatrix("u_ViewProjection", now.viewProjection());
        program.set("u_Offset", (float) (collectedAt.x - now.cameraX()), (float) (collectedAt.y - now.cameraY()), (float) (collectedAt.z - now.cameraZ()));
        program.set("u_Jitter", now.jitterX(), now.jitterY());
        program.set("u_ViewZ", now.viewZ()[0], now.viewZ()[1], now.viewZ()[2], now.viewZ()[3]);
        program.set("u_K", now.k());
        program.set("u_LogDepth", now.logDepth());
        program.set("u_Near", now.near());
        program.set("u_DepthMapping", now.depthA(), now.depthB());
        program.set("u_FarNear", now.depthNear());
        program.set("u_Texture", 0);
        Gl.disableCull();
        // Overlay layers (eyes, armour, clothing) lie exactly on the model's surface
        Gl.depthFunc(now.logDepth() == 0.0F ? GL11C.GL_GEQUAL : GL11C.GL_LEQUAL);
        Gl.bindVertexArray(vertexArray);
        GameTexture.filterAsGame();
        quads = 0;
        GameTexture bound = null;
        int texture = 0;
        for (EntityCapture.Batch batch : batches) {
            if (!batch.texture().equals(bound)) {
                bound = batch.texture();
                texture = bound.glId();
                if (texture != 0) {
                    Gl.bindTexture(texture);
                }
            }
            if (texture != 0) {
                GL32C.glDrawElementsBaseVertex(GL11C.GL_TRIANGLES, batch.vertexCount() / 4 * 6, GL11C.GL_UNSIGNED_INT, 0L, batch.firstVertex());
                quads += batch.vertexCount() / 4;
            }
        }
    }

    /** Lets go of the world's entities and of the memory for their vertices. */
    private static void unlink() {
        batches = List.of();
        layers = null;
        collectedIn = null;
        drawn = 0;
        capture.forget();
        if (vertexArray != 0) {
            GL30C.glDeleteVertexArrays(vertexArray);
            GL15C.glDeleteBuffers(buffer);
            vertexArray = buffer = 0;
        }
    }

    /** The status line, or null where there are none. */
    public static String status() {
        String shown = Distant.status.get();
        if (shown == null) {
            return null;
        }
        String off = feature.off();
        return "Distant entities: " + shown + (batches.isEmpty() ? off != null && feature.failing() ? "; not drawn: " + off : "; none in sight"
                : String.format("; %d drawn (%d quads, %.2f ms)", drawn, quads, nanos / 1.0e6));
    }
}
