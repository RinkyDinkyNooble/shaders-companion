package com.rinkynooble.shaderscompanion.client.view;

import com.rinkynooble.shaderscompanion.client.far.LayerGuest;
import com.rinkynooble.shaderscompanion.client.gl.Gl;
import com.rinkynooble.shaderscompanion.client.gl.Program;
import com.rinkynooble.shaderscompanion.client.gl.Shaders;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL32C;

/** The program that draws distant entities' vertices ({@link EntityVertices}) into the far terrain's opaque layer. Render thread. */
final class DistantPass {
    private static Program program;

    private DistantPass() {
    }

    /** Puts the program in use for this frame's layer, for vertices relative to x, y, z; the textures go on unit 0. */
    static void begin(LayerGuest.Layers layers, double x, double y, double z, int vertexArray) {
        boolean reverseZ = layers.logDepth() == 0.0F;
        if (program == null) {
            String depth = reverseZ ? "" : "#define LOG_DEPTH\n";
            program = new Program("distant entities", Shaders.compile(GL20C.GL_VERTEX_SHADER, "far_entity.vsh", EntityVertices.DEFINES + depth),
                    Shaders.compile(GL20C.GL_FRAGMENT_SHADER, "far_entity.fsh", depth));
        }
        program.use();
        program.setMatrix("u_ViewProjection", layers.viewProjection());
        program.set("u_Offset", (float) (x - layers.cameraX()), (float) (y - layers.cameraY()), (float) (z - layers.cameraZ()));
        program.set("u_Jitter", layers.jitterX(), layers.jitterY());
        program.set("u_ViewZ", layers.viewZ()[0], layers.viewZ()[1], layers.viewZ()[2], layers.viewZ()[3]);
        program.set("u_K", layers.k());
        program.set("u_LogDepth", layers.logDepth());
        program.set("u_Near", layers.near());
        program.set("u_DepthMapping", layers.depthA(), layers.depthB());
        program.set("u_FarNear", layers.depthNear());
        program.set("u_Texture", 0);
        Gl.disableCull();
        // Overlay layers (eyes, armour, clothing) lie exactly on the model's surface
        Gl.depthFunc(reverseZ ? GL11C.GL_GEQUAL : GL11C.GL_LEQUAL);
        Gl.bindVertexArray(vertexArray);
    }

    /** Draws quads with the bound texture. */
    static void draw(int firstVertex, int vertices) {
        GL32C.glDrawElementsBaseVertex(GL11C.GL_TRIANGLES, vertices / 4 * 6, GL11C.GL_UNSIGNED_INT, 0L, firstVertex);
    }
}
