package com.rinkynooble.shaderscompanion.client;

import net.caffeinemc.mods.sodium.client.gl.attribute.GlVertexAttribute;
import net.caffeinemc.mods.sodium.client.gl.attribute.GlVertexFormat;
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion;
import net.caffeinemc.mods.sodium.client.render.chunk.vertex.format.ChunkVertexType;
import net.caffeinemc.mods.sodium.client.render.chunk.vertex.format.impl.DefaultChunkMeshAttributes;
import net.caffeinemc.mods.sodium.client.render.vertex.VertexFormatAttribute;
import net.irisshaders.iris.vertices.sodium.terrain.IrisChunkMeshAttributes;
import org.jetbrains.annotations.Nullable;

/**
 * Sodium's terrain as GL sees it on Minecraft 26.1, where Sodium 0.9 still has its own GL layer: the attributes of the
 * terrain vertex format (Sodium's GlVertexFormat, with Iris's attributes) and the GL names of a region's buffers.
 * Sodium 0.9 on 26.2 moved to vanilla's GpuBuffer and VertexFormat.
 */
final class TerrainGl {
    /** In {@link ViewRenderer}'s attribute order: position, colour, texture, light, normal, block id, mid-block. */
    private static final VertexFormatAttribute[] KEYS = {
            DefaultChunkMeshAttributes.POSITION, DefaultChunkMeshAttributes.COLOR, DefaultChunkMeshAttributes.TEXTURE,
            DefaultChunkMeshAttributes.LIGHT_MATERIAL_INDEX, IrisChunkMeshAttributes.NORMAL, IrisChunkMeshAttributes.BLOCK_ID, IrisChunkMeshAttributes.MID_BLOCK
    };

    private TerrainGl() {
    }

    /** The bytes per vertex of a terrain vertex format. */
    static int stride(ChunkVertexType type) {
        return type.getVertexFormat().getStride();
    }

    /** The format's attributes in {@link ViewRenderer}'s order, null where it has none. */
    static ViewRenderer.@Nullable Attribute[] attributes(ChunkVertexType type) {
        GlVertexFormat format = type.getVertexFormat();
        ViewRenderer.Attribute[] attributes = new ViewRenderer.Attribute[KEYS.length];
        for (int i = 0; i < KEYS.length; i++) {
            GlVertexAttribute attribute;
            try {
                attribute = format.getAttribute(KEYS[i]);
            } catch (RuntimeException e) {
                attribute = null;
            }
            attributes[i] = attribute == null ? null : new ViewRenderer.Attribute(attribute.getCount(), attribute.getFormat(), attribute.isNormalized(),
                    attribute.isIntType(), attribute.getStride(), attribute.getPointer());
        }
        return attributes;
    }

    /** The GL name of a region's vertex buffer. */
    static int geometryBuffer(RenderRegion.DeviceResources resources) {
        return resources.getGeometryBuffer().handle();
    }

    /** The GL name of a region's index buffer (its sorted translucent sections' indices). */
    static int indexBuffer(RenderRegion.DeviceResources resources) {
        return resources.getIndexBuffer().handle();
    }
}
