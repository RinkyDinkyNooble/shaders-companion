package com.rinkynooble.shaderscompanion.client.gl;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.client.game.Frame;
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
 * GPU time ({@link GpuReadback}). The units have no sampler object meanwhile: since 1.21.5 Minecraft
 * leaves one on each it drew with, and an integer texture read through a linear one reads as zero. Not every driver can
 * ({@link #missing}).
 */
public final class ComputePass {
    private static final int[] IMAGE = {GL42C.GL_IMAGE_BINDING_NAME, GL42C.GL_IMAGE_BINDING_LEVEL, GL42C.GL_IMAGE_BINDING_LAYERED,
            GL42C.GL_IMAGE_BINDING_LAYER, GL42C.GL_IMAGE_BINDING_ACCESS, GL42C.GL_IMAGE_BINDING_FORMAT};
    private static boolean missingLogged;

    private final int[] textures;
    private final int[] samplers;
    private final int[][] images;
    private int program;
    private int activeUnit;
    /** What is measured between {@link #startTimer} and {@link #stopTimer}. */
    private final GpuReadback times = new GpuReadback(0, 2);
    private double millis;
    private double millisMost;

    /** @param units texture units used, from 0 on; @param images image units used, from 0 on */
    public ComputePass(int units, int images) {
        this.textures = new int[units];
        this.samplers = new int[units];
        this.images = new int[images][IMAGE.length];
    }

    /** Why the driver can't do the mod's compute work, or null (the textures it writes are cleared with OpenGL 4.4's glClearTexImage). */
    public static String missing() {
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

    /** A compute program of the mod's; {@code defines} go in after its #version line. */
    public static Program program(String name, String file, String defines) {
        return new Program(name, Shaders.compile(GL43C.GL_COMPUTE_SHADER, file, defines));
    }

    public void begin() {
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

    public void end() {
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
        Gl.useProgram(this.program);
    }

    /** Binds 3D textures to the units from 0 on. */
    public static void textures(int... ids) {
        for (int unit = 0; unit < ids.length; unit++) {
            GL13C.glActiveTexture(GL13C.GL_TEXTURE0 + unit);
            GL11C.glBindTexture(GL12C.GL_TEXTURE_3D, ids[unit]);
        }
    }

    /** Binds a 3D texture to an image unit. */
    public static void image(int unit, int id, int access, int format) {
        GL42C.glBindImageTexture(unit, id, 0, true, 0, access, format);
    }

    /** Between this and {@link #stopTimer} is measured, unless the last measurements aren't in yet. */
    public void startTimer() {
        this.times.poll(this::measured);
        this.times.begin(0);
        this.times.stamp(0);
    }

    public void stopTimer() {
        this.times.stamp(1);
        this.times.end();
    }

    private void measured(GpuReadback.Frame work) {
        this.millis = work.nanos(0, 1) / 1.0e6;
        this.millisMost = Math.max(this.millisMost, this.millis);
    }

    /** The latest finished measurement in milliseconds, 0 before the first. */
    public double millis() {
        this.times.poll(this::measured);
        return this.millis;
    }

    public double millisMost() {
        return this.millisMost;
    }
}
