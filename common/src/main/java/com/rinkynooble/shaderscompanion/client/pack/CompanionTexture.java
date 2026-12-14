package com.rinkynooble.shaderscompanion.client.pack;

import com.rinkynooble.shaderscompanion.client.gl.Gl;
import com.rinkynooble.shaderscompanion.client.gl.PixelTransfer;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.function.IntSupplier;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL14C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.system.MemoryUtil;

/**
 * A GL texture of the mod's own that shader packs bind by name ({@link TextureNames}). Iris asks for a pack's custom
 * textures on every bind ({@link #getAsInt()}), which counts as demand for the texture's group ({@link TextureDemand}).
 * The mod's own code uses {@link #glId()}, which isn't counted. It isn't one of Minecraft's textures: since 1.21.5 those
 * hold a GPU texture of a few formats only, without a GL name to hand out.
 */
public final class CompanionTexture implements IntSupplier {
    /** The first texel of an info texture, by which a pack tells this mod's texture from the missing texture. */
    public static final float MAGIC = 4242.0F;

    /** Who wants to know when a pack asks for it, or null. */
    private final TextureDemand demand;
    private final int internalFormat;
    private final int format;
    private final int type;
    private final int filter;
    /** A depth texture read through a shadow sampler: compared (less or equal) against the lookup's reference. */
    private final boolean compare;
    /** Wraps around (GL_REPEAT) instead of clamping to its edges. */
    private boolean repeat;
    /** The GL name, -1 before it is first needed. */
    private int id = -1;
    private int width;
    private int height;

    /** @param demand what a pack's asking for it counts for, or null */
    public CompanionTexture(TextureDemand demand, int internalFormat, int format, int type, int filter) {
        this(demand, internalFormat, format, type, filter, false);
    }

    public CompanionTexture(TextureDemand demand, int internalFormat, int format, int type, int filter, boolean compare) {
        this.demand = demand;
        this.internalFormat = internalFormat;
        this.format = format;
        this.type = type;
        this.filter = filter;
        this.compare = compare;
    }

    /** Makes the texture wrap around (GL_REPEAT on both axes) from its next allocation on; returns it. */
    public CompanionTexture repeating() {
        this.repeat = true;
        return this;
    }

    /** The GL name for a pack, which Iris asks for on every bind. */
    @Override
    public int getAsInt() {
        if (this.demand != null) {
            this.demand.asked();
        }
        return this.glId();
    }

    /** The GL texture name, for the mod's own use (not counted as a request). */
    public int glId() {
        if (this.id == -1) {
            this.id = Gl.genTexture();
            // A new name is a texture only once it has been bound: Iris binds with direct state access where it can, which
            // refuses a name never bound and leaves the unit's old texture in place
            int previous = GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D);
            GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, this.id);
            GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, previous);
        }
        return this.id;
    }

    /** Deletes the GL texture; the next use makes a new one. */
    void releaseId() {
        if (this.id != -1) {
            Gl.deleteTexture(this.id);
            this.id = -1;
        }
        this.width = 0;
        this.height = 0;
    }

    public int width() {
        return this.width;
    }

    public int height() {
        return this.height;
    }

    /**
     * Writes the first row's first {@code texels} RGBA float texels (an info texture's contents) and puts back the
     * texture that was bound: this mod's textures never stay bound.
     */
    public void writeRow(FloatBuffer data, int texels) {
        this.writeRows(data, texels, 1);
    }

    /** As {@link #writeRow} for the first {@code rows} rows, row after row. */
    public void writeRows(FloatBuffer data, int texels, int rows) {
        try (PixelTransfer transfer = PixelTransfer.bind2D(this.glId())) {
            GL11C.glTexSubImage2D(GL11C.GL_TEXTURE_2D, 0, 0, 0, texels, rows, GL11C.GL_RGBA, GL11C.GL_FLOAT, data);
        }
    }

    /** Gives the texture storage of this size; keeps its GL name, so framebuffer attachments stay valid. */
    public void allocate(int width, int height) {
        if (width == this.width && height == this.height) {
            return;
        }
        try (PixelTransfer transfer = PixelTransfer.bind2D(this.glId())) {
            // Small textures (the info texture) start zero-filled, so nothing reads as a valid cube before the first frame
            ByteBuffer zeros = width * height <= 4096 ? MemoryUtil.memCalloc(width * height * 16) : null;
            try {
                GL11C.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, this.internalFormat, width, height, 0, this.format, this.type, zeros);
            } finally {
                if (zeros != null) {
                    MemoryUtil.memFree(zeros);
                }
            }
            Gl.texParameter(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MIN_FILTER, this.filter);
            Gl.texParameter(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MAG_FILTER, this.filter);
            int wrap = this.repeat ? GL11C.GL_REPEAT : GL12C.GL_CLAMP_TO_EDGE;
            Gl.texParameter(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_WRAP_S, wrap);
            Gl.texParameter(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_WRAP_T, wrap);
            Gl.texParameter(GL11C.GL_TEXTURE_2D, GL12C.GL_TEXTURE_MAX_LEVEL, 0);
            if (this.compare) {
                Gl.texParameter(GL11C.GL_TEXTURE_2D, GL14C.GL_TEXTURE_COMPARE_MODE, GL30C.GL_COMPARE_REF_TO_TEXTURE);
                Gl.texParameter(GL11C.GL_TEXTURE_2D, GL14C.GL_TEXTURE_COMPARE_FUNC, GL11C.GL_LEQUAL);
            }
        }
        this.width = width;
        this.height = height;
    }
}
