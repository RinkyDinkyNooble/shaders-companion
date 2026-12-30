package com.rinkynooble.shaderscompanion.client.view;

import com.rinkynooble.shaderscompanion.client.game.ClientCalls;
import com.rinkynooble.shaderscompanion.client.gl.Gl;
import com.rinkynooble.shaderscompanion.client.gl.GlState;
import com.rinkynooble.shaderscompanion.client.gl.GpuMemory;
import com.rinkynooble.shaderscompanion.client.lamps.Lamp;
import com.rinkynooble.shaderscompanion.client.lamps.Lamps;
import com.rinkynooble.shaderscompanion.client.pack.CompanionTexture;
import com.rinkynooble.shaderscompanion.client.pack.Feature;
import com.rinkynooble.shaderscompanion.client.pack.TextureDemand;
import com.rinkynooble.shaderscompanion.client.pack.TextureNames;
import com.rinkynooble.shaderscompanion.client.settings.Config;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL14C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.system.MemoryUtil;

/**
 * Hands the lamps that shine ({@link Lamps}) to the shader pack (API.md, "Lamps"): where each is and how it shines, and its
 * shadow map, the depth of the blocks and entities in its beam, drawn anew each frame by {@link ViewRenderer}. That of a lamp
 * that shines all round holds six faces ({@link #face}). While no lamp shines nothing is drawn, and the shadow maps' memory is
 * freed. Render thread only.
 */
public final class LampView {
    private static final int PROTOCOL = 1;
    private static final float MAGIC = 4248.0F;
    /** Pixels along a side of a lamp's shadow map. */
    private static final int SIZE = 1024;
    /** The info texture: a row for the head and one for each of the four lamps. */
    private static final int TEXELS = 5;
    private static final int ROWS = 5;
    private static final float NEAR = 0.05F;
    /** The six faces of a lamp that shines all round lie two side by side in its shadow map, three rows of them. */
    private static final int FACE_WIDTH = SIZE / 2;
    private static final int FACE_HEIGHT = SIZE / 3;
    /** The tangent of half of what a face shows: the 45 degrees to its neighbours, and 3 texels more for the filter there. */
    private static final float FACE_TANGENT = 1.0F / (1.0F - 6.0F / FACE_HEIGHT);
    /** Degrees the shadow map shows past the beam's edge, for the filter there. */
    private static final double MARGIN = 1.0;
    /** Degrees the camera may turn until the next frame, for which entities are collected in this one. */
    private static final double TURN = 15.0;
    /** How far from the camera mobs still cast a lamp's shadow (blocks). */
    static final double ENTITY_DISTANCE = 96.0;
    /** Seconds without a lamp after which the shadow maps' memory is freed: longer than between the shots of a fight. */
    private static final double IDLE_SECONDS = 30.0;

    private static final TextureDemand demand = new TextureDemand();
    private static final Feature feature = new Feature("Lamps", Config.LIGHTS, demand, LampView::unlink);
    private static final CompanionTexture INFO = new CompanionTexture(demand, GL30C.GL_RGBA32F, GL11C.GL_RGBA, GL11C.GL_FLOAT, GL11C.GL_NEAREST);
    private static final CompanionTexture SHADOW = new CompanionTexture(demand, GL14C.GL_DEPTH_COMPONENT16, GL11C.GL_DEPTH_COMPONENT, GL11C.GL_UNSIGNED_SHORT,
            GL11C.GL_NEAREST);

    private static int framebuffer;
    /** Shadow maps side by side in the texture: 0 (it is one texel), 1 or 2. */
    private static int across;
    /** When a lamp shone last ({@link System#nanoTime}). */
    private static long shone;
    private static boolean emptyWritten;
    /** What stands in this frame's beams (boxes relative to the camera), for the entities collected after it. */
    private static BoxTest seen = BoxTest.NONE;
    private static FloatBuffer rows;
    private static long nanos;

    private LampView() {
    }

    /** Names the textures for shader packs (no GL work). */
    public static void name(TextureNames names) {
        names.flat("lamps_info", INFO);
        names.flat("lamps_shadow", SHADOW);
    }

    /** At startup with the other textures (render thread). */
    public static void allocate() {
        INFO.allocate(TEXELS, ROWS);
        SHADOW.allocate(1, 1);
    }

    /** Each frame before the world is drawn, after the cube and the mirror view, whose entities it shares. */
    public static void frame(Camera camera, float partialTick, Matrix4fc view) {
        seen = BoxTest.NONE;
        feature.frame(() -> work(Minecraft.getInstance(), camera, partialTick, view));
    }

    /** What stands in the beams, or {@link BoxTest#NONE} while no lamp shines. */
    static BoxTest seen() {
        return seen;
    }

    private static void work(Minecraft mc, Camera camera, float partialTick, Matrix4fc view) throws IllegalAccessException {
        SodiumTerrain terrain = SodiumTerrain.current();
        String problem = terrain == null ? "the chunk renderer has no world yet" : terrain.problem();
        if (problem != null) {
            feature.stop(problem);
            return;
        }
        List<Lamps.Shining> shining = Lamps.frame(mc, camera, partialTick, view);
        feature.link();
        if (shining.isEmpty()) {
            if (!emptyWritten) {
                write(new float[ROWS * TEXELS * 4], 0);
                emptyWritten = true;
            }
            if (across > 0 && (System.nanoTime() - shone) / 1.0e9 > IDLE_SECONDS) {
                free();
            }
            return;
        }
        emptyWritten = false;
        long start = System.nanoTime();
        shone = start;
        GlState saved = GlState.capture();
        try {
            draw(mc, ClientCalls.position(camera), terrain, shining);
        } finally {
            saved.restore();
            nanos = System.nanoTime() - start;
        }
    }

    private static void draw(Minecraft mc, Vec3 camera, SodiumTerrain terrain, List<Lamps.Shining> shining) throws IllegalAccessException {
        ViewRenderer.ensureResources();
        if (!CubeView.cubeLinked()) {
            // Behind the player only what was in sight before is built, unless the cube has it built
            double farthest = 0.0;
            for (Lamps.Shining one : shining) {
                farthest = Math.max(farthest, one.lamp().look().reach() + new Vec3(one.lamp().x(), one.lamp().y(), one.lamp().z()).distanceTo(camera));
            }
            terrain.build(camera, (float) Math.min(farthest, mc.options.getEffectiveRenderDistance() * 16.0));
        }
        ensureMaps(shining.size() > 1 ? 2 : 1);
        CubeView.placeEntities(mc, camera);
        float[] info = new float[ROWS * TEXELS * 4];
        BoxTest lit = BoxTest.NONE;
        Gl.bindFramebuffer(GL30C.GL_FRAMEBUFFER, framebuffer);
        ViewRenderer.beginShadows();
        for (int i = 0; i < shining.size(); i++) {
            Lamps.Shining one = shining.get(i);
            int row = (i + 1) * TEXELS * 4;
            int x = i % across * SIZE;
            int y = i / across * SIZE;
            tile(x, y, SIZE, SIZE);
            GL30C.glClearBufferfv(GL11C.GL_DEPTH, 0, new float[]{1.0F});
            lit = lit.or(one.lamp().look().cone() ? drawBeam(one, camera, terrain, info, row) : drawRound(one, camera, terrain, info, row, x, y));
        }
        write(info, shining.size());
        seen = lit;
    }

    /** The shadow map of a beam and its row; what stands in the beam now or, as the camera turns, in the next frame. */
    private static BoxTest drawBeam(Lamps.Shining one, Vec3 camera, SodiumTerrain terrain, float[] info, int row) throws IllegalAccessException {
        Lamp lamp = one.lamp();
        Vec3 place = new Vec3(lamp.x(), lamp.y(), lamp.z());
        float reach = lamp.look().reach();
        double half = Math.toRadians(lamp.look().angle() + MARGIN);
        float tangent = (float) Math.tan(half);
        Matrix4f axes = axes(lamp);
        Matrix4f matrix = new Matrix4f().setPerspective((float) (2.0 * half), 1.0F, NEAR, reach).mul(axes);
        ViewRenderer.drawShadow(matrix, inside(matrix, place, camera), camera, place, terrain, reach);
        row(info, row, one, camera, new Vector3f(axes.m00() / tangent, axes.m10() / tangent, axes.m20() / tangent),
                new Vector3f(axes.m01() / tangent, axes.m11() / tangent, axes.m21() / tangent), tangent);
        double wider = Math.min(half + Math.toRadians(TURN), Math.toRadians(85.0));
        return inside(new Matrix4f().setPerspective((float) (2.0 * wider), 1.0F, NEAR, reach).mul(axes), place, camera);
    }

    /** The six faces of a lamp that shines all round, in its shadow map at x, y, and its row; what is within its reach. */
    private static BoxTest drawRound(Lamps.Shining one, Vec3 camera, SodiumTerrain terrain, float[] info, int row, int x, int y) throws IllegalAccessException {
        Lamp lamp = one.lamp();
        Vec3 place = new Vec3(lamp.x(), lamp.y(), lamp.z());
        float reach = lamp.look().reach();
        for (int face = 0; face < 6; face++) {
            Matrix4f matrix = face(face, reach);
            tile(x + face % 2 * FACE_WIDTH, y + face / 2 * FACE_HEIGHT, FACE_WIDTH, FACE_HEIGHT);
            ViewRenderer.drawShadow(matrix, inside(matrix, place, camera), camera, place, terrain, reach);
        }
        row(info, row, one, camera, new Vector3f(lamp.flash() ? 1.0F : 0.0F, 0.0F, 0.0F), new Vector3f(), FACE_TANGENT);
        return around(place, camera, reach);
    }

    private static void tile(int x, int y, int width, int height) {
        Gl.viewport(x, y, width, height);
        Gl.scissorBox(x, y, width, height);
    }

    /**
     * What a face of a lamp that shines all round is drawn with, for positions relative to the lamp: 0 to 5 look along x, -x, y,
     * -y, z and -z. Across a face runs z on the first two and x on the others, up it y, but z on those along y; none is turned
     * round, so the pack finds a point's place from its coordinates alone.
     */
    static Matrix4f face(int face, float reach) {
        int along = face / 2;
        float sign = face % 2 == 0 ? 1.0F : -1.0F;
        // Its rows: across, up, and against the direction it looks in
        Matrix4f axes = new Matrix4f().zero().m33(1.0F);
        axes.setRowColumn(0, along == 0 ? 2 : 0, 1.0F).setRowColumn(1, along == 1 ? 2 : 1, 1.0F).setRowColumn(2, along, -sign);
        return new Matrix4f().setPerspective((float) (2.0 * Math.atan(FACE_TANGENT)), 1.0F, NEAR, reach).mul(axes);
    }

    /** The lamp's own axes, for positions relative to it: x and y across the beam, -z along it. */
    static Matrix4f axes(Lamp lamp) {
        // Upright but for a beam that points nearly straight up or down
        boolean steep = Math.abs(lamp.dy()) > 0.99F;
        return new Matrix4f().setLookAt(0.0F, 0.0F, 0.0F, lamp.dx(), lamp.dy(), lamp.dz(), steep ? 1.0F : 0.0F, steep ? 0.0F : 1.0F, 0.0F);
    }

    /** Which boxes, relative to the camera, what is drawn with this matrix from the lamp's place can meet. */
    private static BoxTest inside(Matrix4f matrix, Vec3 place, Vec3 camera) {
        FrustumIntersection frustum = new FrustumIntersection(new Matrix4f(matrix).translate((float) (camera.x - place.x), (float) (camera.y - place.y),
                (float) (camera.z - place.z)));
        return (minX, minY, minZ, maxX, maxY, maxZ) -> frustum.testAab((float) minX, (float) minY, (float) minZ, (float) maxX, (float) maxY, (float) maxZ);
    }

    /** Which boxes, relative to the camera, are within a lamp's reach on any side. */
    private static BoxTest around(Vec3 place, Vec3 camera, float reach) {
        double x = place.x - camera.x;
        double y = place.y - camera.y;
        double z = place.z - camera.z;
        return (minX, minY, minZ, maxX, maxY, maxZ) -> maxX > x - reach && minX < x + reach && maxY > y - reach && minY < y + reach && maxZ > z - reach
                && minZ < z + reach;
    }

    /**
     * A lamp's row of the info texture: its place relative to the camera and its reach; its direction and the cosine of its
     * angle; its colour at full strength and the cosine of its core; {@code right} with whether the player holds it before
     * their eyes, and {@code up} with the tangent of what the map shows. For a beam those are the directions along the shadow
     * map's x and y, each over that tangent. One that shines all round has no direction, the cosine of 180 degrees for both
     * angles, and in {@code right} whether it is a flash.
     */
    private static void row(float[] info, int at, Lamps.Shining one, Vec3 camera, Vector3f right, Vector3f up, float tangent) {
        Lamp lamp = one.lamp();
        boolean cone = lamp.look().cone();
        float[] color = lamp.look().color();
        float strength = lamp.look().strength() * one.share();
        float[] row = {
                (float) (lamp.x() - camera.x), (float) (lamp.y() - camera.y), (float) (lamp.z() - camera.z), lamp.look().reach(),
                lamp.dx(), lamp.dy(), lamp.dz(), cone ? (float) Math.cos(Math.toRadians(lamp.look().angle())) : -1.0F,
                color[0] * strength, color[1] * strength, color[2] * strength, cone ? (float) Math.cos(Math.toRadians(lamp.look().core())) : -1.0F,
                right.x, right.y, right.z, lamp.held() ? 1.0F : 0.0F,
                up.x, up.y, up.z, tangent
        };
        System.arraycopy(row, 0, info, at, row.length);
    }

    /** Writes the info texture: the head (magic, protocol, lamps, the maps' side; maps side by side) before the lamps' rows. */
    private static void write(float[] info, int count) {
        info[0] = MAGIC;
        info[1] = PROTOCOL;
        info[2] = count;
        info[3] = SIZE;
        info[4] = across;
        upload(info);
    }

    private static void upload(float[] info) {
        if (rows == null) {
            rows = MemoryUtil.memAllocFloat(ROWS * TEXELS * 4);
        }
        rows.clear();
        rows.put(info).flip();
        INFO.writeRows(rows, TEXELS, ROWS);
    }

    /** The shadow maps' texture with this many maps along a side, or more, and its framebuffer. */
    private static void ensureMaps(int wanted) {
        if (across >= wanted) {
            return;
        }
        int side = wanted * SIZE;
        GpuMemory.allocate("the lamps' shadows", 2L * side * side, () -> SHADOW.allocate(side, side));
        if (framebuffer == 0) {
            framebuffer = GL30C.glGenFramebuffers();
        }
        Gl.bindFramebuffer(GL30C.GL_FRAMEBUFFER, framebuffer);
        GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_DEPTH_ATTACHMENT, GL11C.GL_TEXTURE_2D, SHADOW.glId(), 0);
        GL11C.glDrawBuffer(GL11C.GL_NONE);
        GL11C.glReadBuffer(GL11C.GL_NONE);
        int status = GL30C.glCheckFramebufferStatus(GL30C.GL_FRAMEBUFFER);
        if (status != GL30C.GL_FRAMEBUFFER_COMPLETE) {
            throw new IllegalStateException("the lamps' framebuffer is incomplete: 0x" + Integer.toHexString(status));
        }
        across = wanted;
    }

    private static void free() {
        across = 0;
        SHADOW.allocate(1, 1);
        CubeView.lampsIdle();
    }

    /** The info says there are no lamps, not even that they are kept, and the shadow maps' memory goes. */
    private static void unlink() {
        seen = BoxTest.NONE;
        emptyWritten = false;
        upload(new float[ROWS * TEXELS * 4]);
        free();
        Lamps.forget();
    }

    /** For the debug overlay and the status command. */
    public static String status() {
        return feature.off() != null ? feature.off() : Lamps.status() + (seen == BoxTest.NONE ? "" : String.format(Locale.ROOT, " (%.2f ms)", nanos / 1.0e6));
    }

    /** {@code /shaderscompanion lights status}. */
    public static List<String> statusLines() {
        List<String> lines = new ArrayList<>(List.of("Lamps: " + status()));
        lines.addAll(Lamps.statusLines());
        return lines;
    }
}
