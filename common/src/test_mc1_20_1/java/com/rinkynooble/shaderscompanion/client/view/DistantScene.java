package com.rinkynooble.shaderscompanion.client.view;

import com.rinkynooble.shaderscompanion.client.far.LayerGuest;
import com.rinkynooble.shaderscompanion.client.gl.Gl;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.system.MemoryUtil;

/** Boxes the size of a player or a vehicle, drawn by distant entities' own pass, for the far terrain's check by hand (FarScene). */
public final class DistantScene implements LayerGuest {
    /** A box standing at x, y, z (the middle of its foot), in a colour of its own. */
    public record Figure(double x, double y, double z, float width, float height, int red, int green, int blue, boolean grounded) {
    }

    private final List<Figure> figures;
    private int vertexArray;
    private int buffer;
    private int texture;

    public DistantScene(List<Figure> figures) {
        this.figures = new ArrayList<>(figures);
    }

    @Override
    public void draw(Layers layers) {
        if (this.vertexArray == 0) {
            this.buffer = GL15C.glGenBuffers();
            this.vertexArray = ViewRenderer.createEntityVertexArray(this.buffer);
            this.texture = GL11C.glGenTextures();
            Gl.bindTexture(this.texture);
            // White, with holes: a texture like a hat's outer layer must not make the pixel see-through where it covers most
            int[] white = new int[64 * 64];
            java.util.Arrays.fill(white, -1);
            GL11C.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_RGBA8, 64, 64, 0, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, white);
            GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_NEAREST);
            GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_NEAREST);
        }
        EntityVertices vertices = new EntityVertices(new DrawnType("entity_cutout_no_cull", null, false, true), EntityCapture.KIND_OPAQUE);
        for (Figure figure : this.figures) {
            double dx = figure.x - layers.cameraX();
            double dy = figure.y - layers.cameraY();
            double dz = figure.z - layers.cameraZ();
            double raise = figure.grounded ? DistantView.raise(figure.y, layers.voxels().at(figure.x, figure.y, figure.z)) : 0.0;
            box(vertices, (float) dx, (float) (dy + raise), (float) dz, figure);
        }
        ByteBuffer memory = MemoryUtil.memAlloc(vertices.count() * EntityVertices.STRIDE);
        vertices.writeTo(memory, 0);
        GL30C.glBindVertexArray(this.vertexArray);
        QuadIndices.bind();
        QuadIndices.ensure(vertices.count() / 4);
        GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, this.buffer);
        GL15C.glBufferData(GL15C.GL_ARRAY_BUFFER, memory, GL15C.GL_STREAM_DRAW);
        MemoryUtil.memFree(memory);
        DistantPass.begin(layers, layers.cameraX(), layers.cameraY(), layers.cameraZ(), this.vertexArray);
        Gl.bindTexture(this.texture);
        DistantPass.draw(0, vertices.count());
        vertices.free();
    }

    private static void box(EntityVertices out, float x, float y, float z, Figure figure) {
        float half = figure.width / 2.0F;
        int colour = figure.red | figure.green << 8 | figure.blue << 16 | 0xFF000000;
        for (int axis = 0; axis < 3; axis++) {
            for (int side = -1; side <= 1; side += 2) {
                for (int corner = 0; corner < 4; corner++) {
                    float u = corner == 1 || corner == 2 ? 1.0F : -1.0F;
                    float v = corner >= 2 ? 1.0F : -1.0F;
                    float[] at = new float[3];
                    at[axis] = side;
                    at[(axis + 1) % 3] = u;
                    at[(axis + 2) % 3] = v;
                    out.add(x + at[0] * half, y + (at[1] + 1.0F) / 2.0F * figure.height, z + at[2] * half, colour, (u + 1.0F) / 2.0F, (v + 1.0F) / 2.0F, 0, 240 << 16,
                            axis == 0 ? side : 0, axis == 1 ? side : 0, axis == 2 ? side : 0, 0);
                }
            }
        }
    }
}
