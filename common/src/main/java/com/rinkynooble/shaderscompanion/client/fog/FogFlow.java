package com.rinkynooble.shaderscompanion.client.fog;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.client.game.ClientCalls;
import com.rinkynooble.shaderscompanion.client.gl.ComputePass;
import com.rinkynooble.shaderscompanion.client.gl.Gl;
import com.rinkynooble.shaderscompanion.client.gl.PixelTransfer;
import com.rinkynooble.shaderscompanion.client.gl.Program;
import com.rinkynooble.shaderscompanion.client.gl.Shaders;
import com.rinkynooble.shaderscompanion.client.gl.Texture3D;
import com.rinkynooble.shaderscompanion.client.hud.HudCanvas;
import com.rinkynooble.shaderscompanion.client.lattice.Lattice;
import com.rinkynooble.shaderscompanion.client.pack.CompanionTexture;
import com.rinkynooble.shaderscompanion.client.pack.Feature;
import com.rinkynooble.shaderscompanion.client.pack.TextureDemand;
import com.rinkynooble.shaderscompanion.client.world.Movers;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL42C;
import org.lwjgl.opengl.GL43C;
import org.lwjgl.system.MemoryUtil;

/**
 * The fog's flow (API.md, "Fog", {@code fog_flow}): air simulated as an incompressible fluid in a window of up to
 * {@link #MAX_WIDTH} x {@link #HEIGHT} x {@link #MAX_WIDTH} blocks around the camera, a cell per block, by compute shaders
 * ({@code fog_flow.csh}): the wind and its gusts drive it, walls, glass and closed doors stop it, what moves pushes it,
 * explosions blow it apart ({@link FogBlasts}). It carries the
 * near field's outside air ({@link FogNear}) and is drawn back to it, so fog blows in through an open door, parts behind a
 * car and closes again, and is the world's plain fog where nothing disturbs it. {@link #STEPS_PER_SECOND} steps a second,
 * each a whole solve; only while the pack binds the texture. It is this player's own: nothing in it is synced or saved.
 * An error here takes only the flow away ({@link #feature}): the fog's info then has none.
 */
final class FogFlow {
    static final String NAME = "fog_flow";
    static final int MAX_WIDTH = 96;
    static final int HEIGHT = 48;
    private static final int STEPS_PER_SECOND = 30;
    private static final double STEP = 1.0 / STEPS_PER_SECOND;
    /** Sweeps of the pressure solve a step; it starts from the last step's pressure. */
    private static final int SWEEPS = 6;
    /** The window moves in steps of this many blocks. */
    private static final int SNAP = 4;
    private static final int MOST_MOVERS = 16;
    /**
     * The fastest wind the flow runs with, in blocks a second. The air in it goes no faster than 8 along an axis (MOST in
     * fog_flow.csh), which leaves room for the gusts and eddies of this one; a faster wind blows as this one near the
     * camera, and only the fog's drift, which the pack adds, goes with all of it.
     */
    private static final double FASTEST_WIND = 5.0;
    /** Slower things don't count, and faster ones have been teleported (blocks a second). */
    private static final double SLOWEST = 1.0;
    private static final double FASTEST = 400.0;
    /** From which speed on what moves parts the fog, and from which on the most (blocks a second). */
    private static final float PARTS_FROM = 2.0F;
    private static final float PARTS_MOST = 14.0F;
    /** How many blocks behind the player, past the end of its wake, the fog is parted while seen through its own eyes. */
    private static final double BEHIND_EYES = 3.0;
    private static final String[] STAGES = {"STAGE_MASK", "STAGE_MOVE", "STAGE_DIVERGE", "STAGE_PRESSURE", "STAGE_PROJECT", "STAGE_VIEW"};
    private static final int MASK = 0;
    private static final int MOVE = 1;
    private static final int DIVERGE = 2;
    private static final int PRESSURE = 3;
    private static final int PROJECT = 4;
    private static final int VIEW = 5;

    static final TextureDemand demand = new TextureDemand();
    private static final Feature feature = new Feature("Fluid Fog Dynamics", FogFlow::free);
    private static final Program[] programs = new Program[STAGES.length];
    private static final ComputePass pass = new ComputePass(4, 2);

    /** What the pack reads: the air's movement apart from the wind, and its fog. */
    private static int flow;
    private static int mask;
    private static int velocity;
    private static int moved;
    private static int divergence;
    private static final int[] pressures = new int[2];
    private static int pressure;
    private static int width;
    private static boolean first;
    private static int minX;
    private static int minY;
    private static int minZ;
    private static long lastNanos;
    private static double owed;
    private static float windX;
    private static float windZ;

    private static int movers;
    private static final float[] moverAt = new float[MOST_MOVERS * 4];
    private static final float[] moverHalf = new float[MOST_MOVERS * 4];
    private static final float[] moverSpeed = new float[MOST_MOVERS * 4];

    private static final FogBlasts blasts = new FogBlasts();

    /** The picture of {@code /shaderscompanion fog flow} ({@link #drawView}): a level slice, under it an upright one. */
    private static final CompanionTexture VIEW_TEXTURE = new CompanionTexture(null, GL11C.GL_RGBA8, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, GL11C.GL_NEAREST);
    private static final int VIEW_SCALE = 4;
    static boolean viewShown;

    private static long steps;

    private FogFlow() {
    }

    /** At startup (render thread): one texel at rest. */
    static void placeholder() {
        flow = Texture3D.placeholder(GL30C.GL_RGBA16F, GL12C.GL_CLAMP_TO_EDGE, 0, 0, 0, 0);
    }

    static int texture() {
        return flow;
    }

    /** The window's width in blocks while the flow is kept, else 0. */
    static int width() {
        return first ? 0 : width;
    }

    static int minX() {
        return minX;
    }

    static int minY() {
        return minY;
    }

    static int minZ() {
        return minZ;
    }

    private static AABB window() {
        return new AABB(minX, minY, minZ, minX + width, minY + HEIGHT, minZ + width);
    }

    static float windX() {
        return windX;
    }

    static float windZ() {
        return windZ;
    }

    private static Program program(int stage) {
        return ComputePass.program(NAME + " " + STAGES[stage], "fog_flow.csh",
                "#define " + STAGES[stage] + "\n" + (stage == MASK ? Shaders.source("lattice_air.glsl") : ""));
    }

    private static int storage(int format, int filter) {
        return Texture3D.storage(format, width, HEIGHT, width, filter, GL12C.GL_CLAMP_TO_EDGE);
    }

    private static void allocate(int newWidth) {
        deleteTextures();
        width = newWidth;
        first = true;
        flow = storage(GL30C.GL_RGBA16F, GL11C.GL_LINEAR);
        velocity = storage(GL30C.GL_RGBA16F, GL11C.GL_LINEAR);
        moved = storage(GL30C.GL_RGBA16F, GL11C.GL_NEAREST);
        mask = storage(GL30C.GL_RG8UI, GL11C.GL_NEAREST);
        divergence = storage(GL30C.GL_R32F, GL11C.GL_NEAREST);
        pressures[0] = storage(GL30C.GL_R32F, GL11C.GL_NEAREST);
        pressures[1] = storage(GL30C.GL_R32F, GL11C.GL_NEAREST);
    }

    private static void deleteTextures() {
        Gl.deleteTexture(flow);
        if (width != 0) {
            for (int id : new int[]{velocity, moved, mask, divergence, pressures[0], pressures[1]}) {
                Gl.deleteTexture(id);
            }
        }
        width = 0;
    }

    /** The fog isn't kept, nor is its flow. */
    static void release() {
        feature.stop("the fog isn't kept");
    }

    /** The window goes, its video memory with it. */
    private static void free() {
        if (width != 0) {
            deleteTextures();
            placeholder();
            first = true;
        }
    }

    /** Starts over from the near field (another world). */
    static void reset() {
        first = true;
        blasts.clear();
    }

    /** An explosion on the client (render thread). */
    static void blast(double x, double y, double z, float power) {
        if (width != 0) {
            blasts.explosion(x, y, z, power, window());
        }
    }

    /** One of the game's explosion particles (render thread), {@code puff} a small one. */
    static void blastParticle(double x, double y, double z, boolean puff) {
        if (width != 0) {
            blasts.particle(x, y, z, puff, window());
        }
    }

    /**
     * Each frame after the near field's update (render thread): the steps that are due, at most two. {@code wind} in blocks
     * a second, {x, z}.
     */
    static void frame(ClientLevel level, Vec3 camera, double[] wind, double seconds, boolean paused, float partialTick) {
        long now = System.nanoTime();
        double passed = lastNanos == 0L ? 0.0 : (now - lastNanos) * 1.0e-9;
        lastNanos = now;
        String why = !demand.update() ? "the shader pack doesn't read it" : FogNear.width() == 0 ? "waiting for the near field" : null;
        if (why != null) {
            feature.stop(why);
            return;
        }
        feature.run(() -> work(level, camera, wind, seconds, passed, paused, partialTick));
    }

    private static void work(ClientLevel level, Vec3 camera, double[] wind, double seconds, double passed, boolean paused, float partialTick) {
        for (int i = 0; i < VIEW; i++) {
            if (programs[i] == null) {
                programs[i] = program(i);
            }
        }
        int wanted = Math.min(MAX_WIDTH, FogNear.width() * 3 / 4);
        if (wanted != width) {
            allocate(wanted);
            feature.link();
        }
        owed = paused ? 0.0 : Math.min(owed + passed, 2.0 * STEP);
        if (!first && owed < STEP && !viewShown) {
            return;
        }
        double slowed = Math.min(1.0, FASTEST_WIND / Math.max(Math.hypot(wind[0], wind[1]), 1.0E-3));
        windX = (float) (wind[0] * slowed);
        windZ = (float) (wind[1] * slowed);
        pass.begin();
        try {
            if (first) {
                owed = STEP;
            }
            while (owed >= STEP) {
                owed -= STEP;
                step(level, camera, seconds, partialTick);
            }
            if (viewShown) {
                drawView(camera);
            }
        } finally {
            pass.end();
        }
    }

    private static void step(ClientLevel level, Vec3 camera, double seconds, float partialTick) {
        int x = Math.floorDiv(Mth.floor(camera.x) - width / 2 + SNAP / 2, SNAP) * SNAP;
        int y = Math.floorDiv(Mth.floor(camera.y) - HEIGHT / 2 + SNAP / 2, SNAP) * SNAP;
        int z = Math.floorDiv(Mth.floor(camera.z) - width / 2 + SNAP / 2, SNAP) * SNAP;
        int shiftX = x - minX;
        int shiftY = y - minY;
        int shiftZ = z - minZ;
        if (Math.abs(shiftX) >= width || Math.abs(shiftY) >= HEIGHT || Math.abs(shiftZ) >= width) {
            first = true;
        }
        minX = x;
        minY = y;
        minZ = z;
        gatherMovers(level, camera, partialTick);
        blasts.step(minX, minY, minZ);
        pass.startTimer();

        Program program = use(MASK);
        FogNear.windows(program);
        ComputePass.textures(Lattice.cellsTexture(), Lattice.airTexture(), FogNear.texture(), FogNear.passageTexture());
        ComputePass.image(0, mask, GL15C.GL_WRITE_ONLY, GL30C.GL_RG8UI);
        dispatch(8);

        program = use(MOVE);
        program.set("u_Shift", shiftX, shiftY, shiftZ);
        program.set("u_First", first ? 1 : 0);
        program.set("u_Step", (float) STEP);
        program.set("u_Time", (float) (seconds % 4096.0));
        program.set("u_Wind", windX, windZ);
        program.set("u_Movers", movers);
        program.setVectors("u_MoverAt", moverAt);
        program.setVectors("u_MoverHalf", moverHalf);
        program.setVectors("u_MoverSpeed", moverSpeed);
        blasts.uniforms(program);
        ComputePass.textures(mask, velocity, 0);
        ComputePass.image(0, moved, GL15C.GL_WRITE_ONLY, GL30C.GL_RGBA16F);
        dispatch(8);

        program = use(DIVERGE);
        program.set("u_Shift", shiftX, shiftY, shiftZ);
        program.set("u_First", first ? 1 : 0);
        blasts.uniforms(program);
        ComputePass.textures(mask, moved, pressures[pressure]);
        pressure ^= 1;
        ComputePass.image(0, divergence, GL15C.GL_WRITE_ONLY, GL30C.GL_R32F);
        ComputePass.image(1, pressures[pressure], GL15C.GL_WRITE_ONLY, GL30C.GL_R32F);
        dispatch(8);

        program = use(PRESSURE);
        ComputePass.textures(mask, divergence, 0);
        ComputePass.image(0, pressures[pressure], GL15C.GL_READ_WRITE, GL30C.GL_R32F);
        for (int i = 0; i < (first ? 4 : 1) * SWEEPS * 2; i++) {
            program.set("u_Colour", i & 1);
            dispatch(8);
        }

        program = use(PROJECT);
        program.set("u_Wind", windX, windZ);
        ComputePass.textures(mask, moved, pressures[pressure]);
        ComputePass.image(0, velocity, GL15C.GL_WRITE_ONLY, GL30C.GL_RGBA16F);
        ComputePass.image(1, flow, GL15C.GL_WRITE_ONLY, GL30C.GL_RGBA16F);
        dispatch(8);

        pass.stopTimer();
        first = false;
        steps++;
    }

    /** What moves through the window, riders left to what they ride: in a crowd those that push the air most from where the camera is. */
    private static void gatherMovers(ClientLevel level, Vec3 camera, float partialTick) {
        movers = 0;
        Arrays.fill(moverAt, 0.0F);
        AABB window = window();
        List<Entity> moving = new ArrayList<>();
        for (Entity entity : level.entitiesForRendering()) {
            double speed = velocity(entity).length();
            if (!entity.isPassenger() && !entity.isSpectator() && speed >= SLOWEST && speed <= FASTEST && entity.getBoundingBox().intersects(window)) {
                moving.add(entity);
            }
        }
        Minecraft mc = Minecraft.getInstance();
        Entity viewer = mc.getCameraEntity();
        Entity seenFrom = viewer == null || ClientCalls.camera().isDetached() ? null : viewer.getRootVehicle();
        for (Entity entity : Movers.strongest(moving, MOST_MOVERS, viewer, camera)) {
            addMover(entity, entity == seenFrom, partialTick);
        }
    }

    /** Blocks a second over the last tick. */
    private static Vec3 velocity(Entity entity) {
        return new Vec3((entity.getX() - entity.xo) * 20.0, (entity.getY() - entity.yo) * 20.0, (entity.getZ() - entity.zo) * 20.0);
    }

    private static void addMover(Entity entity, boolean seenFrom, float partialTick) {
        int i = movers++ * 4;
        Vec3 velocity = velocity(entity);
        double speed = velocity.length();
        AABB box = entity.getBoundingBox();
        // The faster it goes, the wider the air it takes along
        float wide = (float) Math.min(1.5, speed * 0.05);
        moverHalf[i] = (float) box.getXsize() * 0.5F + wide;
        moverHalf[i + 1] = (float) box.getYsize() * 0.5F + 0.5F * wide;
        moverHalf[i + 2] = (float) box.getZsize() * 0.5F + wide;
        moverSpeed[i] = (float) velocity.x;
        moverSpeed[i + 1] = (float) velocity.y;
        moverSpeed[i + 2] = (float) velocity.z;
        // Where it is drawn this frame: its box is the tick's
        Vec3 at = box.getCenter().add(velocity.scale(0.05 * (partialTick - 1.0)));
        if (seenFrom) {
            // Seen from inside, the wake starts behind the eyes: the fog the player moves into stays around them
            // (within of fog_flow.csh reaches to 4/3 of the half box and half a block)
            double reach = (Math.max(moverHalf[i], Math.max(moverHalf[i + 1], moverHalf[i + 2])) + 0.5) * 4.0 / 3.0 + BEHIND_EYES;
            at = at.subtract(velocity.scale(reach / speed));
        }
        float parts = Mth.clamp(((float) speed - PARTS_FROM) / (PARTS_MOST - PARTS_FROM), 0.0F, 1.0F);
        moverAt[i] = (float) (at.x - minX);
        moverAt[i + 1] = (float) (at.y - minY);
        moverAt[i + 2] = (float) (at.z - minZ);
        moverAt[i + 3] = 0.5F * parts * parts;
    }

    // The debug view

    /** Draws the picture of the flow: the window's level slice at the eyes, north up, and an upright one the way the camera looks. */
    private static void drawView(Vec3 camera) {
        if (programs[VIEW] == null) {
            try {
                programs[VIEW] = program(VIEW);
            } catch (RuntimeException e) {
                ShadersCompanion.LOGGER.error("Shaders Companion: no picture of the fog's flow", e);
                viewShown = false;
                return;
            }
        }
        VIEW_TEXTURE.allocate(width * VIEW_SCALE, (width + HEIGHT) * VIEW_SCALE);
        Program program = use(VIEW);
        program.set("u_Wind", windX, windZ);
        program.set("u_Eye", Mth.floor(camera.x) - minX, Mth.floor(camera.y) - minY, Mth.floor(camera.z) - minZ);
        program.set("u_Across", viewAcross());
        ComputePass.textures(mask, flow);
        GL42C.glBindImageTexture(0, VIEW_TEXTURE.glId(), 0, false, 0, GL15C.GL_WRITE_ONLY, GL11C.GL_RGBA8);
        GL43C.glDispatchCompute(width * VIEW_SCALE / 8, (width + HEIGHT) * VIEW_SCALE / 8, 1);
        GL42C.glMemoryBarrier(GL42C.GL_TEXTURE_FETCH_BARRIER_BIT);
    }

    /** The axis the upright slice runs along: the one the camera looks along most, 0 for x, 2 for z. */
    private static int viewAcross() {
        float yaw = ClientCalls.yaw(ClientCalls.camera());
        return Math.abs(Mth.sin(yaw * Mth.DEG_TO_RAD)) > Math.abs(Mth.cos(yaw * Mth.DEG_TO_RAD)) ? 0 : 2;
    }

    /** Shows the picture in the top right corner, if it was asked for: the level slice, the upright one under it, what they show. */
    static void show(HudCanvas canvas) {
        if (!viewShown || width() == 0 || VIEW_TEXTURE.width() == 0) {
            return;
        }
        // What it shows under it, as many lines as that takes, and the picture as high as they leave it
        int textWidth = Math.max((canvas.height() - 40) * VIEW_TEXTURE.width() / VIEW_TEXTURE.height(), 160);
        List<FormattedCharSequence> lines = canvas.wrap(viewText(), textWidth);
        int shown = Math.min(VIEW_TEXTURE.height(), canvas.height() - 12 - lines.size() * canvas.lineHeight());
        int w = shown * VIEW_TEXTURE.width() / VIEW_TEXTURE.height();
        int x = canvas.width() - w - 4;
        canvas.box(x - 2, 2, x + w + 2, shown + 6, 0xC0101010);
        canvas.picture(VIEW_TEXTURE, x, 4, w, shown, false);
        int y = shown + 8;
        for (FormattedCharSequence line : lines) {
            canvas.text(line, canvas.width() - textWidth - 4, y, 0xFFFFFFFF);
            y += canvas.lineHeight();
        }
    }

    private static String viewText() {
        return String.format(Locale.ROOT, "The air around you, north up; below, upright %s. Grey: fog. Colour: how fast the air moves, blue 1, green 2, red 4 blocks/s (the wind is %.1f)",
                viewAcross() == 0 ? "west to east" : "north to south", Math.hypot(windX, windZ));
    }

    /** For the status command: the air's movement apart from the wind (blocks a second) and the fog it carries at a block, or null. */
    static float[] valuesAt(int x, int y, int z) {
        if (width() == 0 || x < minX || y < minY || z < minZ || x >= minX + width || y >= minY + HEIGHT || z >= minZ + width) {
            return null;
        }
        java.nio.FloatBuffer out = MemoryUtil.memAllocFloat(width * HEIGHT * width * 4);
        try (PixelTransfer transfer = PixelTransfer.save3D()) {
            GL11C.glBindTexture(GL12C.GL_TEXTURE_3D, flow);
            GL11C.glGetTexImage(GL12C.GL_TEXTURE_3D, 0, GL11C.GL_RGBA, GL11C.GL_FLOAT, out);
            int i = (((z - minZ) * HEIGHT + y - minY) * width + x - minX) * 4;
            return new float[]{out.get(i), out.get(i + 1), out.get(i + 2), out.get(i + 3)};
        } finally {
            MemoryUtil.memFree(out);
        }
    }

    // GL

    private static Program use(int stage) {
        Program program = programs[stage];
        program.use();
        program.set("u_Size", width, HEIGHT, width);
        program.set("u_Min", minX, minY, minZ);
        return program;
    }

    private static void dispatch(int local) {
        GL43C.glDispatchCompute(width / local, HEIGHT / local, width / local);
        GL42C.glMemoryBarrier(GL42C.GL_TEXTURE_FETCH_BARRIER_BIT | GL42C.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT);
    }

    static String status() {
        return feature.off() != null ? "flow off (" + feature.off() + ")" : String.format(Locale.ROOT, "flow %d x %d x %d, %d steps, %d things moving in it, %s; last step %.2f ms GPU, %d a second",
                width, HEIGHT, width, steps, movers, blasts.status(), pass.millis(), STEPS_PER_SECOND);
    }
}
