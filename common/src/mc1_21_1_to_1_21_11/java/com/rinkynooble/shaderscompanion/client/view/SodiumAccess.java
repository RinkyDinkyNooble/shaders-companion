package com.rinkynooble.shaderscompanion.client.view;

import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import java.lang.reflect.Field;
import java.util.ArrayDeque;
import java.util.EnumMap;
import java.util.Map;
import net.caffeinemc.mods.sodium.client.SodiumClientMod;
import net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer;
import net.caffeinemc.mods.sodium.client.render.chunk.ChunkRenderer;
import net.caffeinemc.mods.sodium.client.render.chunk.ChunkUpdateTypes;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSection;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager;
import net.caffeinemc.mods.sodium.client.render.chunk.ShaderChunkRenderer;
import net.caffeinemc.mods.sodium.client.render.chunk.TaskQueueType;
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion;
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegionManager;
import net.caffeinemc.mods.sodium.client.render.chunk.translucent_sorting.SortBehavior;
import net.caffeinemc.mods.sodium.client.render.chunk.vertex.format.ChunkVertexType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * What {@link SodiumTerrain} needs of Sodium 0.8's inside: its private renderer fields, read by reflection (reading needs no
 * change to its code), its build queues and its sections' block entities. Sodium's own names, in both loaders' jars.
 */
final class SodiumAccess {
    private static final Field RENDER_SECTION_MANAGER = field(SodiumWorldRenderer.class, "renderSectionManager");
    private static final Field REGIONS = field(RenderSectionManager.class, "regions");
    private static final Field CHUNK_RENDERER = field(RenderSectionManager.class, "chunkRenderer");
    private static final Field TASK_LISTS = field(RenderSectionManager.class, "taskLists");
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
     * Sodium builds only the sections its main view or Iris's shadow pass has seen, so terrain behind the player may have no
     * mesh. Queues the unbuilt sections within the views' range for building, the way Sodium's own visibility pass does (the
     * same queues by the same rule, within their size limits); the chunk update that is starting then submits them. Returns
     * how many were queued.
     */
    @SuppressWarnings("unchecked")
    static int queueBuilds(RenderSectionManager sections, RenderRegionManager regions, Vec3 camera, float maxDistance) throws IllegalAccessException {
        // The visibility pass's build queues, which the chunk update submits from
        Map<TaskQueueType, ArrayDeque<RenderSection>> queues = (Map<TaskQueueType, ArrayDeque<RenderSection>>) TASK_LISTS.get(sections);
        if (queues == null) {
            return 0;
        }
        TaskQueueType importantQueue = SodiumClientMod.options().performance.chunkBuildDeferMode.getImportantRebuildQueueType();
        double maxDistanceSq = (double) maxDistance * maxDistance;
        // What is queued already, per queue, once it is asked for: a queue can hold thousands of sections
        Map<TaskQueueType, ReferenceOpenHashSet<RenderSection>> known = new EnumMap<>(TaskQueueType.class);
        int queued = 0;
        for (RenderRegion region : regions.getLoadedRegions()) {
            double rx = region.getOriginX() - camera.x;
            double ry = region.getOriginY() - camera.y;
            double rz = region.getOriginZ() - camera.z;
            if (CubeView.nearestDistanceSq(rx, ry, rz, rx + 128.0, ry + 64.0, rz + 128.0) > maxDistanceSq) {
                continue;
            }
            for (int index = 0; index < RenderRegion.REGION_SIZE; index++) {
                RenderSection section = region.getSection(index);
                if (section == null || section.isDisposed() || section.getRunningJob() != null) {
                    continue;
                }
                int type = section.getPendingUpdate();
                if (!ChunkUpdateTypes.isInitialBuild(type) && !ChunkUpdateTypes.isRebuild(type)) {
                    continue;
                }
                double sx = (section.getChunkX() << 4) - camera.x;
                double sy = (section.getChunkY() << 4) - camera.y;
                double sz = (section.getChunkZ() << 4) - camera.z;
                if (CubeView.nearestDistanceSq(sx, sy, sz, sx + 16.0, sy + 16.0, sz + 16.0) > maxDistanceSq) {
                    continue;
                }
                TaskQueueType queueType = ChunkUpdateTypes.getQueueType(type, importantQueue, importantQueue);
                ArrayDeque<RenderSection> queue = queues.get(queueType);
                if (queue != null && queue.size() < queueType.queueSizeLimit()
                        && known.computeIfAbsent(queueType, t -> new ReferenceOpenHashSet<>(queue)).add(section)) {
                    queue.add(section);
                    queued++;
                }
            }
        }
        return queued;
    }

    /** The block entities of a region's section that are drawn while the section is seen, and those always drawn; null for none. */
    static BlockEntity @Nullable [] culledBlockEntities(RenderRegion region, int index) {
        RenderSection section = region.getSection(index);
        return section == null ? null : section.getCulledBlockEntities();
    }

    static BlockEntity @Nullable [] globalBlockEntities(RenderRegion region, int index) {
        RenderSection section = region.getSection(index);
        return section == null ? null : section.getGlobalBlockEntities();
    }
}
