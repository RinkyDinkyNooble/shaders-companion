package com.rinkynooble.shaderscompanion.client.gl;

import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import org.lwjgl.opengl.GL20C;

/**
 * A linked shader program of the mod's and its uniforms by name. Setting one the program doesn't have does nothing, as in
 * GL: a uniform only one of several variants uses can be set on them all. The program must be in use ({@link #use}).
 */
public final class Program {
    /** GL has -1 for a uniform the program doesn't have. */
    private static final int NOT_ASKED = -2;

    private final int id;
    private final Object2IntOpenHashMap<String> locations = new Object2IntOpenHashMap<>();

    /** Links shaders ({@link Shaders#compile}) and deletes them; throws with GL's log when that fails. */
    public Program(String name, int... shaders) {
        this.id = Shaders.link(name, shaders);
        this.locations.defaultReturnValue(NOT_ASKED);
    }

    public void use() {
        Gl.useProgram(this.id);
    }

    private int at(String uniform) {
        int location = this.locations.getInt(uniform);
        if (location == NOT_ASKED) {
            location = GL20C.glGetUniformLocation(this.id, uniform);
            this.locations.put(uniform, location);
        }
        return location;
    }

    public void set(String uniform, int x) {
        GL20C.glUniform1i(this.at(uniform), x);
    }

    public void set(String uniform, int x, int y, int z) {
        GL20C.glUniform3i(this.at(uniform), x, y, z);
    }

    public void set(String uniform, float x) {
        GL20C.glUniform1f(this.at(uniform), x);
    }

    public void set(String uniform, float x, float y) {
        GL20C.glUniform2f(this.at(uniform), x, y);
    }

    public void set(String uniform, float x, float y, float z) {
        GL20C.glUniform3f(this.at(uniform), x, y, z);
    }

    public void set(String uniform, float x, float y, float z, float w) {
        GL20C.glUniform4f(this.at(uniform), x, y, z, w);
    }

    /** An array of floats. */
    public void setFloats(String uniform, float[] values) {
        GL20C.glUniform1fv(this.at(uniform), values);
    }

    /** An array of vec4, or one. */
    public void setVectors(String uniform, float[] values) {
        GL20C.glUniform4fv(this.at(uniform), values);
    }

    /** A mat4, column by column. */
    public void setMatrix(String uniform, float[] values) {
        GL20C.glUniformMatrix4fv(this.at(uniform), false, values);
    }
}
