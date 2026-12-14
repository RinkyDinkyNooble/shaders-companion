package com.rinkynooble.shaderscompanion.client.gl;

import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL21C;

/**
 * An upload or a read back with tightly packed client memory, for try-with-resources.
 * Opening it reads the texture binding it puts back (and binds a texture, for {@link #bind2D}), then prepares the
 * transfer; closing it puts back the unpack alignment if {@link #unpackAlignment} changed it, then the pixel buffers,
 * then the texture binding: a 2D one through {@link Gl#bindTextureIfAlive}, a 3D one (not in Minecraft's record) with
 * glBindTexture.
 */
public final class PixelTransfer implements AutoCloseable {
    /** The alignment every transfer starts with, which {@link #close} puts back. */
    private static final int ALIGNMENT = 4;

    /** GL_TEXTURE_2D or GL_TEXTURE_3D, the binding put back on close; 0 for none. */
    private final int target;
    private final int previous;
    private final int[] buffers;
    private boolean alignmentChanged;

    private PixelTransfer(int target, int previous) {
        this.target = target;
        this.previous = previous;
        this.buffers = prepare();
    }

    /** Binds a 2D texture for the transfer; the 2D texture bound before it is bound again on close. */
    public static PixelTransfer bind2D(int id) {
        int previous = GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D);
        Gl.bindTexture(id);
        return new PixelTransfer(GL11C.GL_TEXTURE_2D, previous);
    }

    /** Keeps the 2D binding to put back on close; the caller binds the textures it reads or writes. */
    public static PixelTransfer save2D() {
        return new PixelTransfer(GL11C.GL_TEXTURE_2D, GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D));
    }

    /** As {@link #save2D} for the 3D binding, with slices packed one after the other and none skipped. */
    public static PixelTransfer save3D() {
        PixelTransfer transfer = new PixelTransfer(GL12C.GL_TEXTURE_3D, GL11C.glGetInteger(GL12C.GL_TEXTURE_BINDING_3D));
        GL11C.glPixelStorei(GL12C.GL_UNPACK_IMAGE_HEIGHT, 0);
        GL11C.glPixelStorei(GL12C.GL_UNPACK_SKIP_IMAGES, 0);
        return transfer;
    }

    /** The pixel transfer state alone: the caller binds what it needs, and its own caller puts the binding back. */
    public static PixelTransfer stateOnly() {
        return new PixelTransfer(0, 0);
    }

    /** Sets the unpack alignment for the rest of the transfer; closing puts back {@link #ALIGNMENT}. */
    public void unpackAlignment(int alignment) {
        GL11C.glPixelStorei(GL11C.GL_UNPACK_ALIGNMENT, alignment);
        this.alignmentChanged = true;
    }

    @Override
    public void close() {
        if (this.alignmentChanged) {
            GL11C.glPixelStorei(GL11C.GL_UNPACK_ALIGNMENT, ALIGNMENT);
        }
        this.restoreBuffers();
        if (this.target == GL11C.GL_TEXTURE_2D) {
            Gl.bindTextureIfAlive(this.previous);
        } else if (this.target == GL12C.GL_TEXTURE_3D) {
            GL11C.glBindTexture(GL12C.GL_TEXTURE_3D, this.previous);
        }
    }

    /**
     * Sets the pixel transfer state for tightly packed client memory. Minecraft leaves row length and skip values from its
     * own texture uploads (font glyphs, for one), and a transfer made with them reads or writes past the buffer. Returns the
     * pixel unpack and pack buffers that were bound; neither is from here until {@link #close}.
     */
    private static int[] prepare() {
        Gl.pixelStore(GL11C.GL_UNPACK_ROW_LENGTH, 0);
        Gl.pixelStore(GL11C.GL_UNPACK_SKIP_PIXELS, 0);
        Gl.pixelStore(GL11C.GL_UNPACK_SKIP_ROWS, 0);
        Gl.pixelStore(GL11C.GL_UNPACK_ALIGNMENT, ALIGNMENT);
        Gl.pixelStore(GL11C.GL_PACK_ROW_LENGTH, 0);
        Gl.pixelStore(GL11C.GL_PACK_SKIP_PIXELS, 0);
        Gl.pixelStore(GL11C.GL_PACK_SKIP_ROWS, 0);
        Gl.pixelStore(GL11C.GL_PACK_ALIGNMENT, ALIGNMENT);
        int[] buffers = {GL11C.glGetInteger(GL21C.GL_PIXEL_UNPACK_BUFFER_BINDING), GL11C.glGetInteger(GL21C.GL_PIXEL_PACK_BUFFER_BINDING)};
        if (buffers[0] != 0) {
            Gl.bindBuffer(GL21C.GL_PIXEL_UNPACK_BUFFER, 0);
        }
        if (buffers[1] != 0) {
            Gl.bindBuffer(GL21C.GL_PIXEL_PACK_BUFFER, 0);
        }
        return buffers;
    }

    private void restoreBuffers() {
        if (this.buffers[0] != 0) {
            Gl.bindBuffer(GL21C.GL_PIXEL_UNPACK_BUFFER, this.buffers[0]);
        }
        if (this.buffers[1] != 0) {
            Gl.bindBuffer(GL21C.GL_PIXEL_PACK_BUFFER, this.buffers[1]);
        }
    }
}
