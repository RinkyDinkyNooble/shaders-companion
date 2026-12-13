package com.rinkynooble.shaderscompanion.client.far;

import com.mojang.blaze3d.systems.RenderSystem;
import com.rinkynooble.shaderscompanion.client.Config;
import com.rinkynooble.shaderscompanion.client.FarTextures;
import com.rinkynooble.shaderscompanion.client.StagingRing;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import net.irisshaders.iris.shadows.ShadowRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL31C;
import org.lwjgl.opengl.GL42C;
import org.lwjgl.opengl.GL43C;
import org.lwjgl.opengl.GL45C;
import org.lwjgl.opengl.GLDebugMessageCallback;

/**
 * A check by hand of what the far terrain does on the GPU, without the game: a made-up land ({@link SceneLand}), meshed
 * and drawn by the mod's own classes in a hidden window ({@code gradlew :mc1_20_1:forge:farScene}; about a minute, the GPU
 * for a few seconds of it). The pictures must be the same in all the ways that mustn't matter: with the GL state another
 * mod left behind, after another world, without a draw count from the GPU or a mapped upload ring, with the geometry
 * buffer full and its meshes moved about. And they must be those of the reference ({@link ScenePictures}).
 * <p>
 * Arguments: the folder for the pictures; then {@code save} to make the reference anew, or {@code same <folder>}: the first
 * time the pictures are kept there, from then on compared with them byte for byte, for a change that should change none.
 */
public final class FarScene {
    static final int RENDER_DISTANCE = 5;
    private static final double K = 64;

    private static final ScenePictures check = new ScenePictures();
    private static long window;

    private FarScene() {
    }

    /** Where a picture is taken from, and which way it looks. */
    record Camera(double x, double y, double z, float dx, float dy, float dz) {
        FarCamera far() {
            // The nodes inside the chunk terrain too, for the shadow map
            return new FarCamera(x, y, z, K, ScenePictures.FAR_RANGE, RENDER_DISTANCE, true, 0, 1L << 40);
        }

        Matrix4f view() {
            return new Matrix4f().lookAlong(dx, dy, dz, 0, 1, 0);
        }
    }

    private static final Camera HILLS = new Camera(137.3, 106.4, -212.8, -0.5f, -0.25f, 0.85f);
    private static final Camera HIGHWAY = new Camera(160.2, 92.7, -120.4, 1, -0.03f, 0.2f);
    private static final Camera TUNNEL = new Camera(66.4, 52.1, -228.3, 1, 0, 0.02f);

    /** Colours that tell the states and their faces apart. */
    private static final class Colours implements ColourTable.Game {
        @Override
        public int[] faces(BlockState state) {
            int id = SceneLand.id(state);
            int[] out = new int[7];
            for (int f = 0; f < 6; f++) {
                out[f] = (id == SceneLand.WATER ? 0xA0 : id == SceneLand.GLASS ? 0x50 : 0xFF) << 24 | id * 0x1B2537 + f * 0x060903 & 0xFFFFFF;
            }
            out[6] = id == SceneLand.GRASS_BLOCK ? BlockTints.GRASS << 2 : id == SceneLand.LEAVES ? 0xAAA : id == SceneLand.WATER ? 0xFFF : id == SceneLand.GLASS ? 7 << 12 : 0;
            return out;
        }

        @Override
        public int propertyId(BlockState state) {
            return SceneLand.id(state) + 100;
        }

        @Override
        public int[] biome(String name) {
            return name.endsWith("2") ? new int[]{0xFF30C0C0, 0xFF20A0B0, 0xFFC08060} : new int[]{0xFF59BD91, 0xFF2FAB77, 0xFFE4763F};
        }
    }

    private static FarGpuBuffers newBuffers() throws Exception {
        BiomeIds biomes = new BiomeIds();
        biomes.load(List.of("#unknown", "scene:1", "scene:2"));
        StateIds states = SceneLand.states();
        ColourTable table = new ColourTable(new Colours(), System::nanoTime);
        table.begin(states, biomes);
        while (table.resolved() < states.size()) {
            table.frame();
        }
        FarGpuBuffers buffers = new FarGpuBuffers(table);
        set(FarRenderer.class, null, "buffers", buffers);
        return buffers;
    }

    private static void upload(FarGpuBuffers buffers, Long2ObjectOpenHashMap<NodeMesh> meshes) {
        for (long key : meshes.keySet()) {
            buffers.markDirty(key);
        }
        uploadDirty(buffers, meshes);
    }

    private static void uploadDirty(FarGpuBuffers buffers, Long2ObjectOpenHashMap<NodeMesh> meshes) {
        for (int frame = 0; buffers.dirtyCount() > 0; frame++) {
            buffers.upload(meshes, HILLS.far());
            GLFW.glfwSwapBuffers(window);
            if (frame > 20_000) {
                throw new IllegalStateException(buffers.dirtyCount() + " meshes are never uploaded");
            }
        }
        check.noErrors("uploads");
    }

    // Pictures

    /** The layers for the shader pack, as the frame's hook draws them; the third frame, once counts have come back. */
    private static Map<String, ScenePictures.Picture> screen(Camera camera, int width, int height) {
        FarRenderer.projection.set(new Matrix4f().setPerspective((float) Math.toRadians(70), (float) width / height, 0.05f, 2000));
        for (int frame = 0; frame < 3; frame++) {
            FarGlState saved = FarGlState.capture();
            FarRenderer.commands.poll(back -> {
            });
            FarRenderer.layers.ensure(width, height);
            FarRenderer.commands.ensure(1, FarRenderer.buffers().recordCapacity);
            FarRenderer.drawLayers(camera.view(), camera.far(), 0.0007f, -0.0011f, ScenePictures.FAR_RANGE * 0.9f, 5);
            FarRenderer.commands.readback.end();
            GL11C.glFinish();
            saved.restore();
        }
        check.noErrors("the screen");
        Map<String, ScenePictures.Picture> out = new LinkedHashMap<>();
        out.put("albedo", ScenePictures.read(FarTextures.albedo(), GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, 4, 1));
        out.put("data", ScenePictures.read(FarTextures.data(), GL11C.GL_RGBA, GL11C.GL_UNSIGNED_SHORT, 4, 2));
        out.put("depth", ScenePictures.read(FarTextures.depth(), GL30C.GL_RG, GL11C.GL_FLOAT, 2, 4));
        out.put("translucent albedo", ScenePictures.read(FarTextures.translucentAlbedo(), GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, 4, 1));
        out.put("translucent data", ScenePictures.read(FarTextures.translucentData(), GL11C.GL_RGBA, GL11C.GL_UNSIGNED_SHORT, 4, 2));
        return out;
    }

    private static Map<String, ScenePictures.Picture> shadowMap(Camera camera) throws Exception {
        set(FarTextures.class, null, "shadowWanted", true);
        ShadowRenderer.MODELVIEW = new Matrix4f().rotateX(1.0f).rotateZ(0.3f).rotateY(0.4f);
        FarShadow.feature.stop("the next picture");
        float[] info = null;
        FarGlState saved = FarGlState.capture();
        // Both cascades, and again what was cut short
        for (int frame = 0; frame < 8; frame++) {
            info = FarShadow.frame(new Vec3(camera.x, camera.y, camera.z), camera.far(), FarRenderer.buffers());
            GL11C.glFinish();
        }
        saved.restore();
        check.noErrors("the shadow map");
        if (info == null) {
            check.fail("the shadow map never was ready: " + FarShadow.status());
            return Map.of();
        }
        return Map.of("shadow map", ScenePictures.read(FarTextures.shadow(), GL11C.GL_DEPTH_COMPONENT, GL11C.GL_FLOAT, 1, 4));
    }

    /** A cube's face, and a mirror at the sea with its cut plane. */
    private static Map<String, ScenePictures.Picture> views(Camera camera) throws Exception {
        set(FarTerrain.class, null, "viewsOn", true);
        set(FarTerrain.class, null, "gpuOn", true);
        set(FarTerrain.class, null, "frameView", camera.far());
        int size = 256;
        int[] formats = {GL11C.GL_RGBA8, GL11C.GL_RGBA16, GL30C.GL_R32F, GL11C.GL_RGBA8, GL30C.GL_DEPTH_COMPONENT32F};
        int[] attachments = {GL30C.GL_COLOR_ATTACHMENT0, GL30C.GL_COLOR_ATTACHMENT1, GL30C.GL_COLOR_ATTACHMENT2, GL30C.GL_COLOR_ATTACHMENT3, GL30C.GL_DEPTH_ATTACHMENT};
        Map<String, ScenePictures.Picture> out = new LinkedHashMap<>();
        for (boolean mirror : new boolean[]{false, true}) {
            int framebuffer = GL30C.glGenFramebuffers();
            GL30C.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, framebuffer);
            int[] textures = new int[formats.length];
            for (int i = 0; i < textures.length; i++) {
                textures[i] = GL11C.glGenTextures();
                GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, textures[i]);
                GL42C.glTexStorage2D(GL11C.GL_TEXTURE_2D, 1, formats[i], size, size);
                GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, attachments[i], GL11C.GL_TEXTURE_2D, textures[i], 0);
            }
            GL20C.glDrawBuffers(Arrays.copyOf(attachments, 4));
            float sea = (float) (camera.y - SceneLand.SEA - 0.9);
            Matrix4f matrix = new Matrix4f().setPerspective((float) Math.toRadians(90), 1, 0.05f, 3000).mul(camera.view());
            if (mirror) {
                matrix.translate(0, -2 * sea, 0).scale(1, -1, 1);
            }
            for (int frame = 0; frame < 3; frame++) {
                GL30C.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, framebuffer);
                GL11C.glViewport(0, 0, size, size);
                GL11C.glEnable(GL11C.GL_DEPTH_TEST);
                GL11C.glClear(GL11C.GL_COLOR_BUFFER_BIT | GL11C.GL_DEPTH_BUFFER_BIT);
                if (!FarViews.beginFrame(2)) {
                    check.fail("the views don't draw: " + FarViews.feature.off());
                }
                GL30C.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, framebuffer);
                // Another view first, so that a wrong slice of the commands shows
                FarViews.select(new Matrix4f().setPerspective(1, 1, 0.05f, 3000), matrix, 0, 0, 0, null, false, false);
                int slice = FarViews.select(matrix, matrix, 0, mirror ? -2 * sea : 0, 0, mirror ? new float[]{0, 1, 0, sea} : null, mirror, mirror);
                FarViews.draw(slice, false, 0.07f, 0.05f);
                FarViews.draw(slice, true, 0.07f, 0.05f);
                FarViews.endFrame();
                GL11C.glFinish();
            }
            check.noErrors("the views");
            String name = mirror ? "mirror" : "cube face";
            out.put(name + " albedo", ScenePictures.read(textures[0], GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, 4, 1));
            out.put(name + " data", ScenePictures.read(textures[1], GL11C.GL_RGBA, GL11C.GL_UNSIGNED_SHORT, 4, 2));
            GL30C.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, 0);
            GL30C.glDeleteFramebuffers(framebuffer);
            GL11C.glDeleteTextures(textures);
        }
        return out;
    }

    private static Map<String, ScenePictures.Picture> hills() {
        Map<String, ScenePictures.Picture> out = new TreeMap<>();
        screen(HILLS, 480, 270).forEach((name, picture) -> out.put("hills " + name, picture));
        return out;
    }

    private static Map<String, ScenePictures.Picture> all() throws Exception {
        Map<String, ScenePictures.Picture> out = hills();
        screen(HIGHWAY, 480, 270).forEach((name, picture) -> out.put("highway " + name, picture));
        screen(TUNNEL, 480, 270).forEach((name, picture) -> out.put("tunnel " + name, picture));
        screen(HILLS, 333, 190).forEach((name, picture) -> out.put("small " + name, picture));
        out.putAll(shadowMap(HILLS));
        out.putAll(views(HILLS));
        return out;
    }

    // Ways that mustn't matter

    /** What another mod may leave behind; returns a buffer that is bound everywhere. */
    private static int strangeState() {
        int buffer = GL15C.glGenBuffers();
        for (int target : new int[]{GL15C.GL_ARRAY_BUFFER, GL31C.GL_COPY_READ_BUFFER, GL31C.GL_COPY_WRITE_BUFFER, GL43C.GL_SHADER_STORAGE_BUFFER}) {
            GL15C.glBindBuffer(target, buffer);
        }
        GL15C.glBufferData(GL15C.GL_ARRAY_BUFFER, 1024, GL15C.GL_STATIC_DRAW);
        for (int what : new int[]{GL11C.GL_SCISSOR_TEST, GL11C.GL_STENCIL_TEST, GL11C.GL_BLEND, GL11C.GL_CULL_FACE}) {
            GL11C.glEnable(what);
        }
        GL11C.glScissor(3, 3, 5, 5);
        GL11C.glStencilFunc(GL11C.GL_NEVER, 1, 0xFF);
        GL11C.glBlendFunc(GL11C.GL_ONE, GL11C.GL_ONE);
        GL11C.glCullFace(GL11C.GL_FRONT);
        GL11C.glFrontFace(GL11C.GL_CW);
        GL11C.glDepthFunc(GL11C.GL_EQUAL);
        GL11C.glDepthMask(false);
        GL11C.glColorMask(false, true, false, true);
        GL45C.glClipControl(GL20C.GL_UPPER_LEFT, GL45C.GL_ZERO_TO_ONE);
        return buffer;
    }

    private static void plainState(int buffer) {
        if (!GL11C.glIsEnabled(GL11C.GL_SCISSOR_TEST) || GL11C.glGetInteger(GL11C.GL_DEPTH_FUNC) != GL11C.GL_EQUAL || GL11C.glGetInteger(GL11C.GL_FRONT_FACE) != GL11C.GL_CW
                || GL11C.glGetInteger(GL15C.GL_ARRAY_BUFFER_BINDING) != buffer || GL11C.glGetInteger(GL31C.GL_COPY_READ_BUFFER) != buffer) {
            check.fail("the GL state wasn't put back");
        }
        GL15C.glDeleteBuffers(buffer);
        for (int what : new int[]{GL11C.GL_SCISSOR_TEST, GL11C.GL_STENCIL_TEST, GL11C.GL_BLEND, GL11C.GL_CULL_FACE}) {
            GL11C.glDisable(what);
        }
        GL11C.glCullFace(GL11C.GL_BACK);
        GL11C.glFrontFace(GL11C.GL_CCW);
        GL11C.glDepthFunc(GL11C.GL_LESS);
        GL11C.glDepthMask(true);
        GL11C.glColorMask(true, true, true, true);
        GL45C.glClipControl(GL20C.GL_LOWER_LEFT, GL45C.GL_NEGATIVE_ONE_TO_ONE);
    }

    /** The upload ring as it is without buffer storage (OpenGL 4.4). */
    private static void ringThroughGl(FarGpuBuffers buffers) throws Exception {
        Field staging = FarGpuBuffers.class.getDeclaredField("staging");
        staging.setAccessible(true);
        StagingRing ring = (StagingRing) staging.get(buffers);
        set(StagingRing.class, ring, "mapped", null);
        int buffer = GL15C.glGenBuffers();
        GL15C.glBindBuffer(GL31C.GL_COPY_READ_BUFFER, buffer);
        GL15C.glBufferData(GL31C.GL_COPY_READ_BUFFER, ring.bytes(), GL15C.GL_STREAM_DRAW);
        set(StagingRing.class, ring, "buffer", buffer);
    }

    /**
     * Fills the buffer up with meshes out of sight, of every size, those in sight scattered among them, and lets the others
     * come and go until the buffer is in pieces and some have to move: those in sight too, which aren't uploaded again after
     * that.
     */
    private static void fillUp(FarGpuBuffers buffers, Long2ObjectOpenHashMap<NodeMesh> meshes) {
        Long2ObjectOpenHashMap<NodeMesh> held = new Long2ObjectOpenHashMap<>();
        NodeMesh[] inSight = meshes.values().toArray(new NodeMesh[0]);
        long room = buffers.mostGeometryBytes() / GeometryRuns.UNIT_BYTES * 7 / 8 - Arrays.stream(inSight).mapToLong(NodeMesh::units).sum();
        Random random = new Random(5);
        List<NodeMesh> outOfSight = new ArrayList<>();
        Map<Long, Integer> before = new HashMap<>();
        for (int i = 0; i < 12_000; i++) {
            int units = random.nextInt(15) == 0 ? 300 + random.nextInt(500) : 1 + random.nextInt(60);
            long key = Node.key(0, 4000 + i, 1, 0);
            NodeMesh mesh = new NodeMesh(key, 1, new int[units * GeometryRuns.UNIT_UINTS], units * GeometryRuns.UNIT_UINTS / 2, new int[NodeMesh.RANGES], new int[NodeMesh.RANGES],
                    new int[NodeMesh.RANGES], new int[NodeMesh.CAVES], new int[0], new int[6], false, 0, 0);
            room -= units;
            while (room < 0) {
                // Any of them, so that what is free lies in pieces
                NodeMesh gone = outOfSight.remove(random.nextInt(outOfSight.size()));
                held.remove(gone.key);
                buffers.markDirty(gone.key);
                room += gone.units();
            }
            outOfSight.add(mesh);
            held.put(key, mesh);
            buffers.markDirty(key);
            if (i < inSight.length) {
                held.put(inSight[i].key, inSight[i]);
                buffers.markDirty(inSight[i].key);
            }
            if (i % 4 == 0) {
                buffers.upload(held, HILLS.far());
                GLFW.glfwSwapBuffers(window);
            }
            if (i == inSight.length) {
                uploadDirty(buffers, held);
                for (NodeMesh seen : inSight) {
                    before.put(seen.key, buffers.places().of(seen.key).unit());
                }
            }
        }
        uploadDirty(buffers, held);
        long moved = Arrays.stream(inSight).filter(seen -> buffers.places().of(seen.key).unit() != before.get(seen.key)).count();
        System.out.printf("%.1f of %d MB of geometry in use, %d meshes; %d times one moved, %d of those in sight; %d without a place%n", buffers.geometryBytesUsed() / 1048576.0,
                buffers.geometryBytes >> 20, buffers.meshesOnGpu(), buffers.places().moves(), moved, buffers.waiting());
        if (moved == 0) {
            check.fail("no mesh in sight had to move: the check says nothing");
        }
    }

    // The window

    private static void set(Class<?> owner, Object object, String field, Object value) throws Exception {
        Field f = owner.getDeclaredField(field);
        f.setAccessible(true);
        f.set(object, value);
    }

    private static void open() throws Exception {
        GLFW.glfwInit();
        GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE, 0);
        GLFW.glfwWindowHint(GLFW.GLFW_CONTEXT_VERSION_MAJOR, 4);
        GLFW.glfwWindowHint(GLFW.GLFW_CONTEXT_VERSION_MINOR, 5);
        GLFW.glfwWindowHint(GLFW.GLFW_OPENGL_PROFILE, GLFW.GLFW_OPENGL_CORE_PROFILE);
        GLFW.glfwWindowHint(GLFW.GLFW_OPENGL_DEBUG_CONTEXT, 1);
        window = GLFW.glfwCreateWindow(64, 64, "far scene", 0, 0);
        GLFW.glfwMakeContextCurrent(window);
        GLFW.glfwSwapInterval(0);
        GL.createCapabilities();
        GL43C.glEnable(GL43C.GL_DEBUG_OUTPUT);
        GL43C.glEnable(GL43C.GL_DEBUG_OUTPUT_SYNCHRONOUS);
        GL43C.glDebugMessageCallback(GLDebugMessageCallback.create((source, type, id, severity, length, message, user) -> {
            if (type == GL43C.GL_DEBUG_TYPE_ERROR) {
                check.fail("GL: " + GLDebugMessageCallback.getMessage(length, message));
            }
        }), 0);
        System.out.println(GL11C.glGetString(GL11C.GL_RENDERER) + ", " + GL11C.glGetString(GL11C.GL_VERSION));
        RenderSystem.initRenderThread();
        // A Minecraft without anything in it, for what asks whether there is a level
        Field field = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        Object minecraft = ((sun.misc.Unsafe) field.get(null)).allocateInstance(Minecraft.class);
        for (Field each : Minecraft.class.getDeclaredFields()) {
            if (each.getType() == Minecraft.class) {
                each.setAccessible(true);
                each.set(null, minecraft);
            }
        }
    }

    public static void main(String[] args) throws Exception {
        Path folder = Path.of(args[0]);
        Files.createDirectories(folder);
        new com.rinkynooble.shaderscompanion.TestGame().launcherSessionOpened(null);
        open();
        if (FarGl.unsupported() != null) {
            throw new IllegalStateException(FarGl.unsupported());
        }
        Config.FAR_SHADOW_SIZE.set(1024);
        Long2ObjectOpenHashMap<NodeMesh> meshes = new SceneLand(0).meshes(HILLS.far(), HIGHWAY.far(), TUNNEL.far());
        System.out.println(meshes.size() + " meshes, " + meshes.values().stream().mapToLong(mesh -> mesh.quadCount).sum() + " quads");

        FarGpuBuffers buffers = newBuffers();
        upload(buffers, new Long2ObjectOpenHashMap<>(meshes));
        Map<String, ScenePictures.Picture> pictures = all();
        for (Map.Entry<String, ScenePictures.Picture> entry : pictures.entrySet()) {
            entry.getValue().writePng(folder.resolve(entry.getKey() + ".png"));
        }
        if (args.length > 2 && args[1].equals("same")) {
            check.compareWithKept(pictures, Path.of(args[2]));
        } else if (args.length > 1 && args[1].equals("save")) {
            ScenePictures.saveReference(pictures, folder);
        } else {
            check.compareWithReference(pictures);
        }

        int strange = strangeState();
        Map<String, ScenePictures.Picture> strangely = hills();
        plainState(strange);
        Map<String, ScenePictures.Picture> hills = new TreeMap<>(pictures);
        hills.keySet().retainAll(strangely.keySet());
        check.same("with another mod's GL state", hills, strangely);

        buffers.clearAll();
        upload(buffers, new SceneLand(2).meshes(HILLS.far()));
        hills();
        buffers.clearAll();
        upload(buffers, new Long2ObjectOpenHashMap<>(meshes));
        check.same("after another world", pictures, all());

        boolean counts = FarGl.countFromGpu();
        set(FarGl.class, null, "countFromGpu", false);
        ringThroughGl(buffers);
        FarRenderer.commands.delete();
        buffers.clearAll();
        upload(buffers, new Long2ObjectOpenHashMap<>(meshes));
        check.same("without a draw count from the GPU and without a mapped ring", pictures, all());
        set(FarGl.class, null, "countFromGpu", counts);
        FarRenderer.release();

        Config.FAR_GPU_MB.set(32);
        buffers = newBuffers();
        fillUp(buffers, meshes);
        check.same("with the geometry buffer full", pictures, all());
        FarRenderer.release();
        check.noErrors("the end");

        boolean right = check.report();
        GLFW.glfwTerminate();
        System.exit(right ? 0 : 1);
    }
}
