package com.rinkynooble.shaderscompanion.client.view;

import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.vertex.VertexFormat;
import com.mojang.renderpearl.api.vertex.VertexFormatElement;
import com.mojang.renderpearl.backend.opengl.GlBuffer;
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion;
import net.caffeinemc.mods.sodium.client.render.chunk.vertex.format.ChunkVertexType;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11C;

/**
 * Sodium's terrain as GL sees it on Minecraft 26.3 (as on 26.2, with the GPU types in com.mojang.renderpearl): Sodium 0.9 there has no GL layer of its own, its region buffers
 * are vanilla GpuBuffers (on OpenGL a GlBuffer) and the terrain vertex format is vanilla's VertexFormat, its attributes
 * named as the shaders read them. Iris adds the normal, block id and mid-block ones only when a pack uses them (the mod
 * asks for all three, IrisVertexFormatMixin), so they are found by name in whatever format Iris made. Each is bound as
 * Sodium 0.9 on 26.1 binds its own (the same bytes: Iris encodes them the same way), so the views' program is the same
 * on every line.
 */
final class TerrainGl {
    /** In {@link SodiumTerrain}'s attribute order: position, colour, texture, light, normal, block id, mid-block. */
    private static final String[] NAMES = {"a_Position", "a_Color", "a_TexCoord", "a_LightAndData", "iris_Normal", "mc_Entity", "at_midBlock"};
    private static final int[] COUNTS = {2, 4, 2, 4, 1, 1, 4};
    private static final int[] TYPES = {GL11C.GL_UNSIGNED_INT, GL11C.GL_UNSIGNED_BYTE, GL11C.GL_UNSIGNED_SHORT, GL11C.GL_UNSIGNED_BYTE,
            GL11C.GL_UNSIGNED_INT, GL11C.GL_UNSIGNED_INT, GL11C.GL_BYTE};
    private static final boolean[] NORMALIZED = {false, true, false, false, false, false, false};
    private static final boolean[] INTEGER = {true, false, true, true, true, true, false};

    private TerrainGl() {
    }

    /** The bytes per vertex of a terrain vertex format. */
    static int stride(ChunkVertexType type) {
        return type.getVertexFormat().getVertexSize();
    }

    /** The format's attributes in {@link SodiumTerrain}'s order, null where it has none. */
    static SodiumTerrain.@Nullable Attribute[] attributes(ChunkVertexType type) {
        VertexFormat format = type.getVertexFormat();
        int stride = format.getVertexSize();
        SodiumTerrain.Attribute[] attributes = new SodiumTerrain.Attribute[NAMES.length];
        for (int i = 0; i < NAMES.length; i++) {
            VertexFormatElement element = format.contains(NAMES[i]) ? format.getElement(NAMES[i]) : null;
            attributes[i] = element == null ? null : new SodiumTerrain.Attribute(COUNTS[i], TYPES[i], NORMALIZED[i], INTEGER[i], stride, element.offset());
        }
        return attributes;
    }

    /** The GL name of a region's vertex buffer. */
    static int geometryBuffer(RenderRegion.DeviceResources resources) {
        return handle(resources.getGeometryBuffer());
    }

    /** The GL name of a region's index buffer (its sorted translucent sections' indices). */
    static int indexBuffer(RenderRegion.DeviceResources resources) {
        return handle(resources.getIndexBuffer());
    }

    private static int handle(GpuBuffer buffer) {
        return buffer instanceof GlBuffer gl ? gl.handle() : 0;
    }
}
