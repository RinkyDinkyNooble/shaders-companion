package com.rinkynooble.shaderscompanion.client;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL42C;
import org.lwjgl.opengl.GL43C;
import org.lwjgl.system.MemoryUtil;

/**
 * The fog's flow (API.md, "Fog", {@code fog_flow}): air simulated as an incompressible fluid in a window of up to
 * {@link #MAX_WIDTH} x {@link #HEIGHT} x {@link #MAX_WIDTH} blocks around the camera, a cell per block, by compute shaders
 * ({@code fog_flow.csh}): the wind and its gusts drive it, walls, glass and closed doors stop it, what moves pushes it,
 * explosions blow it apart ({@link #blast}). It carries the
 * near field's outside air ({@link FogNear}) and is drawn back to it, so fog blows in through an open door, parts behind a
 * car and closes again, and is the world's plain fog where nothing disturbs it. {@link #STEPS_PER_SECOND} steps a second,
 * each a whole solve; only while the pack binds the texture. It is this player's own: nothing in it is synced or saved.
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
    /** Explosions at once, how many steps the air rushes out of one, and how fast at first (blocks a second). */
    private static final int MOST_BLASTS = 4;
    private static final int BLAST_STEPS = 10;
    private static final float BLAST_SPEED = 8.0F;
    /** Steps within which an explosion close by one still blowing is taken for the same; a later one blows anew. */
    private static final int SAME_STEPS = 3;
    /** Explosions remembered, for how long and how far around: the game draws each with some 48 particles over 8 ticks. */
    private static final int MOST_HEARD = 16;
    private static final long HEARD_NANOS = 1_000_000_000L;
    private static final double HEARD_REACH = 8.0;
    /** The same for the large particle, which comes with its explosion. */
    private static final long EMITTER_NANOS = 100_000_000L;
    private static final double EMITTER_REACH = 1.0;

    private static final String[] STAGES = {"STAGE_MASK", "STAGE_MOVE", "STAGE_DIVERGE", "STAGE_PRESSURE", "STAGE_PROJECT", "STAGE_VIEW"};
    private static final int MASK = 0;
    private static final int MOVE = 1;
    private static final int DIVERGE = 2;
    private static final int PRESSURE = 3;
    private static final int PROJECT = 4;
    private static final int VIEW = 5;

    private static final TextureDemand demand = new TextureDemand(CompanionTexture.FOG_FLOW);
    private static boolean checked;
    private static boolean available;
    private static String problem;
    private static final ComputePass.Program[] programs = new ComputePass.Program[STAGES.length];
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

    // The blasts still blowing: where in the world, how many blocks their ball is in radius, steps so far
    private static int blasts;
    private static long blastsSeen;
    private static float lastBall;
    private static final double[] blastX = new double[MOST_BLASTS];
    private static final double[] blastY = new double[MOST_BLASTS];
    private static final double[] blastZ = new double[MOST_BLASTS];
    private static final float[] blastBall = new float[MOST_BLASTS];
    private static final int[] blastSteps = new int[MOST_BLASTS];
    private static final double[] heardAt = new double[MOST_HEARD * 3];
    private static final long[] heardNanos = new long[MOST_HEARD];
    private static int heard;
    private static final float[] blastAt = new float[MOST_BLASTS * 4];
    private static final float[] blastSpeed = new float[MOST_BLASTS];

    /** The picture of {@code /shaderscompanion fog flow} ({@link #view}): a level slice, under it an upright one. */
    static final CompanionTexture VIEW_TEXTURE = new CompanionTexture(CompanionTexture.UNTRACKED, GL11C.GL_RGBA8, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, GL11C.GL_NEAREST);
    private static final int VIEW_SCALE = 4;
    static boolean viewShown;

    private static long steps;

    private FogFlow() {
    }

    /** At startup (render thread): one texel at rest. */
    static void register() {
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

    private static boolean available() {
        if (!checked) {
            checked = true;
            if (!Gl.hasGl43()) {
                problem = "needs OpenGL 4.3";
                return false;
            }
            try {
                for (int i = 0; i < VIEW; i++) {
                    programs[i] = program(i);
                }
                available = true;
            } catch (RuntimeException e) {
                ShadersCompanion.LOGGER.error("Shaders Companion: the fog's flow is off", e);
                problem = "its shader failed (see the log)";
            }
        }
        return available;
    }

    private static ComputePass.Program program(int stage) {
        return new ComputePass.Program(NAME + " " + STAGES[stage], "fog_flow.csh",
                "#define " + STAGES[stage] + "\n" + (stage == MASK ? Shaders.source("lattice_air.glsl") : ""));
    }

    private static int storage(int format, int filter) {
        return Texture3D.storage(format, width, HEIGHT, width, filter, GL12C.GL_CLAMP_TO_EDGE);
    }

    private static void allocate(int newWidth) {
        free();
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

    private static void free() {
        Gl.deleteTexture(flow);
        if (width != 0) {
            for (int id : new int[]{velocity, moved, mask, divergence, pressures[0], pressures[1]}) {
                Gl.deleteTexture(id);
            }
        }
        width = 0;
    }

    /** Not read any more (or another world): the window goes, its video memory with it. */
    static void release() {
        if (width != 0) {
            free();
            register();
            first = true;
        }
    }

    /** Starts over from the near field (another world). */
    static void reset() {
        first = true;
        blasts = 0;
    }

    /** An explosion on the client (render thread): the air rushes out of a ball as wide as it is strong. */
    static void blast(double x, double y, double z, float power) {
        if (width != 0) {
            int i = heard++ % MOST_HEARD;
            heardNanos[i] = System.nanoTime();
            heardAt[i * 3] = x;
            heardAt[i * 3 + 1] = y;
            heardAt[i * 3 + 2] = z;
            blow(x, y, z, power, false);
        }
    }

    /**
     * One of the game's explosion particles (render thread), {@code puff} a small one: an explosion already known draws it,
     * or it is a mod's own and counts as one.
     */
    static void blastParticle(double x, double y, double z, boolean puff) {
        long now = System.nanoTime();
        for (int i = 0; i < Math.min(heard, MOST_HEARD); i++) {
            if (now - heardNanos[i] < (puff ? HEARD_NANOS : EMITTER_NANOS)
                    && Mth.square(heardAt[i * 3] - x) + Mth.square(heardAt[i * 3 + 1] - y) + Mth.square(heardAt[i * 3 + 2] - z) < Mth.square(puff ? HEARD_REACH : EMITTER_REACH)) {
                return;
            }
        }
        if (puff) {
            blow(x, y, z, 2.0F, true);
        } else {
            blast(x, y, z, 4.0F);
        }
    }

    private static void blow(double x, double y, double z, float power, boolean puff) {
        float ball = Mth.clamp(1.1F * power, 1.5F, 8.0F);
        if (width == 0 || !window().inflate(ball).contains(x, y, z)) {
            return;
        }
        int at = blasts;
        for (int i = 0; i < blasts; i++) {
            double apart = Math.sqrt(Mth.square(blastX[i] - x) + Mth.square(blastY[i] - y) + Mth.square(blastZ[i] - z));
            if (apart < blastBall[i] + 2.0) {
                if (puff || blastSteps[i] <= SAME_STEPS) {
                    // Several at once (a mod's many particles, a cluster): one blast, a little larger
                    blastBall[i] = Math.min(8.0F, Math.max(blastBall[i] + (puff && apart > 1.0 ? 0.15F : 0.0F), ball));
                    return;
                }
                at = i;
                break;
            }
        }
        if (at < MOST_BLASTS) {
            blastX[at] = x;
            blastY[at] = y;
            blastZ[at] = z;
            blastBall[at] = ball;
            blastSteps[at] = 0;
            blasts = Math.max(blasts, at + 1);
            blastsSeen++;
        }
    }

    /** The blasts for this step, in the window's cells; those that have blown are dropped. */
    private static void gatherBlasts() {
        int kept = 0;
        for (int i = 0; i < blasts; i++) {
            if (blastSteps[i] >= BLAST_STEPS) {
                continue;
            }
            blastX[kept] = blastX[i];
            blastY[kept] = blastY[i];
            blastZ[kept] = blastZ[i];
            blastBall[kept] = blastBall[i];
            blastSteps[kept] = blastSteps[i] + 1;
            blastAt[kept * 4] = (float) (blastX[kept] - minX);
            blastAt[kept * 4 + 1] = (float) (blastY[kept] - minY);
            blastAt[kept * 4 + 2] = (float) (blastZ[kept] - minZ);
            blastAt[kept * 4 + 3] = lastBall = blastBall[kept];
            blastSpeed[kept] = BLAST_SPEED * (1.0F - (blastSteps[kept] - 1) / (float) BLAST_STEPS);
            kept++;
        }
        blasts = kept;
    }

    private static void blastUniforms(ComputePass.Program program) {
        GL20C.glUniform1i(program.at("u_Blasts"), blasts);
        GL20C.glUniform4fv(program.at("u_BlastAt"), blastAt);
        GL20C.glUniform1fv(program.at("u_BlastSpeed"), blastSpeed);
    }

    /**
     * Each frame after the near field's update (render thread): the steps that are due, at most two. {@code wind} in blocks
     * a second, {x, z}.
     */
    static void frame(ClientLevel level, Vec3 camera, double[] wind, double seconds, boolean paused, float partialTick) {
        long now = System.nanoTime();
        double passed = lastNanos == 0L ? 0.0 : (now - lastNanos) * 1.0e-9;
        lastNanos = now;
        if (!demand.update() || FogNear.width() == 0 || !Lattice.kept() || !available()) {
            release();
            return;
        }
        int wanted = Math.min(MAX_WIDTH, FogNear.width() * 3 / 4);
        if (wanted != width) {
            allocate(wanted);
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
        gatherBlasts();
        pass.startTimer();

        ComputePass.Program program = use(MASK);
        FogNear.windows(program);
        ComputePass.textures(Lattice.cellsTexture(), Lattice.airTexture(), FogNear.texture(), FogNear.passageTexture());
        ComputePass.image(0, mask, GL15C.GL_WRITE_ONLY, GL30C.GL_RG8UI);
        dispatch(8);

        program = use(MOVE);
        GL20C.glUniform3i(program.at("u_Shift"), shiftX, shiftY, shiftZ);
        GL20C.glUniform1i(program.at("u_First"), first ? 1 : 0);
        GL20C.glUniform1f(program.at("u_Step"), (float) STEP);
        GL20C.glUniform1f(program.at("u_Time"), (float) (seconds % 4096.0));
        GL20C.glUniform2f(program.at("u_Wind"), windX, windZ);
        GL20C.glUniform1i(program.at("u_Movers"), movers);
        GL20C.glUniform4fv(program.at("u_MoverAt"), moverAt);
        GL20C.glUniform4fv(program.at("u_MoverHalf"), moverHalf);
        GL20C.glUniform4fv(program.at("u_MoverSpeed"), moverSpeed);
        blastUniforms(program);
        ComputePass.textures(mask, velocity, 0);
        ComputePass.image(0, moved, GL15C.GL_WRITE_ONLY, GL30C.GL_RGBA16F);
        dispatch(8);

        program = use(DIVERGE);
        GL20C.glUniform3i(program.at("u_Shift"), shiftX, shiftY, shiftZ);
        GL20C.glUniform1i(program.at("u_First"), first ? 1 : 0);
        blastUniforms(program);
        ComputePass.textures(mask, moved, pressures[pressure]);
        pressure ^= 1;
        ComputePass.image(0, divergence, GL15C.GL_WRITE_ONLY, GL30C.GL_R32F);
        ComputePass.image(1, pressures[pressure], GL15C.GL_WRITE_ONLY, GL30C.GL_R32F);
        dispatch(8);

        program = use(PRESSURE);
        int colour = program.at("u_Colour");
        ComputePass.textures(mask, divergence, 0);
        ComputePass.image(0, pressures[pressure], GL15C.GL_READ_WRITE, GL30C.GL_R32F);
        for (int i = 0; i < (first ? 4 : 1) * SWEEPS * 2; i++) {
            GL20C.glUniform1i(colour, i & 1);
            dispatch(8);
        }

        program = use(PROJECT);
        GL20C.glUniform2f(program.at("u_Wind"), windX, windZ);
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
        Entity seenFrom = viewer == null || mc.gameRenderer.getMainCamera().isDetached() ? null : viewer.getRootVehicle();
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
        ComputePass.Program program = use(VIEW);
        GL20C.glUniform2f(program.at("u_Wind"), windX, windZ);
        GL20C.glUniform3i(program.at("u_Eye"), Mth.floor(camera.x) - minX, Mth.floor(camera.y) - minY, Mth.floor(camera.z) - minZ);
        GL20C.glUniform1i(program.at("u_Across"), viewAcross());
        ComputePass.textures(mask, flow);
        GL42C.glBindImageTexture(0, VIEW_TEXTURE.glId(), 0, false, 0, GL15C.GL_WRITE_ONLY, GL11C.GL_RGBA8);
        GL43C.glDispatchCompute(width * VIEW_SCALE / 8, (width + HEIGHT) * VIEW_SCALE / 8, 1);
        GL42C.glMemoryBarrier(GL42C.GL_TEXTURE_FETCH_BARRIER_BIT);
    }

    /** The axis the upright slice runs along: the one the camera looks along most, 0 for x, 2 for z. */
    private static int viewAcross() {
        float yaw = Minecraft.getInstance().gameRenderer.getMainCamera().getYRot();
        return Math.abs(Mth.sin(yaw * Mth.DEG_TO_RAD)) > Math.abs(Mth.cos(yaw * Mth.DEG_TO_RAD)) ? 0 : 2;
    }

    static boolean viewReady() {
        return viewShown && width() > 0 && VIEW_TEXTURE.width() > 0;
    }

    static String viewText() {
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

    private static ComputePass.Program use(int stage) {
        ComputePass.Program program = programs[stage];
        GL20C.glUseProgram(program.id);
        GL20C.glUniform3i(program.at("u_Size"), width, HEIGHT, width);
        GL20C.glUniform3i(program.at("u_Min"), minX, minY, minZ);
        return program;
    }

    private static void dispatch(int local) {
        GL43C.glDispatchCompute(width / local, HEIGHT / local, width / local);
        GL42C.glMemoryBarrier(GL42C.GL_TEXTURE_FETCH_BARRIER_BIT | GL42C.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT);
    }

    static String status() {
        if (checked && !available) {
            return "flow off (" + problem + ")";
        }
        return width == 0 ? "no flow (the pack doesn't read it)" : String.format(Locale.ROOT, "flow %d x %d x %d, %d steps, %d things moving in it, %d explosions so far (the last a ball of %.1f blocks; last step %.2f ms GPU, %d a second)",
                width, HEIGHT, width, steps, movers, blastsSeen, lastBall, pass.millis(), STEPS_PER_SECOND);
    }
}
