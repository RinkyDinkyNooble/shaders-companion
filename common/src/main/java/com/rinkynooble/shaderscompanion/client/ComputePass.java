package com.rinkynooble.shaderscompanion.client;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import java.util.HashMap;
import java.util.Map;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL33C;
import org.lwjgl.opengl.GL42C;
import org.lwjgl.opengl.GL43C;

/**
 * Compute work of the mod's own within a frame (render thread): what it changes of the GL state, put back by {@link #end}
 * (the program, the active unit, the 3D textures and the sampler objects of the first units, the first image units), and its
 * GPU time, from timestamps read a few frames later. The units have no sampler object meanwhile: since 1.21.5 Minecraft
 * leaves one on each it drew with, and an integer texture read through a linear one reads as zero. Not every driver can
 * ({@link #missing}).
 */
final class ComputePass {
    private static final int[] IMAGE = {GL42C.GL_IMAGE_BINDING_NAME, GL42C.GL_IMAGE_BINDING_LEVEL, GL42C.GL_IMAGE_BINDING_LAYERED,
            GL42C.GL_IMAGE_BINDING_LAYER, GL42C.GL_IMAGE_BINDING_ACCESS, GL42C.GL_IMAGE_BINDING_FORMAT};
    private static final int TIMERS = 4;
    private static boolean missingLogged;

    private final int[] textures;
    private final int[] samplers;
    private final int[][] images;
    private int program;
    private int activeUnit;
    /** A pair of timestamp queries per measurement: start and end. */
    private final int[] queries = new int[TIMERS * 2];
    private final boolean[] pending = new boolean[TIMERS];
    private int nextTimer;
    private double millis;
    private double millisMost;

    /** @param units texture units used, from 0 on; @param images image units used, from 0 on */
    ComputePass(int units, int images) {
        this.textures = new int[units];
        this.samplers = new int[units];
        this.images = new int[images][IMAGE.length];
    }

    /** Why the driver can't do the mod's compute work, or null (the textures it writes are cleared with OpenGL 4.4's glClearTexImage). */
    static String missing() {
        if (Gl.hasGl43() && Gl.hasClearTexImage()) {
            return null;
        }
        if (!missingLogged) {
            missingLogged = true;
            ShadersCompanion.LOGGER.warn("Shaders Companion: the lattice's openness field and the fog's near field and flow are off: they need OpenGL 4.4 or its extensions (the context reports {})",
                    Gl.versionString());
        }
        return "needs OpenGL 4.4";
    }

    /** A compute program, and where its uniforms are. */
    static final class Program {
        final int id;
        private final Map<String, Integer> uniforms = new HashMap<>();

        Program(String name, String file, String defines) {
            this.id = Shaders.link(name, Shaders.compile(GL43C.GL_COMPUTE_SHADER, file, defines));
        }

        int at(String uniform) {
            return this.uniforms.computeIfAbsent(uniform, name -> GL20C.glGetUniformLocation(this.id, name));
        }
    }

    void begin() {
        this.program = GL11C.glGetInteger(GL20C.GL_CURRENT_PROGRAM);
        this.activeUnit = GL11C.glGetInteger(GL13C.GL_ACTIVE_TEXTURE);
        for (int unit = 0; unit < this.textures.length; unit++) {
            GL13C.glActiveTexture(GL13C.GL_TEXTURE0 + unit);
            this.textures[unit] = GL11C.glGetInteger(GL12C.GL_TEXTURE_BINDING_3D);
            this.samplers[unit] = GL11C.glGetInteger(GL33C.GL_SAMPLER_BINDING);
            if (this.samplers[unit] != 0) {
                GL33C.glBindSampler(unit, 0);
            }
        }
        for (int unit = 0; unit < this.images.length; unit++) {
            for (int i = 0; i < IMAGE.length; i++) {
                this.images[unit][i] = GL30C.glGetIntegeri(IMAGE[i], unit);
            }
        }
    }

    void end() {
        textures(this.textures);
        for (int unit = 0; unit < this.samplers.length; unit++) {
            if (this.samplers[unit] != 0 && GL33C.glIsSampler(this.samplers[unit])) {
                GL33C.glBindSampler(unit, this.samplers[unit]);
            }
        }
        for (int unit = 0; unit < this.images.length; unit++) {
            int[] was = this.images[unit];
            if (was[0] != 0) {
                GL42C.glBindImageTexture(unit, was[0], was[1], was[2] != 0, was[3], was[4], was[5]);
            } else {
                GL42C.glBindImageTexture(unit, 0, 0, false, 0, GL15C.GL_READ_ONLY, GL11C.GL_RGBA8);
            }
        }
        GL13C.glActiveTexture(this.activeUnit);
        GL20C.glUseProgram(this.program);
    }

    /** Binds 3D textures to the units from 0 on. */
    static void textures(int... ids) {
        for (int unit = 0; unit < ids.length; unit++) {
            GL13C.glActiveTexture(GL13C.GL_TEXTURE0 + unit);
            GL11C.glBindTexture(GL12C.GL_TEXTURE_3D, ids[unit]);
        }
    }

    /** Binds a 3D texture to an image unit. */
    static void image(int unit, int id, int access, int format) {
        GL42C.glBindImageTexture(unit, id, 0, true, 0, access, format);
    }

    /** Between this and {@link #stopTimer} is measured, unless the last {@link #TIMERS} measurements aren't in yet. */
    void startTimer() {
        if (this.queries[0] == 0) {
            GL15C.glGenQueries(this.queries);
        }
        readTimers();
        if (!this.pending[this.nextTimer]) {
            GL33C.glQueryCounter(this.queries[this.nextTimer * 2], GL33C.GL_TIMESTAMP);
        }
    }

    void stopTimer() {
        if (!this.pending[this.nextTimer]) {
            GL33C.glQueryCounter(this.queries[this.nextTimer * 2 + 1], GL33C.GL_TIMESTAMP);
            this.pending[this.nextTimer] = true;
            this.nextTimer = (this.nextTimer + 1) % TIMERS;
        }
    }

    private void readTimers() {
        // Oldest first, so the newest finished measurement is the one kept
        for (int k = 0; k < TIMERS; k++) {
            int i = (this.nextTimer + k) % TIMERS;
            if (this.pending[i] && GL15C.glGetQueryObjecti(this.queries[i * 2 + 1], GL15C.GL_QUERY_RESULT_AVAILABLE) != 0) {
                this.millis = (GL33C.glGetQueryObjectui64(this.queries[i * 2 + 1], GL15C.GL_QUERY_RESULT)
                        - GL33C.glGetQueryObjectui64(this.queries[i * 2], GL15C.GL_QUERY_RESULT)) / 1.0e6;
                this.millisMost = Math.max(this.millisMost, this.millis);
                this.pending[i] = false;
            }
        }
    }

    /** The latest finished measurement in milliseconds, 0 before the first. */
    double millis() {
        readTimers();
        return this.millis;
    }

    double millisMost() {
        return this.millisMost;
    }
}
