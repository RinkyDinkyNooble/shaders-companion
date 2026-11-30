package com.rinkynooble.shaderscompanion.client;

import java.lang.reflect.Field;
import net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer;
import net.caffeinemc.mods.sodium.client.render.chunk.ChunkRenderer;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSection;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager;
import net.caffeinemc.mods.sodium.client.render.chunk.ShaderChunkRenderer;
import net.caffeinemc.mods.sodium.client.render.chunk.lists.DeferredTaskList;
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion;
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegionManager;
import net.caffeinemc.mods.sodium.client.render.chunk.translucent_sorting.SortBehavior;
import net.caffeinemc.mods.sodium.client.render.chunk.vertex.format.ChunkVertexType;

/**
 * Reads Sodium's private renderer fields by reflection: reading needs no change to its code (the 1.20.1 build read
 * Embeddium's the same way, where a mixin into it was logged as tainting it). Sodium's own names in both loaders' jars.
 */
final class SodiumAccess {
    private static final Field RENDER_SECTION_MANAGER = field(SodiumWorldRenderer.class, "renderSectionManager");
    private static final Field REGIONS = field(RenderSectionManager.class, "regions");
    private static final Field CHUNK_RENDERER = field(RenderSectionManager.class, "chunkRenderer");
    private static final Field TASK_LISTS = field(RenderSectionManager.class, "taskLists");
    private static final Field TASK_BASE_X = field(DeferredTaskList.class, "baseOffsetX");
    private static final Field TASK_BASE_Z = field(DeferredTaskList.class, "baseOffsetZ");
    private static final Field REGION_SECTIONS = field(RenderRegion.class, "sections");
    private static final Field SORT_BEHAVIOR = field(RenderSectionManager.class, "sortBehavior");
    private static final Field VERTEX_TYPE = field(ShaderChunkRenderer.class, "vertexType");

    private SodiumAccess() {
    }

    private static Field field(Class<?> owner, String name) {
        try {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (ReflectiveOperationException | RuntimeException e) {
            throw new IllegalStateException("Sodium field " + owner.getSimpleName() + "." + name + " not found", e);
        }
    }

    static RenderSectionManager sectionManager(SodiumWorldRenderer renderer) throws IllegalAccessException {
        return (RenderSectionManager) RENDER_SECTION_MANAGER.get(renderer);
    }

    static RenderRegionManager regions(RenderSectionManager sections) throws IllegalAccessException {
        return (RenderRegionManager) REGIONS.get(sections);
    }

    /** The terrain's vertex format, as the chunk renderer was made with it (Iris's extended one while a pack is on). */
    static ChunkVertexType vertexType(RenderSectionManager sections) throws IllegalAccessException {
        ChunkRenderer renderer = (ChunkRenderer) CHUNK_RENDERER.get(sections);
        return renderer instanceof ShaderChunkRenderer ? (ChunkVertexType) VERTEX_TYPE.get(renderer) : null;
    }

    /**
     * Whether translucent terrain is drawn with each region's own index buffer (translucency sorting on), as Sodium's
     * renderer does; else every pass uses one shared quad index pattern.
     */
    static boolean indexedTranslucent(RenderSectionManager sections) throws IllegalAccessException {
        return SORT_BEHAVIOR.get(sections) != SortBehavior.OFF;
    }

    /**
     * The culler's build list, which this frame's chunk update submits from (Sodium 0.9: a heap of packed section
     * positions, null before the first cull).
     */
    static DeferredTaskList taskLists(RenderSectionManager sections) throws IllegalAccessException {
        return (DeferredTaskList) TASK_LISTS.get(sections);
    }

    /** The section coordinates a build list's packed positions count from (x and z; y counts from -128). */
    static int baseOffsetX(DeferredTaskList list) throws IllegalAccessException {
        return TASK_BASE_X.getInt(list);
    }

    static int baseOffsetZ(DeferredTaskList list) throws IllegalAccessException {
        return TASK_BASE_Z.getInt(list);
    }

    /** A region's sections by local index (Sodium 0.9 keeps no getter for them; null where none is loaded). */
    static RenderSection[] sections(RenderRegion region) throws IllegalAccessException {
        return (RenderSection[]) REGION_SECTIONS.get(region);
    }
}
