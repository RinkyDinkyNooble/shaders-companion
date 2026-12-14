package com.rinkynooble.shaderscompanion.client.view;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.lang.reflect.Field;
import net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer;
import net.caffeinemc.mods.sodium.client.render.chunk.ChunkRenderer;
import net.caffeinemc.mods.sodium.client.render.chunk.ChunkUpdateTypes;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSection;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager;
import net.caffeinemc.mods.sodium.client.render.chunk.ShaderChunkRenderer;
import net.caffeinemc.mods.sodium.client.render.chunk.lists.DeferredTaskList;
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion;
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegionManager;
import net.caffeinemc.mods.sodium.client.render.chunk.translucent_sorting.SortBehavior;
import net.caffeinemc.mods.sodium.client.render.chunk.vertex.format.ChunkVertexType;
import net.caffeinemc.mods.sodium.client.util.MathUtil;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * What {@link SodiumTerrain} needs of Sodium 0.9's inside: its private renderer fields, read by reflection (reading needs no
 * change to its code), its build list and its sections' block entities. Sodium's own names, in both loaders' jars.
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

    /** The build list sections were last added to, and the sections added to it (packed positions). */
    private static Object queuedList;
    private static final LongOpenHashSet queuedInList = new LongOpenHashSet();

    /**
     * Sodium builds only the sections its main view or Iris's shadow pass has seen, so terrain behind the player may have no
     * mesh. Sodium 0.9's culler hands the chunk update one build list for the frame (a heap of packed section positions,
     * lowest first, replaced whenever a cull finishes, null before the first), which this frame's update drains within its
     * budget. The unbuilt sections within the views' range go in with the priority Sodium gives a section of the same kind in
     * view (its build kind, the distance, the in-view bias), each once per list. Returns how many went in.
     */
    static int queueBuilds(RenderSectionManager sections, RenderRegionManager regions, Vec3 camera, float maxDistance) throws IllegalAccessException {
        DeferredTaskList list = (DeferredTaskList) TASK_LISTS.get(sections);
        if (list == null) {
            return 0;
        }
        if (list != queuedList) {
            queuedList = list;
            queuedInList.clear();
        }
        // The section coordinates the positions count from (x and z; y counts from -128)
        int baseX = TASK_BASE_X.getInt(list);
        int baseZ = TASK_BASE_Z.getInt(list);
        int cameraX = (int) Math.floor(camera.x);
        int cameraY = (int) Math.floor(camera.y);
        int cameraZ = (int) Math.floor(camera.z);
        float invMaxDistance = 3.0F / Math.max(16.0F, maxDistance);
        double maxDistanceSq = (double) maxDistance * maxDistance;
        int queued = 0;
        for (RenderRegion region : regions.getLoadedRegions()) {
            double rx = region.getOriginX() - camera.x;
            double ry = region.getOriginY() - camera.y;
            double rz = region.getOriginZ() - camera.z;
            if (CubeView.nearestDistanceSq(rx, ry, rz, rx + 128.0, ry + 64.0, rz + 128.0) > maxDistanceSq) {
                continue;
            }
            for (RenderSection section : (RenderSection[]) REGION_SECTIONS.get(region)) {
                if (section == null || section.isDisposed()) {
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
                int localX = section.getChunkX() - baseX;
                int localY = section.getChunkY() + 128;
                int localZ = section.getChunkZ() - baseZ;
                if ((localX | localY | localZ) < 0 || localX > 1023 || localY > 1023 || localZ > 1023) {
                    continue;
                }
                long position = (long) localX << 20 | (long) localY << 10 | localZ;
                if (!queuedInList.add(position)) {
                    continue;
                }
                // TaskCollectingTree.getSectionPriority for a section in view, without its waiting-time term
                int dx = section.getCenterX() - cameraX;
                int dy = section.getCenterY() - cameraY;
                int dz = section.getCenterZ() - cameraZ;
                float distance = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
                float priority = ChunkUpdateTypes.getPriorityValue(type) + distance * invMaxDistance + Math.max(distance, 50.0F) * 0.012F - 3.0F;
                list.enqueue((long) MathUtil.floatToComparableInt(priority) << 32 | position);
                queued++;
            }
        }
        return queued;
    }

    /** The block entities of a region's section that are drawn while the section is seen, and those always drawn; null for none. */
    static BlockEntity @Nullable [] culledBlockEntities(RenderRegion region, int index) {
        return region.getCulledBlockEntities(index);
    }

    static BlockEntity @Nullable [] globalBlockEntities(RenderRegion region, int index) {
        return region.getGlobalBlockEntities(index);
    }
}
