package com.rinkynooble.shaderscompanion.client.view;

import com.rinkynooble.shaderscompanion.client.pack.CompanionTexture;
import com.rinkynooble.shaderscompanion.client.pack.TextureDemand;
import com.rinkynooble.shaderscompanion.client.pack.TextureNames;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL30C;

/**
 * The textures of the cube around the camera and of the mirror view (API.md), and whether the shader pack reads them.
 */
public final class CubeTextures {
    /** Protocol version written to the info texture; packs check it before reading anything else. */
    public static final int PROTOCOL = 2;
    /** Info texture width: one header texel, six face texels, one projection texel. */
    public static final int INFO_WIDTH = 8;
    /** Protocol version of the mirror view's textures, in its own info texture. */
    public static final int MIRROR_PROTOCOL = 3;
    /** Mirror info texture width: header, plane, view origin, four matrix columns, ranges, fade-in and tile; one row per plane. */
    public static final int MIRROR_INFO_WIDTH = 9;

    /** Whether the pack reads the cube, the mirror view, and what lies behind its water and glass. */
    static final TextureDemand CUBE_DEMAND = new TextureDemand();
    static final TextureDemand MIRROR_DEMAND = new TextureDemand();
    static final TextureDemand BEHIND_DEMAND = new TextureDemand();
    /** Whether the pack reads mirror_info_N, for N from 2 (index N). */
    static final TextureDemand[] PLANES_DEMAND = new TextureDemand[MirrorView.MAX_PLANES + 1];

    static final CompanionTexture ALBEDO = new CompanionTexture(CUBE_DEMAND, GL11C.GL_RGBA8, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, GL11C.GL_LINEAR);
    static final CompanionTexture DATA = new CompanionTexture(CUBE_DEMAND, GL11C.GL_RGBA16, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_SHORT, GL11C.GL_NEAREST);
    static final CompanionTexture DISTANCE = new CompanionTexture(CUBE_DEMAND, GL30C.GL_R32F, GL11C.GL_RED, GL11C.GL_FLOAT, GL11C.GL_NEAREST);
    static final CompanionTexture PREVIEW = new CompanionTexture(null, GL11C.GL_RGBA8, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, GL11C.GL_LINEAR);
    static final CompanionTexture INFO = new CompanionTexture(CUBE_DEMAND, GL30C.GL_RGBA32F, GL11C.GL_RGBA, GL11C.GL_FLOAT, GL11C.GL_NEAREST);
    static final CompanionTexture MIRROR_ALBEDO = new CompanionTexture(MIRROR_DEMAND, GL11C.GL_RGBA8, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, GL11C.GL_LINEAR);
    static final CompanionTexture MIRROR_DATA = new CompanionTexture(MIRROR_DEMAND, GL11C.GL_RGBA16, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_SHORT, GL11C.GL_NEAREST);
    static final CompanionTexture MIRROR_DISTANCE = new CompanionTexture(MIRROR_DEMAND, GL30C.GL_R32F, GL11C.GL_RED, GL11C.GL_FLOAT, GL11C.GL_NEAREST);
    static final CompanionTexture MIRROR_INFO = new CompanionTexture(MIRROR_DEMAND, GL30C.GL_RGBA32F, GL11C.GL_RGBA, GL11C.GL_FLOAT, GL11C.GL_NEAREST);
    /** The mirror view's opaque surfaces as they were before water and glass were drawn over them: what lies behind those. */
    static final CompanionTexture MIRROR_BEHIND_ALBEDO = new CompanionTexture(BEHIND_DEMAND, GL11C.GL_RGBA8, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, GL11C.GL_LINEAR);
    static final CompanionTexture MIRROR_BEHIND_DATA = new CompanionTexture(BEHIND_DEMAND, GL11C.GL_RGBA16, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_SHORT, GL11C.GL_NEAREST);
    static final CompanionTexture MIRROR_BEHIND_DISTANCE = new CompanionTexture(BEHIND_DEMAND, GL30C.GL_R32F, GL11C.GL_RED, GL11C.GL_FLOAT, GL11C.GL_NEAREST);

    static {
        for (int planes = 2; planes <= MirrorView.MAX_PLANES; planes++) {
            PLANES_DEMAND[planes] = new TextureDemand();
        }
    }

    private CubeTextures() {
    }

    /** Names the textures for shader packs (no GL work). */
    public static void name(TextureNames names) {
        names.flat("cube_albedo", ALBEDO);
        names.flat("cube_data", DATA);
        names.flat("cube_distance", DISTANCE);
        names.flat("cube_preview", PREVIEW);
        names.flat("cube_info", INFO);
        names.flat("mirror_albedo", MIRROR_ALBEDO);
        names.flat("mirror_data", MIRROR_DATA);
        names.flat("mirror_distance", MIRROR_DISTANCE);
        names.flat("mirror_info", MIRROR_INFO);
        // mirror_info_2 to _4: the same texture; a pack that binds one of them asks for up to that many mirrored planes
        for (int planes = 2; planes <= MirrorView.MAX_PLANES; planes++) {
            names.flat("mirror_info_" + planes, PLANES_DEMAND[planes].counting(MIRROR_INFO::glId));
        }
        names.flat("mirror_behind_albedo", MIRROR_BEHIND_ALBEDO);
        names.flat("mirror_behind_data", MIRROR_BEHIND_DATA);
        names.flat("mirror_behind_distance", MIRROR_BEHIND_DISTANCE);
    }

    /**
     * At startup (render thread): until a view is first drawn, its textures are 1 x 1 (zeroed): a pack binding them gets
     * neither Minecraft's missing texture nor a name without a texture (the views wait for the pack to read them before they
     * first draw).
     */
    public static void allocate() {
        INFO.allocate(INFO_WIDTH, 1);
        MIRROR_INFO.allocate(MIRROR_INFO_WIDTH, MirrorView.MAX_PLANES);
        ALBEDO.allocate(1, 1);
        DATA.allocate(1, 1);
        DISTANCE.allocate(1, 1);
        PREVIEW.allocate(1, 1);
        MIRROR_ALBEDO.allocate(1, 1);
        MIRROR_DATA.allocate(1, 1);
        MIRROR_DISTANCE.allocate(1, 1);
        MIRROR_BEHIND_ALBEDO.allocate(1, 1);
        MIRROR_BEHIND_DATA.allocate(1, 1);
        MIRROR_BEHIND_DISTANCE.allocate(1, 1);
    }
}
