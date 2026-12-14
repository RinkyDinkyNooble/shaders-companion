package com.rinkynooble.shaderscompanion.client.view;

import java.nio.IntBuffer;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.system.MemoryUtil;

/** An element buffer that draws quads as two triangles each, shared by everything the views draw; it grows with the most quads asked for. */
final class QuadIndices {
    private static int buffer;
    private static int capacity;

    private QuadIndices() {
    }

    /** Its GL name (made the first time). */
    static int buffer() {
        if (buffer == 0) {
            buffer = GL15C.glGenBuffers();
        }
        return buffer;
    }

    /** Makes it the element buffer of the bound vertex array. */
    static void bind() {
        GL15C.glBindBuffer(GL15C.GL_ELEMENT_ARRAY_BUFFER, buffer());
    }

    /** Makes room for at least this many quads; it must be bound. */
    static void ensure(int quads) {
        if (quads <= capacity) {
            return;
        }
        int room = Math.max(quads, Math.max(capacity * 2, 16384));
        IntBuffer indices = MemoryUtil.memAllocInt(room * 6);
        try {
            for (int quad = 0; quad < room; quad++) {
                int v = quad * 4;
                indices.put(v).put(v + 1).put(v + 2).put(v + 2).put(v + 3).put(v);
            }
            indices.flip();
            GL15C.glBufferData(GL15C.GL_ELEMENT_ARRAY_BUFFER, indices, GL15C.GL_STATIC_DRAW);
        } finally {
            MemoryUtil.memFree(indices);
        }
        capacity = room;
    }
}
