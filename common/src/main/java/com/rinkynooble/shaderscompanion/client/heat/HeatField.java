package com.rinkynooble.shaderscompanion.client.heat;

import com.rinkynooble.shaderscompanion.client.gl.ComputePass;
import com.rinkynooble.shaderscompanion.client.gl.Gl;
import com.rinkynooble.shaderscompanion.client.gl.PixelTransfer;
import com.rinkynooble.shaderscompanion.client.gl.Program;
import com.rinkynooble.shaderscompanion.client.gl.Texture3D;
import com.rinkynooble.shaderscompanion.client.lattice.Lattice;
import com.rinkynooble.shaderscompanion.client.material.HeatReader;
import com.rinkynooble.shaderscompanion.client.pack.Feature;
import java.nio.FloatBuffer;
import java.util.List;
import java.util.Locale;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL42C;
import org.lwjgl.opengl.GL43C;
import org.lwjgl.system.MemoryUtil;

/**
 * The hot air around the camera (API.md, "Heat", {@code heat_field}): how much hotter than its surroundings the air is, a
 * cell per block, worked out from the hot blocks in the lattice by a compute shader of the mod's own ({@code
 * heat_flow.csh}), {@link #STEPS_PER_SECOND} steps a second. Only a box around the hot blocks is worked out, and nothing
 * while there are none. It belongs to the world: a block's texel is its position modulo the window, so it holds still while
 * the camera moves. An error here takes only the field away ({@link #feature}).
 */
final class HeatField {
    static final String NAME = "heat_field";
    private static final int MAX_WIDTH = 128;
    static final int HEIGHT = Lattice.HEIGHT;
    private static final int STEPS_PER_SECOND = 20;
    private static final double STEP = 1.0 / STEPS_PER_SECOND;
    /** Steps when the field starts, so a lava lake doesn't heat up before the player's eyes, and how many of them a frame does. */
    private static final int FIRST_STEPS = 72;
    private static final int FIRST_PER_FRAME = 8;
    /** Blocks of a compute group along each side: the box is made of whole ones. */
    private static final int GROUP = 8;
    private static final int SECTION = 16;
    /** How far hot air is followed from the sections with hot blocks: to the sides, down and up. */
    private static final int BESIDE = 8;
    private static final int UNDER = 8;
    private static final int OVER = 32;
    /** Hot structures of other mods at most (MOST in heat_flow.csh). */
    private static final int MOST_STRUCTURES = 16;
    /** Seconds after which a box that hot blocks have left is let go: the air has cooled by then. */
    private static final double KEEP = 10.0;

    private static final Feature feature = new Feature("Thermal Air Simulation's hot air", HeatField::free);
    private static final ComputePass pass = new ComputePass(2, 1);
    private static Program program;
    private static int width;
    /** What the last step wrote, and the one before. */
    private static int texture;
    private static int other;

    /** The box the texture holds, from the lowest block to the one past the highest; empty while there is no hot air. */
    private static final Box held = new Box();
    /** The boxes around the hot blocks since {@link #keptSince}, and in the time before that. */
    private static final Box recent = new Box();
    private static final Box before = new Box();
    private static double keptSince;
    private static List<HeatReader.Structure> structures = List.of();
    private static double owed;
    private static int firstSteps;
    private static int stepsLastFrame;

    /** A box of blocks; empty while its corners are the same. */
    static final class Box {
        int minX;
        int minY;
        int minZ;
        int maxX;
        int maxY;
        int maxZ;

        boolean empty() {
            return this.maxX <= this.minX || this.maxY <= this.minY || this.maxZ <= this.minZ;
        }

        /** Whether two boxes have a block in common: not after a teleport. */
        boolean meets(Box box) {
            return this.minX < box.maxX && box.minX < this.maxX && this.minY < box.maxY && box.minY < this.maxY && this.minZ < box.maxZ && box.minZ < this.maxZ;
        }

        void clear() {
            this.set(0, 0, 0, 0, 0, 0);
        }

        void set(int x0, int y0, int z0, int x1, int y1, int z1) {
            this.minX = x0;
            this.minY = y0;
            this.minZ = z0;
            this.maxX = x1;
            this.maxY = y1;
            this.maxZ = z1;
        }

        void set(Box box) {
            this.set(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ);
        }

        void add(Box box) {
            if (box.empty()) {
                return;
            }
            if (this.empty()) {
                this.set(box);
            } else {
                this.set(Math.min(this.minX, box.minX), Math.min(this.minY, box.minY), Math.min(this.minZ, box.minZ),
                        Math.max(this.maxX, box.maxX), Math.max(this.maxY, box.maxY), Math.max(this.maxZ, box.maxZ));
            }
        }

        /** Cuts off what lies outside a window. */
        void clip(int x0, int y0, int z0, int x1, int y1, int z1) {
            this.set(Math.max(this.minX, x0), Math.max(this.minY, y0), Math.max(this.minZ, z0),
                    Math.min(this.maxX, x1), Math.min(this.maxY, y1), Math.min(this.maxZ, z1));
            if (this.empty()) {
                this.clear();
            }
        }
    }

    private HeatField() {
    }

    /** At startup (render thread): one texel without heat, so a pack that binds it early reads something sane. */
    static void placeholder() {
        texture = Texture3D.placeholder(GL30C.GL_R16F, GL11C.GL_REPEAT, 0, 0, 0, 0);
    }

    static int texture() {
        return texture;
    }

    /** The field's width in blocks while there is one. */
    static int width() {
        return width;
    }

    /** The box with hot air in it; empty while there is none. */
    static Box box() {
        return held;
    }

    /** Another world, or the heat isn't kept any more: nothing the field holds is right. */
    static void reset() {
        held.clear();
        recent.clear();
        before.clear();
        structures = List.of();
        owed = 0.0;
        firstSteps = 0;
    }

    /** The hot structures around, nearest first. */
    static void structures(List<HeatReader.Structure> found) {
        structures = found.size() > MOST_STRUCTURES ? found.subList(0, MOST_STRUCTURES) : found;
    }

    static void release(String why) {
        feature.stop(why);
    }

    private static void free() {
        reset();
        if (width != 0) {
            width = 0;
            Gl.deleteTexture(texture);
            Gl.deleteTexture(other);
            other = 0;
            placeholder();
        }
    }

    /**
     * Each frame after the lattice's update (render thread).
     *
     * @param seconds a clock that runs with the world, {@code passed} what has passed on it since the last frame
     * @param wind blocks a second, {x, z}
     */
    static void update(double seconds, double passed, double[] wind, float rain) {
        String why = Lattice.kept() ? ComputePass.missing() : "waiting for the lattice";
        if (why != null) {
            feature.stop(why);
            return;
        }
        feature.run(() -> work(seconds, passed, wind, rain));
    }

    private static void work(double seconds, double passed, double[] wind, float rain) {
        stepsLastFrame = 0;
        Box wanted = wanted(seconds);
        if (wanted.empty()) {
            held.clear();
            owed = 0.0;
            feature.link();
            return;
        }
        if (program == null) {
            program = ComputePass.program("heat_flow", "heat_flow.csh", "");
        }
        int wantedWidth = Math.min(MAX_WIDTH, Lattice.width());
        if (wantedWidth != width) {
            allocate(wantedWidth);
        }
        feature.link();
        if (!held.meets(wanted)) {
            firstSteps = FIRST_STEPS;
        }
        owed = Math.min(owed + passed, 3.0 * STEP);
        int steps = Math.min(firstSteps, FIRST_PER_FRAME);
        firstSteps -= steps;
        for (; owed >= STEP; owed -= STEP) {
            steps++;
        }
        if (steps == 0) {
            return;
        }
        pass.begin();
        try {
            pass.startTimer();
            program.use();
            program.set("u_LatticeSize", Lattice.width(), Lattice.HEIGHT, Lattice.width());
            program.set("u_FieldSize", width, HEIGHT, width);
            program.set("u_Wind", (float) wind[0], (float) wind[1]);
            program.set("u_Rain", rain);
            program.set("u_Step", (float) STEP);
            program.set("u_BoxMin", wanted.minX, wanted.minY, wanted.minZ);
            program.set("u_Structures", structures.size());
            for (int i = 0; i < structures.size(); i++) {
                HeatReader.Structure hot = structures.get(i);
                program.set("u_StructureMin[" + i + "]", hot.min().getX(), hot.min().getY(), hot.min().getZ());
                program.set("u_StructureMax[" + i + "]", hot.max().getX(), hot.max().getY(), hot.max().getZ());
                program.set("u_StructureHeat[" + i + "]", hot.heat());
            }
            for (int i = 0; i < steps; i++) {
                step(wanted);
            }
            pass.stopTimer();
        } finally {
            pass.end();
        }
        stepsLastFrame = steps;
    }

    private static void step(Box box) {
        program.set("u_HeldMin", held.minX, held.minY, held.minZ);
        program.set("u_HeldMax", held.maxX, held.maxY, held.maxZ);
        ComputePass.textures(Lattice.airTexture(), texture);
        ComputePass.image(0, other, GL15C.GL_WRITE_ONLY, GL30C.GL_R16F);
        GL43C.glDispatchCompute((box.maxX - box.minX) / GROUP, (box.maxY - box.minY) / GROUP, (box.maxZ - box.minZ) / GROUP);
        GL42C.glMemoryBarrier(GL42C.GL_TEXTURE_FETCH_BARRIER_BIT | GL42C.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT);
        int written = other;
        other = texture;
        texture = written;
        held.set(box);
    }

    private static void allocate(int newWidth) {
        reset();
        Gl.deleteTexture(texture);
        if (width != 0) {
            Gl.deleteTexture(other);
        }
        width = newWidth;
        texture = Texture3D.storage(GL30C.GL_R16F, width, HEIGHT, width, GL11C.GL_LINEAR, GL11C.GL_REPEAT);
        other = Texture3D.storage(GL30C.GL_R16F, width, HEIGHT, width, GL11C.GL_LINEAR, GL11C.GL_REPEAT);
    }

    /** The box to work out: around the hot blocks there are, and those there were within the last {@link #KEEP} seconds. */
    private static Box wanted(double seconds) {
        if (seconds < keptSince || seconds > keptSince + KEEP) {
            before.set(recent);
            recent.clear();
            keptSince = seconds;
        }
        int sections = Math.min(MAX_WIDTH, Lattice.width()) / SECTION;
        int middleX = Lattice.minX() / SECTION + Lattice.width() / SECTION / 2;
        int middleZ = Lattice.minZ() / SECTION + Lattice.width() / SECTION / 2;
        int lowX = middleX - sections / 2;
        int lowY = Lattice.minY() / SECTION;
        int lowZ = middleZ - sections / 2;
        Box hot = new Box();
        Box one = new Box();
        for (int y = lowY; y < lowY + HEIGHT / SECTION; y++) {
            for (int z = lowZ; z < lowZ + sections; z++) {
                for (int x = lowX; x < lowX + sections; x++) {
                    if (Lattice.hot(x, y, z)) {
                        one.set(x * SECTION, y * SECTION, z * SECTION, (x + 1) * SECTION, (y + 1) * SECTION, (z + 1) * SECTION);
                        hot.add(one);
                    }
                }
            }
        }
        for (HeatReader.Structure structure : structures) {
            one.set(floor(structure.min().getX()), floor(structure.min().getY()), floor(structure.min().getZ()),
                    floor(structure.max().getX()) + SECTION, floor(structure.max().getY()) + SECTION, floor(structure.max().getZ()) + SECTION);
            hot.add(one);
        }
        if (!hot.empty()) {
            hot.set(hot.minX - BESIDE, hot.minY - UNDER, hot.minZ - BESIDE, hot.maxX + BESIDE, hot.maxY + OVER, hot.maxZ + BESIDE);
            recent.add(hot);
        }
        Box all = new Box();
        all.set(before);
        all.add(recent);
        all.clip(lowX * SECTION, lowY * SECTION, lowZ * SECTION, (lowX + sections) * SECTION, lowY * SECTION + HEIGHT, (lowZ + sections) * SECTION);
        return all;
    }

    private static int floor(int block) {
        return Math.floorDiv(block, SECTION) * SECTION;
    }

    static String status() {
        if (feature.off() != null) {
            return "hot air off (" + feature.off() + ")";
        }
        return held.empty() ? "no hot block near" : String.format(Locale.ROOT, "hot air in %d x %d x %d blocks, %d steps last frame (last %.2f ms GPU, most %.2f)",
                held.maxX - held.minX, held.maxY - held.minY, held.maxZ - held.minZ, stepsLastFrame, pass.millis(), pass.millisMost());
    }

    /** For the status command: the heat of the air in a block, read back from the GPU. */
    static float at(int x, int y, int z) {
        if (width == 0 || x < held.minX || y < held.minY || z < held.minZ || x >= held.maxX || y >= held.maxY || z >= held.maxZ) {
            return 0.0F;
        }
        FloatBuffer out = MemoryUtil.memAllocFloat(width * HEIGHT * width);
        try (PixelTransfer transfer = PixelTransfer.save3D()) {
            GL11C.glBindTexture(GL12C.GL_TEXTURE_3D, texture);
            GL11C.glGetTexImage(GL12C.GL_TEXTURE_3D, 0, GL11C.GL_RED, GL11C.GL_FLOAT, out);
            return out.get(((z & width - 1) * HEIGHT + (y & HEIGHT - 1)) * width + (x & width - 1));
        } finally {
            MemoryUtil.memFree(out);
        }
    }
}
