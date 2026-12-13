package com.rinkynooble.shaderscompanion.client;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.function.IntSupplier;
import com.mojang.blaze3d.opengl.GlStateManager;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL14C;
import org.lwjgl.opengl.GL21C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.system.MemoryUtil;

/**
 * A GL texture owned by this mod, which shader packs bind by name ({@code shaderscompanion:<name>}, {@link #publish}).
 * Iris builds a pack's custom textures once per pipeline (LatticeTextureMixin hands it each of the mod's names as a
 * texture whose GL name it asks for on every bind) and reads {@link #getAsInt()} each time; a tracked texture counts
 * those requests, so the mod can tell whether the active pack reads the cube or the mirror view. The mod's own code
 * uses {@link #glId()}, which isn't counted. (The 1.20.1 build registered them in Minecraft's texture manager, which
 * Oculus asked on every bind; 1.21.5 and later have no place there for a texture of this kind: Minecraft's textures hold
 * a GpuTexture of a few formats only, and none of them has a GL name to hand out. So the texture is the mod's own GL
 * name, made on first use and deleted by {@link #releaseId}.)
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
    /** The clouds' textures ({@link Clouds}). */
    static final int CLOUDS = FAR_SHADOW + 1;
    /** The fog's textures ({@link Fog}). */
    static final int FOG = CLOUDS + 1;
    /** The fog's flow ({@link FogFlow}), simulated only for a pack that reads it. */
    static final int FOG_FLOW = FOG + 1;

    /** Per group: how often a texture's id was asked for from outside the mod (render thread only). */
    private static final long[] requests = new long[FOG_FLOW + 1];
    /** The textures packs bind, by their path in the mod's namespace (render thread only). */
    private static final java.util.Map<String, IntSupplier> published = new java.util.HashMap<>();

    /** Makes a texture (or an {@link Alias}) bindable by packs under the mod's resource location. */
    static void publish(net.minecraft.resources.Identifier id, IntSupplier texture) {
        published.put(id.getPath(), texture);
    }

    /**
     * The GL name of the published texture with this path in the mod's namespace, asked for on each bind and counted
     * as a request; null for a name the mod doesn't have (Iris then binds Minecraft's missing texture, as without the mod).
     */
    public static java.util.function.IntSupplier forPack(String path) {
        CubeTextures.publish();
        return published.get(path);
    }

    private final int group;
    private final int internalFormat;
    private final int format;
    private final int type;
    private final int filter;
    /** A depth texture read through a shadow sampler: compared (less or equal) against the lookup's reference. */
    private final boolean compare;
    /** Wraps around (GL_REPEAT) instead of clamping to its edges. */
    private boolean repeat;
    private int width;
    private int height;
    /** The GL name, -1 before it is first needed. */
    private int id = -1;
    /** Whether the GL name has been bound once (made a texture object). */
    private boolean created;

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
        publish(net.minecraft.resources.Identifier.fromNamespaceAndPath(com.rinkynooble.shaderscompanion.ShadersCompanion.MOD_ID, name), this);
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
            this.id = GlStateManager._genTexture();
        }
        int id = this.id;
        if (!this.created) {
            // A name from glGenTextures is a texture only once it has been bound: Iris 1.8 binds with direct state
            // access (glBindTextureUnit), which refuses a name never bound and leaves the unit's old texture there, so
            // a texture the pack reads before the mod first draws into it is made a texture at once (bound and put back)
            this.created = true;
            int previous = GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D);
            GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, id);
            GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, previous);
        }
        return id;
    }

    /** Deletes the GL texture; the next use makes a new one. */
    void releaseId() {
        if (this.id != -1) {
            GlStateManager._deleteTexture(this.id);
            this.id = -1;
        }
        this.created = false;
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
     * Sets the pixel transfer state for tightly packed client memory. Minecraft leaves row length and skip values
     * from its own texture uploads (font glyphs, for one), and a transfer made with them reads or writes past the
     * buffer. Returns the bound pixel unpack buffer, which is unbound here and must be put back with
     * {@link #restorePixelBuffers}.
     */
    static int[] preparePixelTransfer() {
        Gl.pixelStore(GL11C.GL_UNPACK_ROW_LENGTH, 0);
        Gl.pixelStore(GL11C.GL_UNPACK_SKIP_PIXELS, 0);
        Gl.pixelStore(GL11C.GL_UNPACK_SKIP_ROWS, 0);
        Gl.pixelStore(GL11C.GL_UNPACK_ALIGNMENT, 4);
        Gl.pixelStore(GL11C.GL_PACK_ROW_LENGTH, 0);
        Gl.pixelStore(GL11C.GL_PACK_SKIP_PIXELS, 0);
        Gl.pixelStore(GL11C.GL_PACK_SKIP_ROWS, 0);
        Gl.pixelStore(GL11C.GL_PACK_ALIGNMENT, 4);
        int[] buffers = {GL11C.glGetInteger(GL21C.GL_PIXEL_UNPACK_BUFFER_BINDING), GL11C.glGetInteger(GL21C.GL_PIXEL_PACK_BUFFER_BINDING)};
        if (buffers[0] != 0) {
            Gl.bindBuffer(GL21C.GL_PIXEL_UNPACK_BUFFER, 0);
        }
        if (buffers[1] != 0) {
            Gl.bindBuffer(GL21C.GL_PIXEL_PACK_BUFFER, 0);
        }
        return buffers;
    }

    static void restorePixelBuffers(int[] buffers) {
        if (buffers[0] != 0) {
            Gl.bindBuffer(GL21C.GL_PIXEL_UNPACK_BUFFER, buffers[0]);
        }
        if (buffers[1] != 0) {
            Gl.bindBuffer(GL21C.GL_PIXEL_PACK_BUFFER, buffers[1]);
        }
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
     * Another name for one of the mod's textures: binds the same GL texture and counts its own group's requests, so the
     * mod can tell which name a pack binds. Never owns the texture.
     */
    static final class Alias implements IntSupplier {
        private final CompanionTexture target;
        private final int group;

        Alias(CompanionTexture target, int group) {
            this.target = target;
            this.group = group;
        }

        @Override
        public int getAsInt() {
            requests[this.group]++;
            return this.target.glId();
        }
    }
}
