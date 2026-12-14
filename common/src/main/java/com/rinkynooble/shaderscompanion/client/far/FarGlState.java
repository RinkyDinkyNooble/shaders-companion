package com.rinkynooble.shaderscompanion.client.far;

import com.rinkynooble.shaderscompanion.client.gl.Gl;
import com.rinkynooble.shaderscompanion.client.gl.GlState;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL31C;
import org.lwjgl.opengl.GL32C;
import org.lwjgl.opengl.GL40C;
import org.lwjgl.opengl.GL43C;
import org.lwjgl.opengl.GL45C;
import org.lwjgl.opengl.GL46C;

/**
 * The GL state the far terrain's selection and draws touch, read before and put back after: {@link GlState}'s, and the
 * vertex array, the array, copy, indirect and storage buffer bindings (generic and indexed 0 to 6, with their ranges),
 * clip control, the cull face, the front face and the first clip distance.
 */
record FarGlState(GlState state, int vertexArray, int arrayBuffer, int copyRead, int copyWrite, int drawIndirect, int parameter, int storage, int[] storageIndexed,
                  long[] storageStart, long[] storageSize, int clipOrigin, int clipDepth, int cullFace, int frontFace, boolean clipDistance) {
    private static final int STORAGE_BINDINGS = 7;

    static FarGlState capture() {
        GlState state = GlState.capture();
        int[] indexed = new int[STORAGE_BINDINGS];
        long[] start = new long[STORAGE_BINDINGS];
        long[] size = new long[STORAGE_BINDINGS];
        for (int i = 0; i < STORAGE_BINDINGS; i++) {
            indexed[i] = GL30C.glGetIntegeri(GL43C.GL_SHADER_STORAGE_BUFFER_BINDING, i);
            start[i] = GL32C.glGetInteger64i(GL43C.GL_SHADER_STORAGE_BUFFER_START, i);
            size[i] = GL32C.glGetInteger64i(GL43C.GL_SHADER_STORAGE_BUFFER_SIZE, i);
        }
        boolean clipControl = FarGl.hasClipControl();
        return new FarGlState(state, GL11C.glGetInteger(GL30C.GL_VERTEX_ARRAY_BINDING), GL11C.glGetInteger(GL15C.GL_ARRAY_BUFFER_BINDING),
                GL11C.glGetInteger(GL31C.GL_COPY_READ_BUFFER), GL11C.glGetInteger(GL31C.GL_COPY_WRITE_BUFFER),
                GL11C.glGetInteger(GL40C.GL_DRAW_INDIRECT_BUFFER_BINDING), FarGl.countFromGpu() ? GL11C.glGetInteger(GL46C.GL_PARAMETER_BUFFER_BINDING) : 0,
                GL11C.glGetInteger(GL43C.GL_SHADER_STORAGE_BUFFER_BINDING), indexed, start, size,
                clipControl ? GL11C.glGetInteger(GL45C.GL_CLIP_ORIGIN) : 0, clipControl ? GL11C.glGetInteger(GL45C.GL_CLIP_DEPTH_MODE) : 0,
                GL11C.glGetInteger(GL11C.GL_CULL_FACE_MODE), GL11C.glGetInteger(GL11C.GL_FRONT_FACE), GL11C.glIsEnabled(GL30C.GL_CLIP_DISTANCE0));
    }

    void restore() {
        if (clipOrigin != 0) {
            FarGl.clipControl(clipOrigin, clipDepth);
        }
        if (clipDistance) {
            GL11C.glEnable(GL30C.GL_CLIP_DISTANCE0);
        } else {
            GL11C.glDisable(GL30C.GL_CLIP_DISTANCE0);
        }
        GL11C.glCullFace(cullFace);
        GL11C.glFrontFace(frontFace);
        for (int i = 0; i < STORAGE_BINDINGS; i++) {
            int buffer = alive(storageIndexed[i]);
            if (buffer != 0 && storageSize[i] > 0) {
                GL30C.glBindBufferRange(GL43C.GL_SHADER_STORAGE_BUFFER, i, buffer, storageStart[i], storageSize[i]);
            } else {
                GL30C.glBindBufferBase(GL43C.GL_SHADER_STORAGE_BUFFER, i, buffer);
            }
        }
        GL15C.glBindBuffer(GL43C.GL_SHADER_STORAGE_BUFFER, alive(storage));
        GL15C.glBindBuffer(GL40C.GL_DRAW_INDIRECT_BUFFER, alive(drawIndirect));
        if (FarGl.countFromGpu()) {
            GL15C.glBindBuffer(GL46C.GL_PARAMETER_BUFFER, alive(parameter));
        }
        GL15C.glBindBuffer(GL31C.GL_COPY_READ_BUFFER, alive(copyRead));
        GL15C.glBindBuffer(GL31C.GL_COPY_WRITE_BUFFER, alive(copyWrite));
        // GlState sets every draw buffer's colour mask, also where a draw left them different from each other, and unbinds
        // the vertex array (and tells Minecraft's buffer uploader); the real one goes back after it
        state.restore();
        Gl.bindVertexArray(vertexArray != 0 && GL30C.glIsVertexArray(vertexArray) ? vertexArray : 0);
        Gl.bindBuffer(GL15C.GL_ARRAY_BUFFER, alive(arrayBuffer));
    }

    private static int alive(int buffer) {
        return buffer != 0 && GL15C.glIsBuffer(buffer) ? buffer : 0;
    }
}
