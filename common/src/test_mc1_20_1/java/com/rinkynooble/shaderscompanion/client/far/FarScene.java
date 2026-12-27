package com.rinkynooble.shaderscompanion.client.far;

import com.mojang.blaze3d.systems.RenderSystem;
import com.rinkynooble.shaderscompanion.client.gl.StagingRing;
import com.rinkynooble.shaderscompanion.client.settings.Config;
import com.rinkynooble.shaderscompanion.client.view.DistantScene;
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
import org.joml.Vector4f;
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
 * buffer full and its meshes moved about; blocks with a light of their own must change their light alone. And they must be those of the reference ({@link ScenePictures}).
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

    /** The faces' own light of the states that have one in {@link #ownLight}, 4 bits a face: another on every face. */
    private static final int OWN_BLOCK_LIGHT = 0xDB9753;
    private static final int OWN_SKY_LIGHT = 0x2468AC;

    /** Colours that tell the states and their faces apart; with {@code lit}, stone and grass blocks are drawn with a light of their own. */
    private record Colours(boolean lit) implements ColourTable.Game {
        @Override
        public int[] faces(BlockState state) {
            int id = SceneLand.id(state);
            int[] out = new int[ColourTable.INFO + 1];
            for (int f = 0; f < 6; f++) {
                out[f] = (id == SceneLand.WATER ? 0xA0 : id == SceneLand.GLASS ? 0x50 : 0xFF) << 24 | id * 0x1B2537 + f * 0x060903 & 0xFFFFFF;
            }
            if (lit && (id == SceneLand.STONE || id == SceneLand.GRASS_BLOCK)) {
                out[ColourTable.BLOCK_LIGHT] = OWN_BLOCK_LIGHT;
                out[ColourTable.SKY_LIGHT] = OWN_SKY_LIGHT;
            }
            out[ColourTable.INFO] = id == SceneLand.GRASS_BLOCK ? BlockTints.GRASS << 2 : id == SceneLand.LEAVES ? 0xAAA : id == SceneLand.WATER ? 0xFFF : id == SceneLand.GLASS ? 7 << 12 : 0;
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

    private static FarGpuBuffers newBuffers(boolean lit) throws Exception {
        BiomeIds biomes = new BiomeIds();
        biomes.load(List.of("#unknown", "scene:1", "scene:2"));
        StateIds states = SceneLand.states();
        ColourTable table = new ColourTable(new Colours(lit), System::nanoTime);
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

    /** The land with a light of its own on stone and grass blocks: the more of it and the light in front on their faces, all else the same. */
    private static void ownLight(Map<String, ScenePictures.Picture> plain, Map<String, ScenePictures.Picture> lit) {
        Map<String, ScenePictures.Picture> expected = new TreeMap<>(plain);
        int raised = 0;
        for (Map.Entry<String, ScenePictures.Picture> entry : plain.entrySet()) {
            if (!entry.getKey().endsWith(" data")) {
                continue;
            }
            ScenePictures.Picture before = entry.getValue();
            byte[] data = before.data().clone();
            for (int at = 0; at < data.length; at += 8) {
                // Little-endian 16-bit channels: normal, light (block light high, sky light low), id + 1, own emission
                int state = (data[at + 4] & 0xFF | (data[at + 5] & 0xFF) << 8) - 100;
                if (state != SceneLand.STONE && state != SceneLand.GRASS_BLOCK) {
                    continue;
                }
                int face = face(data[at + 1] & 0xFF, data[at] & 0xFF);
                int block = (OWN_BLOCK_LIGHT >> 4 * face & 15) * 17;
                int sky = (OWN_SKY_LIGHT >> 4 * face & 15) * 17;
                raised += block > (data[at + 3] & 0xFF) || sky > (data[at + 2] & 0xFF) ? 1 : 0;
                data[at + 3] = (byte) Math.max(data[at + 3] & 0xFF, block);
                data[at + 2] = (byte) Math.max(data[at + 2] & 0xFF, sky);
            }
            expected.put(entry.getKey(), new ScenePictures.Picture(before.width(), before.height(), before.channels(), before.bytesPerChannel(), data));
        }
        System.out.println(raised + " pixels take a block's own light");
        if (raised == 0) {
            check.fail("no block's own light shows: the check says nothing");
        }
        check.same("with blocks that have a light of their own", expected, lit);
    }

    /** The face (Direction ordinal) an octahedral normal belongs to. */
    private static int face(int high, int low) {
        double x = high / 127.5 - 1;
        double y = low / 127.5 - 1;
        double z = 1 - Math.abs(x) - Math.abs(y);
        if (z < 0) {
            double fold = (1 - Math.abs(y)) * (x >= 0 ? 1 : -1);
            y = (1 - Math.abs(x)) * (y >= 0 ? 1 : -1);
            x = fold;
        }
        if (Math.abs(y) > 0.5) {
            return y > 0 ? 1 : 0;
        }
        return Math.abs(z) > 0.5 ? z > 0 ? 3 : 2 : x > 0 ? 5 : 4;
    }

    // Distant entities

    /** The distance the far depth of a pixel stands for along the view, infinite for none. */
    private static double distance(ScenePictures.Picture depth, int x, int y) {
        float value = java.nio.ByteBuffer.wrap(depth.data(), (y * depth.width() + x) * 8, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).getFloat();
        double near = FarRenderer.depthNear(HILLS.far());
        double far = FarRenderer.depthFar(HILLS.far());
        return value >= 1.0F ? Double.POSITIVE_INFINITY : 2 * far * near / (far + near - (2 * value - 1) * (far - near));
    }

    /**
     * Players and vehicles on the land: one the camera has a free sight of shows about as many pixels as it should, one
     * behind a hill none, at every detail level of the ground they stand on.
     */
    private static void figures(Path folder, SceneLand land) throws Exception {
        int width = 960;
        int height = 540;
        Map<String, ScenePictures.Picture> empty = screen(HILLS, width, height);
        ScenePictures.Picture before = empty.get("depth");
        Matrix4f matrix = new Matrix4f().setPerspective((float) Math.toRadians(70), (float) width / height, 0.05f, 2000).mul(HILLS.view());
        float pixels = (float) (height / 2.0 / Math.tan(Math.toRadians(35)));
        List<DistantScene.Figure> figures = new ArrayList<>();
        List<Boolean> free = new ArrayList<>();
        List<Double> along = new ArrayList<>();
        List<int[]> places = new ArrayList<>();
        int[][] count = new int[4][2];
        Random random = new Random(3);
        for (int i = 0; i < 60_000 && figures.size() < 60; i++) {
            int x = (int) HILLS.x + random.nextInt(900) - 450;
            int z = (int) HILLS.z + random.nextInt(480);
            double ground = land.height(x, z) + 1.0;
            Vector4f clip = matrix.transform(new Vector4f((float) (x + 0.5 - HILLS.x), (float) (ground + 1.0 - HILLS.y), (float) (z + 0.5 - HILLS.z), 1.0f));
            int px = (int) ((clip.x / clip.w * 0.5 + 0.5) * width);
            int py = (int) ((clip.y / clip.w * 0.5 + 0.5) * height);
            double away = Math.sqrt(Math.pow(x - HILLS.x, 2) + Math.pow(ground - HILLS.y, 2) + Math.pow(z - HILLS.z, 2));
            if (clip.w < 90 || away > ScenePictures.FAR_RANGE * 0.88 || ground <= SceneLand.SEA + 2 || px < 20 || py < 20 || px >= width - 20 || py >= height - 20) {
                continue;
            }
            boolean open = land.open(x, z);
            // Free: under no tree, and nothing nearer than it where it will be in the picture; hidden: all of that much nearer
            boolean seen = true;
            boolean hidden = true;
            int reach = (int) Math.ceil(4.5 * pixels / clip.w);
            for (int dy = -reach / 3; dy <= reach; dy++) {
                for (int dx = -reach; dx <= reach; dx++) {
                    double there = distance(before, px + dx, py + dy);
                    seen &= there > clip.w - 4;
                    hidden &= there < clip.w - 40;
                }
            }
            int band = FarRings.levelAt(HILLS.far(), x, ground, z);
            int kind = seen ? 0 : 1;
            seen &= open;
            // Not where another stands already
            boolean taken = false;
            for (int[] other : places) {
                taken |= Math.abs(other[0] - px) < 40 && Math.abs(other[1] - py) < 30;
            }
            if (taken) {
                continue;
            }
            if (seen == hidden || count[band][kind] >= 12) {
                continue;
            }
            count[band][kind]++;
            places.add(new int[]{px, py});
            int n = figures.size();
            // Every other one a vehicle; each in a colour the land doesn't have
            boolean vehicle = n % 2 == 1;
            figures.add(new DistantScene.Figure(x + 0.5, ground, z + 0.5, vehicle ? 5.0f : 0.8f, vehicle ? 2.5f : 1.8f, 255, n * 4, 255 - n * 4, true));
            free.add(seen);
            along.add((double) clip.w);
        }
        FarRenderer.guest = new DistantScene(figures);
        Map<String, ScenePictures.Picture> with = screen(HILLS, width, height);
        FarRenderer.guest = null;
        with.get("albedo").writePng(folder.resolve("figures.png"));
        byte[] albedo = with.get("albedo").data();
        Map<Integer, Integer> shown = new HashMap<>();
        for (int i = 0; i < albedo.length; i += 4) {
            if ((albedo[i] & 0xFF) == 255 && (albedo[i + 1] & 0xFF) + (albedo[i + 2] & 0xFF) == 255 && (albedo[i + 1] & 3) == 0) {
                shown.merge((albedo[i + 1] & 0xFF) / 4, 1, Integer::sum);
                double at = distance(with.get("depth"), i / 4 % width, i / 4 / width);
                int n = (albedo[i + 1] & 0xFF) / 4;
                if (n < figures.size() && Math.abs(at - along.get(n)) > 6) {
                    check.fail("figure " + n + " has the depth of " + at + " blocks instead of " + along.get(n));
                }
            }
        }
        int[][] result = new int[4][3];
        for (int n = 0; n < figures.size(); n++) {
            DistantScene.Figure figure = figures.get(n);
            double scale = pixels / along.get(n);
            // The box from the side, at least; from a corner and from above it covers more
            double least = figure.width() * scale * figure.height() * scale;
            int found = shown.getOrDefault(n, 0);
            int band = FarRings.levelAt(HILLS.far(), figure.x(), figure.y(), figure.z());
            result[band][free.get(n) ? 0 : 1]++;
            if (free.get(n) ? found < least * 0.6 - 1 : found > 0) {
                result[band][2]++;
                check.fail(String.format("figure %d, %s, %.0f blocks away on ground of level %d, shows %d pixels of at least %.1f", n, free.get(n) ? "in free sight" : "behind a hill",
                        along.get(n), band, found, least));
            }
        }
        System.out.println("figures per level of the ground (in free sight, behind a hill, wrong): " + Arrays.deepToString(result));
        // Water and glass are the same but behind the figures
        byte[] water = empty.get("translucent data").data();
        byte[] water2 = with.get("translucent data").data();
        byte[] bare = empty.get("albedo").data();
        for (int i = 0; i < water.length; i++) {
            if (water[i] != water2[i] && Arrays.equals(bare, i / 8 * 4, i / 8 * 4 + 4, albedo, i / 8 * 4, i / 8 * 4 + 4)) {
                check.fail("water or glass changed where no figure is, at pixel " + i / 8 % width + ", " + i / 8 / width);
                break;
            }
        }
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

        FarGpuBuffers buffers = newBuffers(false);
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

        figures(folder, new SceneLand(0));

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

        buffers = newBuffers(true);
        upload(buffers, new Long2ObjectOpenHashMap<>(meshes));
        ownLight(pictures, all());
        FarRenderer.release();

        Config.FAR_GPU_MB.set(32);
        buffers = newBuffers(false);
        fillUp(buffers, meshes);
        check.same("with the geometry buffer full", pictures, all());
        FarRenderer.release();
        check.noErrors("the end");

        boolean right = check.report();
        GLFW.glfwTerminate();
        System.exit(right ? 0 : 1);
    }
}
