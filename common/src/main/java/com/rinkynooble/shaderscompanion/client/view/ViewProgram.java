package com.rinkynooble.shaderscompanion.client.view;

import com.rinkynooble.shaderscompanion.client.gl.Gl;
import com.rinkynooble.shaderscompanion.client.gl.Shaders;
import java.nio.FloatBuffer;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;

/**
 * One of the mod's shader programs (assets/shaderscompanion/shaders/&lt;name&gt;.vsh and .fsh, the latter with
 * view_cut.glsl), with the uniforms every view sets: its projection, depth scale, cut plane and camera offset.
 */
final class ViewProgram {
    /** The fragment outputs, in the order of the framebuffers' colour attachments. */
    static final String[] OUTPUTS = {"outAlbedo", "outData", "outDistance", "outPreview"};
    /** The distance output's index in {@link #OUTPUTS}. */
    static final int DISTANCE_OUTPUT = 2;
    /**
     * Makes a program draw a lamp's shadow map: the depth alone, which is the distance along the lamp's direction as a share of
     * its reach (what {@link #use} gives as the depth is then 1 / reach), of what is at least the near plane's distance away.
     */
    static final String SHADOW = "#define LAMP_SHADOW\n";
    /** Surfaces along a view's cut plane closer than this in front of it are left out with what is behind it (view_cut.glsl). */
    static final float SURFACE_MARGIN = 0.01F;

    final int id;
    private final int viewProjection;
    private final int logDepth;
    private final int near;
    private final int clipPlane;
    private final int camera;

    ViewProgram(String name, String[] attributes, int[] locations) {
        this(name, "", attributes, locations);
    }

    /** Compiles and links the program, with its vertex attributes at the given locations and the vertex shader's defines. */
    ViewProgram(String name, String defines, String[] attributes, int[] locations) {
        this(name, defines, "", attributes, locations);
    }

    /** As above, with defines for the fragment shader too ({@link #SHADOW}). */
    ViewProgram(String name, String defines, String fragmentDefines, String[] attributes, int[] locations) {
        int vertex = Shaders.compile(GL20C.GL_VERTEX_SHADER, name + ".vsh", defines);
        int fragment = Shaders.compile(GL20C.GL_FRAGMENT_SHADER, name + ".fsh",
                fragmentDefines + "#define SURFACE_MARGIN " + SURFACE_MARGIN + "\n" + Shaders.source("view_cut.glsl"));
        this.id = Shaders.link(name, program -> {
            for (int i = 0; i < attributes.length; i++) {
                GL20C.glBindAttribLocation(program, locations[i], attributes[i]);
            }
            for (int i = 0; i < OUTPUTS.length; i++) {
                GL30C.glBindFragDataLocation(program, i, OUTPUTS[i]);
            }
        }, vertex, fragment);
        this.viewProjection = uniform("u_ViewProjection");
        this.logDepth = uniform("u_LogDepth");
        this.near = uniform("u_Near");
        this.clipPlane = uniform("u_ClipPlane");
        this.camera = uniform("u_Camera");
    }

    /** A uniform's location, -1 when the program doesn't use it. */
    int uniform(String name) {
        return GL20C.glGetUniformLocation(this.id, name);
    }

    /**
     * Binds the program for a view.
     *
     * @param matrix    the view's projection times its view matrix
     * @param depth     1 / log2(far / near)
     * @param nearPlane the near plane's distance
     * @param plane     the view's cut plane: in front of it where dot(xyz, position) + w is 0 or more
     * @param offset    the camera relative to the view's origin
     */
    void use(FloatBuffer matrix, float depth, float nearPlane, float[] plane, float[] offset) {
        Gl.useProgram(this.id);
        GL20C.glUniformMatrix4fv(this.viewProjection, false, matrix);
        GL20C.glUniform1f(this.logDepth, depth);
        GL20C.glUniform1f(this.near, nearPlane);
        GL20C.glUniform4f(this.clipPlane, plane[0], plane[1], plane[2], plane[3]);
        GL20C.glUniform3f(this.camera, offset[0], offset[1], offset[2]);
    }

    /** Moves the bound program's camera offset (the camera relative to the view's origin). */
    void setCamera(float x, float y, float z) {
        GL20C.glUniform3f(this.camera, x, y, z);
    }
}
