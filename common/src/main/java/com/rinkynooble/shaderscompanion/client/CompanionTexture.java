package com.rinkynooble.shaderscompanion.client;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.function.IntSupplier;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL14C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.system.MemoryUtil;

/**
 * A GL texture of the mod's own that shader packs bind by name ({@link PackTextures}). Iris asks for a pack's custom
 * textures on every bind ({@link #getAsInt()}); those requests are counted per group, so the mod can tell what the active
 * pack reads ({@link TextureDemand}). The mod's own code uses {@link #glId()}, which isn't counted. It isn't one of
 * Minecraft's textures: since 1.21.5 those hold a GPU texture of a few formats only, without a GL name to hand out.
 */
final class CompanionTexture implements IntSupplier {
    static final int UNTRACKED = 0;
    static final int CUBE = 1;
    static final int MIRROR = 2;
    /** The mirror view's copy of what lies behind water and glass ({@link CubeTextures#MIRROR_BEHIND_ALBEDO}). */
    static final int MIRROR_BEHIND = 3;
    /** Where rain falls to ({@link RainCover}). */
    static final int RAIN = 4;
    /** The lattice's textures ({@link Lattice}). */
    static final int LATTICE = 5;
    /** The lattice's openness field ({@link LatticeField}). */
    static final int LATTICE_FIELD = 6;
    /** mirror_info_2 to _4, the mirror info texture under the names that ask for that many planes ({@link #mirrorPlanesGroup}). */
    private static final int MIRROR_PLANES_2 = 7;
    /** The far terrain's layers ({@link FarTextures}). */
    static final int FAR = MIRROR_PLANES_2 + MirrorView.MAX_PLANES - 1;
    /** The far terrain's info texture as {@code far_info} (the layers jittered for the pack's TAA). */
    static final int FAR_INFO = FAR + 1;
    /** The same texture as {@code far_info_still} (the layers not jittered). */
    static final int FAR_INFO_STILL = FAR + 2;
    /** The far terrain's shadow map ({@code far_shadow}). */
    static final int FAR_SHADOW = FAR + 3;
    /** The liquids' table ({@link Fluids}). */
    static final int FLUIDS = FAR_SHADOW + 1;
    /** The clouds' textures ({@link Clouds}). */
    static final int CLOUDS = FLUIDS + 1;
    /** The fog's textures ({@link Fog}). */
    static final int FOG = CLOUDS + 1;
    /** The fog's flow ({@link FogFlow}), simulated only for a pack that reads it. */
    static final int FOG_FLOW = FOG + 1;

    /** Per group: how often a texture's id was asked for from outside the mod (render thread only). */
    private static final long[] requests = new long[FOG_FLOW + 1];

    private final int group;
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

    CompanionTexture(int group, int internalFormat, int format, int type, int filter) {
        this(group, internalFormat, format, type, filter, false);
    }

    CompanionTexture(int group, int internalFormat, int format, int type, int filter, boolean compare) {
        this.group = group;
        this.internalFormat = internalFormat;
        this.format = format;
        this.type = type;
        this.filter = filter;
        this.compare = compare;
    }

    /** Makes the texture wrap around (GL_REPEAT on both axes) from its next allocation on; returns it. */
    CompanionTexture repeating() {
        this.repeat = true;
        return this;
    }

    /** Makes the texture bindable by packs under this name in the mod's namespace. */
    void publish(String name) {
        PackTextures.publish(name, this);
    }

    /** The GL name for a pack (Iris asks on every bind), counted as a request of this texture's group. */
    @Override
    public int getAsInt() {
        requests[this.group]++;
        return this.glId();
    }

    /** Counts a request for a group's texture that isn't bound through the texture manager (the lattice's 3D textures). */
    static void countRequest(int group) {
        requests[group]++;
    }

    /** The group of the mirror info texture's name that asks for this many planes (2 or more). */
    static int mirrorPlanesGroup(int planes) {
        return MIRROR_PLANES_2 + planes - 2;
    }

    /** How often the textures of a group were asked for from outside the mod so far. */
    static long requests(int group) {
        return requests[group];
    }

    /** The GL texture name, for the mod's own use (not counted as a request). */
    int glId() {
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

    int width() {
        return this.width;
    }

    int height() {
        return this.height;
    }

    /**
     * Writes the first row's first {@code texels} RGBA float texels (an info texture's contents) and puts back the
     * texture that was bound: this mod's textures never stay bound.
     */
    void writeRow(FloatBuffer data, int texels) {
        this.writeRows(data, texels, 1);
    }

    /** As {@link #writeRow} for the first {@code rows} rows, row after row. */
    void writeRows(FloatBuffer data, int texels, int rows) {
        try (PixelTransfer transfer = PixelTransfer.bind2D(this.glId())) {
            GL11C.glTexSubImage2D(GL11C.GL_TEXTURE_2D, 0, 0, 0, texels, rows, GL11C.GL_RGBA, GL11C.GL_FLOAT, data);
        }
    }

    /** Gives the texture storage of this size; keeps its GL name, so framebuffer attachments stay valid. */
    void allocate(int width, int height) {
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

    /**
     * The same texture under another name a pack may bind it by, which counts requests for a group of its own: the mod can
     * then tell which name the pack uses.
     */
    IntSupplier alias(int group) {
        return () -> {
            requests[group]++;
            return this.glId();
        };
    }
}
