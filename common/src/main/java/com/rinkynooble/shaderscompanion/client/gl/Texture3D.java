package com.rinkynooble.shaderscompanion.client.gl;

import java.nio.ByteBuffer;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL42C;
import org.lwjgl.system.MemoryStack;

/** New 3D textures of one level (render thread); the 3D binding is put back. */
public final class Texture3D {
    private Texture3D() {
    }

    /** A linear texture of one texel for packs to bind until there is more; {@code rgba}: 0 to 255 each, 0 to 1 in the texture. */
    public static int placeholder(int internalFormat, int wrap, int... rgba) {
        try (PixelTransfer transfer = PixelTransfer.save3D(); MemoryStack stack = MemoryStack.stackPush()) {
            int id = create(GL11C.GL_LINEAR, wrap);
            ByteBuffer texel = stack.bytes((byte) rgba[0], (byte) rgba[1], (byte) rgba[2], (byte) rgba[3]);
            GL12C.glTexImage3D(GL12C.GL_TEXTURE_3D, 0, internalFormat, 1, 1, 1, 0, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, texel);
            return id;
        }
    }

    /** A texture of fixed size, as image bindings need it (OpenGL 4.2); what it holds is undefined. */
    public static int storage(int internalFormat, int width, int height, int depth, int filter, int wrap) {
        try (PixelTransfer transfer = PixelTransfer.save3D()) {
            int id = create(filter, wrap);
            GL42C.glTexStorage3D(GL12C.GL_TEXTURE_3D, 1, internalFormat, width, height, depth);
            return id;
        }
    }

    private static int create(int filter, int wrap) {
        int id = GL11C.glGenTextures();
        GL11C.glBindTexture(GL12C.GL_TEXTURE_3D, id);
        GL11C.glTexParameteri(GL12C.GL_TEXTURE_3D, GL11C.GL_TEXTURE_MIN_FILTER, filter);
        GL11C.glTexParameteri(GL12C.GL_TEXTURE_3D, GL11C.GL_TEXTURE_MAG_FILTER, filter);
        GL11C.glTexParameteri(GL12C.GL_TEXTURE_3D, GL11C.GL_TEXTURE_WRAP_S, wrap);
        GL11C.glTexParameteri(GL12C.GL_TEXTURE_3D, GL11C.GL_TEXTURE_WRAP_T, wrap);
        GL11C.glTexParameteri(GL12C.GL_TEXTURE_3D, GL12C.GL_TEXTURE_WRAP_R, wrap);
        GL11C.glTexParameteri(GL12C.GL_TEXTURE_3D, GL12C.GL_TEXTURE_MAX_LEVEL, 0);
        return id;
    }
}
