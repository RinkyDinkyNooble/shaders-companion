package com.rinkynooble.shaderscompanion.client.view;

import com.rinkynooble.shaderscompanion.client.game.ClientCalls;
import com.rinkynooble.shaderscompanion.client.gl.Gl;
import com.rinkynooble.shaderscompanion.client.gl.GlState;
import com.rinkynooble.shaderscompanion.client.gl.GpuMemory;
import com.rinkynooble.shaderscompanion.client.gl.Program;
import com.rinkynooble.shaderscompanion.client.gl.Shaders;
import com.rinkynooble.shaderscompanion.client.lamps.Lamp;
import com.rinkynooble.shaderscompanion.client.lamps.Lamps;
import com.rinkynooble.shaderscompanion.client.material.Foliage;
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
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL14C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL33C;
import org.lwjgl.system.MemoryUtil;

/**
 * Hands the lamps that shine ({@link Lamps}) to the shader pack (API.md, "Lamps"): where each is and how it shines, and its
 * shadow map, the depth of the blocks and entities in its beam, drawn anew each frame by {@link ViewRenderer}. That of a lamp
 * that shines all round holds six faces ({@link #face}). While no lamp shines nothing is drawn, and the shadow maps' memory is
 * freed. Render thread only.
 * <p>
 * A pack that reads {@code lamps_through} too gets the beams' maps from the shader loader's own shadow step, where that runs and
 * a class of the version's calls {@link #sunStep}: with swaying plants, and the glass and water before them.
 * <p>
 * One that reads {@code lamps_solid} gets each beam's map a second time, without plants: what it asks for the light on plants, so
 * that none bears another's outline.
 */
public final class LampView {
    /**
     * A beam the shadow step draws.
     *
     * @param held       whether whom the camera looks through holds it before their own eyes
     * @param axes       {@link LampView#axes}
     * @param projection the beam's, for what {@code axes} turned
     * @param seen       what stands in it (boxes relative to the camera)
     * @param x          its place in the shadow maps' texture, in pixels
     * @param solid      whether the pack reads the map without plants too
     */
    record Beam(boolean held, Vec3 place, float reach, Matrix4f axes, Matrix4f projection, BoxTest seen, int x, int y, boolean solid) {
    }

    /** What draws beams in the shadow step. */
    interface BeamDrawer {
        void draw(List<Beam> beams) throws Exception;
    }

    private static final int PROTOCOL = 1;
    private static final float MAGIC = 4248.0F;
    /** Pixels along a side of a lamp's shadow map. */
    static final int SIZE = 1024;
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

    private static final TextureDemand solidDemand = new TextureDemand();
    /** As {@link #SHADOW}, without plants, for the lamps that shine one way. */
    private static final CompanionTexture SOLID = new CompanionTexture(solidDemand, GL14C.GL_DEPTH_COMPONENT16, GL11C.GL_DEPTH_COMPONENT, GL11C.GL_UNSIGNED_SHORT,
            GL11C.GL_NEAREST);

    private static final TextureDemand sunDemand = new TextureDemand();
    /** The beams by the shadow step; an error there takes only that away. */
    private static final Feature sun = new Feature("Sun-Style Flashlights", LampView::dropBeams);
    private static final CompanionTexture THROUGH = new CompanionTexture(sunDemand, GL30C.GL_RGBA16UI, GL30C.GL_RGBA_INTEGER, GL11C.GL_UNSIGNED_SHORT, GL11C.GL_NEAREST);
    /** Those of this frame, until the shadow step has drawn them. */
    private static List<Beam> beams = List.of();
    /** Frames the shadow step may not have come for until the beams are drawn without it. */
    private static final int STEP_FRAMES = 2;
    private static int framesWithoutStep = STEP_FRAMES;
    private static Program copy;
    private static int copyArray;
    private static int copySampler;
    private static int copyFramebuffer;

    private static int framebuffer;
    private static int solidFramebuffer;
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
        names.flat(Foliage.TEXTURE_NAME, SOLID);
        names.flat("lamps_through", THROUGH);
    }

    /** At startup with the other textures (render thread). */
    public static void allocate() {
        INFO.allocate(TEXELS, ROWS);
        SHADOW.allocate(1, 1);
        SOLID.allocate(1, 1);
        THROUGH.allocate(1, 1);
    }

    /** Each frame before the world is drawn, after the cube and the mirror view, whose entities it shares. */
    public static void frame(Camera camera, float partialTick, Matrix4fc view) {
        seen = BoxTest.NONE;
        dropBeams();
        framesWithoutStep++;
        feature.frame(() -> work(Minecraft.getInstance(), camera, partialTick, view));
    }

    /** The shadow step of the shader loader has begun, and nothing is drawn in it yet: it draws this frame's beams. */
    static void sunStep(BeamDrawer drawer) {
        framesWithoutStep = 0;
        List<Beam> now = beams;
        dropBeams();
        if (!now.isEmpty()) {
            sun.run(() -> drawer.draw(now));
        }
    }

    /** The shadow step has begun, in a world without a sky: true if it has nothing to draw there, as no beam shines. */
    static boolean sunStepIdle() {
        if (!feature.linked() || !sunDemand.wanted() || !beams.isEmpty()) {
            return false;
        }
        // It would have come
        framesWithoutStep = 0;
        return true;
    }

    private static void dropBeams() {
        beams = List.of();
    }

    /** Whether the shadow step draws the beams: the pack reads what it gives, and the step runs. */
    private static boolean bySunStep() {
        return sunDemand.update() && framesWithoutStep <= STEP_FRAMES && !sun.failing();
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
        boolean bySun = bySunStep();
        boolean solid = solidDemand.update();
        if (solid) {
            // Before a lamp shines: a large modpack's block states take a moment
            LampPlants.update();
        } else {
            // A pack without it was loaded
            SOLID.allocate(1, 1);
        }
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
            draw(mc, ClientCalls.position(camera), terrain, shining, bySun, solid);
        } finally {
            saved.restore();
            nanos = System.nanoTime() - start;
        }
    }

    private static void draw(Minecraft mc, Vec3 camera, SodiumTerrain terrain, List<Lamps.Shining> shining, boolean bySun, boolean solid)
            throws IllegalAccessException {
        ViewRenderer.ensureResources();
        List<Lamps.Shining> here = shining.stream().filter(one -> !bySun || !one.lamp().look().cone()).toList();
        if (!CubeView.cubeLinked() && !here.isEmpty()) {
            // Behind the player only what was in sight before is built, unless the cube has it built
            double farthest = 0.0;
            for (Lamps.Shining one : here) {
                farthest = Math.max(farthest, one.lamp().look().reach() + new Vec3(one.lamp().x(), one.lamp().y(), one.lamp().z()).distanceTo(camera));
            }
            terrain.build(camera, (float) Math.min(farthest, mc.options.getEffectiveRenderDistance() * 16.0));
        }
        ensureMaps(shining.size() > 1 ? 2 : 1);
        if (solid) {
            ensureSolid();
        }
        if (bySun) {
            ensureThrough();
        }
        CubeView.placeEntities(mc, camera);
        float[] info = new float[ROWS * TEXELS * 4];
        BoxTest lit = BoxTest.NONE;
        List<Beam> forStep = new ArrayList<>();
        Gl.bindFramebuffer(GL30C.GL_FRAMEBUFFER, framebuffer);
        ViewRenderer.beginShadows();
        for (int i = 0; i < shining.size(); i++) {
            Lamps.Shining one = shining.get(i);
            int row = (i + 1) * TEXELS * 4;
            int x = i % across * SIZE;
            int y = i / across * SIZE;
            if (!here.contains(one)) {
                forStep.add(beam(one, camera, info, row, x, y, solid));
                continue;
            }
            tile(x, y, SIZE, SIZE);
            GL30C.glClearBufferfv(GL11C.GL_DEPTH, 0, new float[]{1.0F});
            if (one.lamp().look().cone()) {
                lit = lit.or(drawBeam(one, camera, terrain, info, row, solid ? () -> copySolid(x, y) : null));
                continue;
            }
            if (solid) {
                // Its tile there holds nothing
                Gl.bindFramebuffer(GL30C.GL_FRAMEBUFFER, solidFramebuffer);
                GL30C.glClearBufferfv(GL11C.GL_DEPTH, 0, new float[]{1.0F});
                Gl.bindFramebuffer(GL30C.GL_FRAMEBUFFER, framebuffer);
            }
            lit = lit.or(drawRound(one, camera, terrain, info, row, x, y));
        }
        info[5] = bySun ? 1.0F : 0.0F;
        info[6] = solid ? 1.0F : 0.0F;
        write(info, shining.size());
        seen = lit;
        beams = forStep;
    }

    /** A beam for the shadow step, and its row. */
    private static Beam beam(Lamps.Shining one, Vec3 camera, float[] info, int row, int x, int y, boolean solid) {
        Lamp lamp = one.lamp();
        Vec3 place = new Vec3(lamp.x(), lamp.y(), lamp.z());
        float reach = lamp.look().reach();
        double half = Math.toRadians(lamp.look().angle() + MARGIN);
        Matrix4f axes = axes(lamp);
        Matrix4f projection = new Matrix4f().setPerspective((float) (2.0 * half), 1.0F, NEAR, reach);
        beamRow(info, row, one, camera, axes, (float) Math.tan(half));
        return new Beam(lamp.held(), place, reach, axes, projection, inside(new Matrix4f(projection).mul(axes), place, camera), x, y, solid);
    }

    /**
     * The shadow map of a beam and its row; what stands in the beam now or, as the camera turns, in the next frame.
     *
     * @param beforePlants run once all but the plants is in the map (null: they are drawn with the rest)
     */
    private static BoxTest drawBeam(Lamps.Shining one, Vec3 camera, SodiumTerrain terrain, float[] info, int row, Runnable beforePlants)
            throws IllegalAccessException {
        Lamp lamp = one.lamp();
        Vec3 place = new Vec3(lamp.x(), lamp.y(), lamp.z());
        float reach = lamp.look().reach();
        double half = Math.toRadians(lamp.look().angle() + MARGIN);
        float tangent = (float) Math.tan(half);
        Matrix4f axes = axes(lamp);
        Matrix4f matrix = new Matrix4f().setPerspective((float) (2.0 * half), 1.0F, NEAR, reach).mul(axes);
        ViewRenderer.drawShadow(matrix, inside(matrix, place, camera), camera, place, terrain, reach, beforePlants);
        beamRow(info, row, one, camera, axes, tangent);
        double wider = Math.min(half + Math.toRadians(TURN), Math.toRadians(85.0));
        return inside(new Matrix4f().setPerspective((float) (2.0 * wider), 1.0F, NEAR, reach).mul(axes), place, camera);
    }

    /** A tile of the shadow maps' texture as it is now, into the same tile of the one without plants. */
    private static void copySolid(int x, int y) {
        Gl.bindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, solidFramebuffer);
        GL30C.glBlitFramebuffer(x, y, x + SIZE, y + SIZE, x, y, x + SIZE, y + SIZE, GL11C.GL_DEPTH_BUFFER_BIT, GL11C.GL_NEAREST);
        Gl.bindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, framebuffer);
    }

    private static void beamRow(float[] info, int row, Lamps.Shining one, Vec3 camera, Matrix4f axes, float tangent) {
        row(info, row, one, camera, new Vector3f(axes.m00() / tangent, axes.m10() / tangent, axes.m20() / tangent),
                new Vector3f(axes.m01() / tangent, axes.m11() / tangent, axes.m21() / tangent), tangent);
    }

    /** The six faces of a lamp that shines all round, in its shadow map at x, y, and its row; what is within its reach. */
    private static BoxTest drawRound(Lamps.Shining one, Vec3 camera, SodiumTerrain terrain, float[] info, int row, int x, int y) throws IllegalAccessException {
        Lamp lamp = one.lamp();
        Vec3 place = new Vec3(lamp.x(), lamp.y(), lamp.z());
        float reach = lamp.look().reach();
        for (int face = 0; face < 6; face++) {
            Matrix4f matrix = face(face, reach);
            tile(x + face % 2 * FACE_WIDTH, y + face / 2 * FACE_HEIGHT, FACE_WIDTH, FACE_HEIGHT);
            ViewRenderer.drawShadow(matrix, inside(matrix, place, camera), camera, place, terrain, reach, null);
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

    /**
     * Writes the info texture: the head (magic, protocol, lamps, the maps' side; maps side by side, whether the beams' maps are the
     * shadow step's, whether they are there without plants too) before the lamps' rows.
     */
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
        attach(framebuffer, SHADOW);
        across = wanted;
    }

    /** The texture of the maps without plants, as large as theirs, and its framebuffer. */
    private static void ensureSolid() {
        if (SOLID.width() == SHADOW.width()) {
            return;
        }
        int side = SHADOW.width();
        GpuMemory.allocate("the lamps' shadows without plants", 2L * side * side, () -> SOLID.allocate(side, side));
        if (solidFramebuffer == 0) {
            solidFramebuffer = GL30C.glGenFramebuffers();
        }
        attach(solidFramebuffer, SOLID);
    }

    /** Makes a depth texture all that a framebuffer draws into. */
    private static void attach(int target, CompanionTexture depth) {
        Gl.bindFramebuffer(GL30C.GL_FRAMEBUFFER, target);
        GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_DEPTH_ATTACHMENT, GL11C.GL_TEXTURE_2D, depth.glId(), 0);
        GL11C.glDrawBuffer(GL11C.GL_NONE);
        GL11C.glReadBuffer(GL11C.GL_NONE);
        int status = GL30C.glCheckFramebufferStatus(GL30C.GL_FRAMEBUFFER);
        if (status != GL30C.GL_FRAMEBUFFER_COMPLETE) {
            throw new IllegalStateException("the lamps' framebuffer is incomplete: 0x" + Integer.toHexString(status));
        }
    }

    /** The texture of what lies before the beams' maps, as large as theirs, and the framebuffer with both. */
    private static void ensureThrough() {
        if (THROUGH.width() == SHADOW.width() && copyFramebuffer != 0) {
            return;
        }
        int side = SHADOW.width();
        GpuMemory.allocate("glass and water in the flashlights' beams", 8L * side * side, () -> THROUGH.allocate(side, side));
        if (copyFramebuffer == 0) {
            copyFramebuffer = GL30C.glGenFramebuffers();
        }
        Gl.bindFramebuffer(GL30C.GL_FRAMEBUFFER, copyFramebuffer);
        GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_DEPTH_ATTACHMENT, GL11C.GL_TEXTURE_2D, SHADOW.glId(), 0);
        GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0, GL11C.GL_TEXTURE_2D, THROUGH.glId(), 0);
        int status = GL30C.glCheckFramebufferStatus(GL30C.GL_FRAMEBUFFER);
        if (status != GL30C.GL_FRAMEBUFFER_COMPLETE) {
            throw new IllegalStateException("the beams' framebuffer is incomplete: 0x" + Integer.toHexString(status));
        }
    }

    /**
     * Takes a beam's picture out of the shadow map it was drawn into: what is solid lies in the upper right quarter of
     * {@code quarter} x {@code quarter} pixels, what is glass left of it, water below it, as ABZA Shader draws the sun's. Plants
     * lie in the lower left one if the pack keeps them apart.
     */
    static void keep(Beam beam, int depth, int color, int quarter) {
        GlState saved = GlState.capture();
        try {
            if (copy == null) {
                copy = new Program("the beams' maps", Shaders.compile(GL20C.GL_VERTEX_SHADER, "far_overlay.vsh"), Shaders.compile(GL20C.GL_FRAGMENT_SHADER, "lamp_keep.fsh"));
                copyArray = GL30C.glGenVertexArrays();
                // The shadow map's own settings compare
                copySampler = GL33C.glGenSamplers();
                GL33C.glSamplerParameteri(copySampler, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_NEAREST);
                GL33C.glSamplerParameteri(copySampler, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_NEAREST);
            }
            tile(beam.x(), beam.y(), SIZE, SIZE);
            Gl.enableScissorTest();
            Gl.disableBlend();
            Gl.disableCull();
            Gl.disableStencilTest();
            Gl.colorMask(true, true, true, true);
            Gl.enableDepthTest();
            Gl.depthFunc(GL11C.GL_ALWAYS);
            Gl.depthMask(true);
            copy.use();
            copy.set("u_Tile", beam.x(), beam.y(), SIZE);
            copy.set("u_Quarter", quarter);
            copy.set("u_Near", NEAR);
            copy.set("u_Reach", beam.reach());
            Gl.bindVertexArray(copyArray);
            // Unit 1 is Minecraft's: left as it was, past its record
            GL13C.glActiveTexture(GL13C.GL_TEXTURE1);
            int texture = GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D);
            int sampler = GL11C.glGetInteger(GL33C.GL_SAMPLER_BINDING);
            GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, color);
            GL33C.glBindSampler(1, copySampler);
            GL13C.glActiveTexture(GL13C.GL_TEXTURE0);
            Gl.bindTexture(depth);
            GL33C.glBindSampler(0, copySampler);
            try {
                if (beam.solid()) {
                    // A depth texture of its own takes a draw of its own
                    Gl.bindFramebuffer(GL30C.GL_FRAMEBUFFER, solidFramebuffer);
                    copy.set("u_Solid", 1);
                    GL11C.glDrawArrays(GL11C.GL_TRIANGLES, 0, 3);
                }
                Gl.bindFramebuffer(GL30C.GL_FRAMEBUFFER, copyFramebuffer);
                copy.set("u_Solid", 0);
                GL11C.glDrawArrays(GL11C.GL_TRIANGLES, 0, 3);
            } finally {
                GL33C.glBindSampler(0, 0);
                GL13C.glActiveTexture(GL13C.GL_TEXTURE1);
                GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, texture);
                GL33C.glBindSampler(1, sampler);
                GL13C.glActiveTexture(GL13C.GL_TEXTURE0);
            }
        } finally {
            saved.restore();
        }
    }

    private static void free() {
        across = 0;
        SHADOW.allocate(1, 1);
        SOLID.allocate(1, 1);
        THROUGH.allocate(1, 1);
        CubeView.lampsIdle();
    }

    /** The info says there are no lamps, not even that they are kept, and the shadow maps' memory goes. */
    private static void unlink() {
        seen = BoxTest.NONE;
        dropBeams();
        sunDemand.reset();
        solidDemand.reset();
        emptyWritten = false;
        upload(new float[ROWS * TEXELS * 4]);
        free();
        Lamps.forget();
    }

    /** For the debug overlay and the status command. */
    public static String status() {
        if (feature.off() != null) {
            return feature.off();
        }
        String beamsBy = !sunDemand.wanted() ? "" : sun.failing() ? ", sun-style " + sun.off() : framesWithoutStep <= STEP_FRAMES ? ", sun-style" : ", sun-style without the shadow step";
        return Lamps.status() + beamsBy + (seen == BoxTest.NONE ? "" : String.format(Locale.ROOT, " (%.2f ms)", nanos / 1.0e6));
    }

    /** {@code /shaderscompanion lights status}. */
    public static List<String> statusLines() {
        List<String> lines = new ArrayList<>(List.of("Lamps: " + status()));
        if (feature.linked() && solidDemand.wanted()) {
            lines.add("Shadow maps without plants (lamps_solid): " + LampPlants.status());
        }
        lines.addAll(Lamps.statusLines());
        return lines;
    }
}
