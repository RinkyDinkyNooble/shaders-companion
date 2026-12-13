package com.rinkynooble.shaderscompanion.client;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import net.minecraft.client.Minecraft;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL30C;

/**
 * The textures of the cube around the camera and the mirror view, the rain cover, the lattice's info, the material table and
 * the fluid table (see API.md), under the names of {@link #publish}. The far terrain's are {@link FarTextures}', the
 * clouds' {@link Clouds}' and the fog's {@link Fog}'s.
 */
public final class CubeTextures {
    /** Protocol version written to the info texture; packs check it before reading anything else. */
    public static final int PROTOCOL = 2;
    /** Marker in the info texture's first texel, so a pack can tell this mod's texture from the missing texture. */
    public static final float MAGIC = 4242.0F;
    /** Info texture width: one header texel, six face texels, one projection texel. */
    public static final int INFO_WIDTH = 8;
    /** Protocol version of the mirror view's textures, in its own info texture. */
    public static final int MIRROR_PROTOCOL = 3;
    /** Mirror info texture width: header, plane, view origin, four matrix columns, ranges, fade-in and tile; one row per plane. */
    public static final int MIRROR_INFO_WIDTH = 9;

    static final CompanionTexture ALBEDO = new CompanionTexture(CompanionTexture.CUBE, GL11C.GL_RGBA8, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, GL11C.GL_LINEAR);
    static final CompanionTexture DATA = new CompanionTexture(CompanionTexture.CUBE, GL11C.GL_RGBA16, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_SHORT, GL11C.GL_NEAREST);
    static final CompanionTexture DISTANCE = new CompanionTexture(CompanionTexture.CUBE, GL30C.GL_R32F, GL11C.GL_RED, GL11C.GL_FLOAT, GL11C.GL_NEAREST);
    static final CompanionTexture PREVIEW = new CompanionTexture(CompanionTexture.UNTRACKED, GL11C.GL_RGBA8, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, GL11C.GL_LINEAR);
    static final CompanionTexture INFO = new CompanionTexture(CompanionTexture.CUBE, GL30C.GL_RGBA32F, GL11C.GL_RGBA, GL11C.GL_FLOAT, GL11C.GL_NEAREST);
    static final CompanionTexture MIRROR_ALBEDO = new CompanionTexture(CompanionTexture.MIRROR, GL11C.GL_RGBA8, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, GL11C.GL_LINEAR);
    static final CompanionTexture MIRROR_DATA = new CompanionTexture(CompanionTexture.MIRROR, GL11C.GL_RGBA16, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_SHORT, GL11C.GL_NEAREST);
    static final CompanionTexture MIRROR_DISTANCE = new CompanionTexture(CompanionTexture.MIRROR, GL30C.GL_R32F, GL11C.GL_RED, GL11C.GL_FLOAT, GL11C.GL_NEAREST);
    static final CompanionTexture MIRROR_INFO = new CompanionTexture(CompanionTexture.MIRROR, GL30C.GL_RGBA32F, GL11C.GL_RGBA, GL11C.GL_FLOAT, GL11C.GL_NEAREST);
    /** The mirror view's opaque surfaces as they were before water and glass were drawn over them: what lies behind those. */
    static final CompanionTexture MIRROR_BEHIND_ALBEDO = new CompanionTexture(CompanionTexture.MIRROR_BEHIND, GL11C.GL_RGBA8, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, GL11C.GL_LINEAR);
    static final CompanionTexture MIRROR_BEHIND_DATA = new CompanionTexture(CompanionTexture.MIRROR_BEHIND, GL11C.GL_RGBA16, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_SHORT, GL11C.GL_NEAREST);
    static final CompanionTexture MIRROR_BEHIND_DISTANCE = new CompanionTexture(CompanionTexture.MIRROR_BEHIND, GL30C.GL_R32F, GL11C.GL_RED, GL11C.GL_FLOAT, GL11C.GL_NEAREST);
    /** The height rain falls to around the camera ({@link RainCover}). */
    static final CompanionTexture RAIN_COVER = new CompanionTexture(CompanionTexture.RAIN, GL30C.GL_R32F, GL11C.GL_RED, GL11C.GL_FLOAT, GL11C.GL_NEAREST);
    /** Each material class's LabPBR values ({@link Materials}). */
    static final CompanionTexture MATERIAL_TABLE = new CompanionTexture(CompanionTexture.UNTRACKED, GL11C.GL_RGBA8, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, GL11C.GL_NEAREST);
    /** Each liquid's look and the camera's liquid ({@link Fluids}). */
    static final CompanionTexture FLUID_TABLE = new CompanionTexture(CompanionTexture.FLUIDS, GL30C.GL_RGBA32F, GL11C.GL_RGBA, GL11C.GL_FLOAT, GL11C.GL_NEAREST);
    /**
     * The lattice's, its openness field's and its detail's magic, protocol, sizes and window corners (five texels;
     * {@link Lattice}).
     */
    static final CompanionTexture LATTICE_INFO = new CompanionTexture(CompanionTexture.LATTICE, GL30C.GL_RGBA32I, GL30C.GL_RGBA_INTEGER, GL11C.GL_INT, GL11C.GL_NEAREST);

    private CubeTextures() {
    }

    /** Names the textures for shader packs (no GL work). */
    static void publish() {
        ALBEDO.publish("cube_albedo");
        DATA.publish("cube_data");
        DISTANCE.publish("cube_distance");
        PREVIEW.publish("cube_preview");
        INFO.publish("cube_info");
        MIRROR_ALBEDO.publish("mirror_albedo");
        MIRROR_DATA.publish("mirror_data");
        MIRROR_DISTANCE.publish("mirror_distance");
        MIRROR_INFO.publish("mirror_info");
        // mirror_info_2 to _4: the same texture; a pack that binds one of them asks for up to that many mirrored planes
        for (int planes = 2; planes <= MirrorView.MAX_PLANES; planes++) {
            PackTextures.publish("mirror_info_" + planes, MIRROR_INFO.alias(CompanionTexture.mirrorPlanesGroup(planes)));
        }
        MIRROR_BEHIND_ALBEDO.publish("mirror_behind_albedo");
        MIRROR_BEHIND_DATA.publish("mirror_behind_data");
        MIRROR_BEHIND_DISTANCE.publish("mirror_behind_distance");
        RAIN_COVER.publish("rain_cover");
        MATERIAL_TABLE.publish(Materials.TABLE);
        FLUID_TABLE.publish(Fluids.TABLE);
        LATTICE_INFO.publish("lattice_info");
    }

    /** Allocates every texture the mod keeps for shader packs (render thread, once the game has started). */
    static void allocate() {
        MATERIAL_TABLE.allocate(Materials.TABLE_WIDTH, 1);
        try (PixelTransfer transfer = PixelTransfer.bind2D(MATERIAL_TABLE.glId())) {
            Materials.uploadTable();
        }
        FLUID_TABLE.allocate(Fluids.SLOTS, Fluids.ROWS);
        LATTICE_INFO.allocate(8, 1);
        INFO.allocate(INFO_WIDTH, 1);
        MIRROR_INFO.allocate(MIRROR_INFO_WIDTH, MirrorView.MAX_PLANES);
        // Until a view is first drawn, its textures are 1 x 1 (zeroed): a pack binding them gets neither Minecraft's missing
        // texture nor a name without a texture (the views wait for the pack to read them before they first draw)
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
        RAIN_COVER.allocate(1, 1);
        FarTextures.allocate();
        Clouds.allocate();
        Fog.allocate();
        ShadersCompanion.LOGGER.info("Shaders Companion: cube textures ready (protocol {}), mirror view textures (protocol {}), rain cover (protocol {}), "
                + "far terrain (protocol {}), fluid table (protocol {}), clouds (protocol {}), fog (protocol {})", PROTOCOL, MIRROR_PROTOCOL, RainCover.PROTOCOL, FarTextures.PROTOCOL,
                Fluids.PROTOCOL, Clouds.PROTOCOL, FogInfo.PROTOCOL);
    }
}
