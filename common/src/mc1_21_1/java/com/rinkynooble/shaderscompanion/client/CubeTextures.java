package com.rinkynooble.shaderscompanion.client;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL30C;

/**
 * The textures shader packs read, by resource location (see API.md): the cube around the camera, the mirror view and the rain cover (the far terrain's are
 * {@link FarTextures}'). A pack binds them with
 * {@code customTexture.<sampler> = shaderscompanion:<name>} in shaders.properties ({@link CompanionTexture#publish}).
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

    public static final ResourceLocation ALBEDO_ID = id("cube_albedo");
    public static final ResourceLocation DATA_ID = id("cube_data");
    public static final ResourceLocation DISTANCE_ID = id("cube_distance");
    public static final ResourceLocation PREVIEW_ID = id("cube_preview");
    public static final ResourceLocation INFO_ID = id("cube_info");
    public static final ResourceLocation MIRROR_ALBEDO_ID = id("mirror_albedo");
    public static final ResourceLocation MIRROR_DATA_ID = id("mirror_data");
    public static final ResourceLocation MIRROR_DISTANCE_ID = id("mirror_distance");
    public static final ResourceLocation MIRROR_INFO_ID = id("mirror_info");
    public static final ResourceLocation MIRROR_BEHIND_ALBEDO_ID = id("mirror_behind_albedo");
    public static final ResourceLocation MIRROR_BEHIND_DATA_ID = id("mirror_behind_data");
    public static final ResourceLocation MIRROR_BEHIND_DISTANCE_ID = id("mirror_behind_distance");
    public static final ResourceLocation RAIN_COVER_ID = id("rain_cover");
    public static final ResourceLocation MATERIAL_TABLE_ID = id(Materials.TABLE);
    public static final ResourceLocation LATTICE_INFO_ID = id("lattice_info");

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
    /** The lattice's and its openness field's magic, protocol, size and window corner (four texels; {@link Lattice}). */
    static final CompanionTexture LATTICE_INFO = new CompanionTexture(CompanionTexture.LATTICE, GL30C.GL_RGBA32I, GL30C.GL_RGBA_INTEGER, GL11C.GL_INT, GL11C.GL_NEAREST);

    private CubeTextures() {
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(ShadersCompanion.MOD_ID, path);
    }

    private static boolean published;

    /**
     * Makes every texture bindable by its name (no GL work, so it can run before the first pipeline is built: Iris looks
     * the names up as it builds a pipeline; CompanionTexture#forPack calls this).
     */
    static void publish() {
        if (published) {
            return;
        }
        published = true;
        CompanionTexture.publish(ALBEDO_ID, ALBEDO);
        CompanionTexture.publish(DATA_ID, DATA);
        CompanionTexture.publish(DISTANCE_ID, DISTANCE);
        CompanionTexture.publish(PREVIEW_ID, PREVIEW);
        CompanionTexture.publish(INFO_ID, INFO);
        CompanionTexture.publish(MIRROR_ALBEDO_ID, MIRROR_ALBEDO);
        CompanionTexture.publish(MIRROR_DATA_ID, MIRROR_DATA);
        CompanionTexture.publish(MIRROR_DISTANCE_ID, MIRROR_DISTANCE);
        CompanionTexture.publish(MIRROR_INFO_ID, MIRROR_INFO);
        // mirror_info_2 to _4: the same texture; a pack that binds one of them asks for up to that many mirrored planes
        for (int planes = 2; planes <= MirrorView.MAX_PLANES; planes++) {
            CompanionTexture.publish(id("mirror_info_" + planes), new CompanionTexture.Alias(MIRROR_INFO, CompanionTexture.mirrorPlanesGroup(planes)));
        }
        CompanionTexture.publish(MIRROR_BEHIND_ALBEDO_ID, MIRROR_BEHIND_ALBEDO);
        CompanionTexture.publish(MIRROR_BEHIND_DATA_ID, MIRROR_BEHIND_DATA);
        CompanionTexture.publish(MIRROR_BEHIND_DISTANCE_ID, MIRROR_BEHIND_DISTANCE);
        CompanionTexture.publish(RAIN_COVER_ID, RAIN_COVER);
        CompanionTexture.publish(MATERIAL_TABLE_ID, MATERIAL_TABLE);
        CompanionTexture.publish(LATTICE_INFO_ID, LATTICE_INFO);
        FarTextures.publish();
    }

    /** The GL name supplier Iris binds for one of the mod's texture names (LatticeTextureMixin), null for a name it doesn't have. */
    public static java.util.function.IntSupplier forPack(String path) {
        return CompanionTexture.forPack(path);
    }

    /** Allocates the textures (render thread, once the game has started). */
    static void register() {
        publish();
        // The debug view draws these two through Minecraft's texture manager (its blit takes a resource location)
        var manager = Minecraft.getInstance().getTextureManager();
        manager.register(PREVIEW_ID, PREVIEW);
        manager.register(MIRROR_ALBEDO_ID, MIRROR_ALBEDO);
        MATERIAL_TABLE.allocate(Materials.TABLE_WIDTH, 1);
        try (PixelTransfer transfer = PixelTransfer.bind2D(MATERIAL_TABLE.glId())) {
            Materials.uploadTable();
        }
        LATTICE_INFO.allocate(8, 1);
        INFO.allocate(INFO_WIDTH, 1);
        MIRROR_INFO.allocate(MIRROR_INFO_WIDTH, MirrorView.MAX_PLANES);
        // Until the mirror view is first drawn, its textures are 1 x 1, so a pack binding them never gets Minecraft's missing texture
        MIRROR_ALBEDO.allocate(1, 1);
        MIRROR_DATA.allocate(1, 1);
        MIRROR_DISTANCE.allocate(1, 1);
        MIRROR_BEHIND_ALBEDO.allocate(1, 1);
        MIRROR_BEHIND_DATA.allocate(1, 1);
        MIRROR_BEHIND_DISTANCE.allocate(1, 1);
        RAIN_COVER.allocate(1, 1);
        FarTextures.allocate();
        ShadersCompanion.LOGGER.info("Shaders Companion: cube textures registered (protocol {}), mirror view textures (protocol {}), rain cover (protocol {}), "
                + "far terrain (protocol {})", PROTOCOL, MIRROR_PROTOCOL, RainCover.PROTOCOL, FarTextures.PROTOCOL);
    }
}
