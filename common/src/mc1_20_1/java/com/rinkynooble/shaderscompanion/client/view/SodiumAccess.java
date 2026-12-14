package com.rinkynooble.shaderscompanion.client.view;

import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import java.lang.reflect.Field;
import java.util.ArrayDeque;
import java.util.EnumMap;
import java.util.Map;
import me.jellysquid.mods.sodium.client.render.SodiumWorldRenderer;
import me.jellysquid.mods.sodium.client.render.chunk.ChunkRenderer;
import me.jellysquid.mods.sodium.client.render.chunk.ChunkUpdateType;
import me.jellysquid.mods.sodium.client.render.chunk.RenderSection;
import me.jellysquid.mods.sodium.client.render.chunk.RenderSectionManager;
import me.jellysquid.mods.sodium.client.render.chunk.region.RenderRegion;
import me.jellysquid.mods.sodium.client.render.chunk.region.RenderRegionManager;
import me.jellysquid.mods.sodium.client.render.chunk.vertex.format.ChunkVertexType;
import net.minecraft.world.phys.Vec3;

/**
 * What {@link SodiumTerrain} needs of Embeddium's inside: its private renderer fields, read by reflection, and its build
 * queues (Embeddium is Sodium's port to Forge 1.20.1, in Sodium's old
 * package; the newer lines read Sodium's the same way, with the same methods where they mean the same). A mixin accessor
 * would work too, but Embeddium logs any mod mixin into its classes as an error ("instance is now tainted"), and reading
 * needs no change to its code.
 */
final class SodiumAccess {
    private static final Field RENDER_SECTION_MANAGER = field(SodiumWorldRenderer.class, "renderSectionManager");
    private static final Field REGIONS = field(RenderSectionManager.class, "regions");
    private static final Field CHUNK_RENDERER = field(RenderSectionManager.class, "chunkRenderer");
    private static final Field REBUILD_LISTS = field(RenderSectionManager.class, "rebuildLists");

    /** Sections a frame asks to have built at once, which the frame waits for. */
    private static final int URGENT_BUILDS = 2;

    private SodiumAccess() {
    }

    private static Field field(Class<?> owner, String name) {
        try {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (ReflectiveOperationException | RuntimeException e) {
            throw new IllegalStateException("Embeddium field " + owner.getSimpleName() + "." + name + " not found", e);
        }
    }

    static RenderSectionManager sectionManager(SodiumWorldRenderer renderer) throws IllegalAccessException {
        return (RenderSectionManager) RENDER_SECTION_MANAGER.get(renderer);
    }

    static RenderRegionManager regions(RenderSectionManager sections) throws IllegalAccessException {
        return (RenderRegionManager) REGIONS.get(sections);
    }

    /** The terrain's vertex format, as the chunk renderer was made with it (Oculus's extended one while a pack is on). */
    static ChunkVertexType vertexType(RenderSectionManager sections) throws IllegalAccessException {
        return ((ChunkRenderer) CHUNK_RENDERER.get(sections)).getVertexType();
    }

    /**
     * Embeddium builds only the sections its main view or Oculus's shadow pass has seen, so terrain behind the player
     * may have no mesh. Queues the unbuilt sections within the cube's range for building, the way Embeddium's own
     * visibility pass does (same queues, same size limits); this frame's chunk update then submits them. With its "Always
     * Defer Chunk Updates" off, a change near the player is marked urgent: those wait for nothing but the visibility pass
     * too, so they are taken as well, a few a frame, since Embeddium finishes that queue before the frame goes on. Returns how many were queued.
     */
    @SuppressWarnings("unchecked")
    static int queueBuilds(RenderSectionManager sections, RenderRegionManager regions, Vec3 camera, float maxDistance) throws IllegalAccessException {
        // The visibility pass's build queues, which this frame's chunk update submits from
        Map<ChunkUpdateType, ArrayDeque<RenderSection>> queues = (Map<ChunkUpdateType, ArrayDeque<RenderSection>>) REBUILD_LISTS.get(sections);
        if (queues == null) {
            return 0;
        }
        double maxDistanceSq = (double) maxDistance * maxDistance;
        // What is queued already, per queue, once it is asked for: a queue can hold thousands of sections
        Map<ChunkUpdateType, ReferenceOpenHashSet<RenderSection>> known = new EnumMap<>(ChunkUpdateType.class);
        int queued = 0;
        int urgent = 0;
        for (RenderRegion region : regions.getLoadedRegions()) {
            double rx = region.getOriginX() - camera.x;
            double ry = region.getOriginY() - camera.y;
            double rz = region.getOriginZ() - camera.z;
            if (CubeView.nearestDistanceSq(rx, ry, rz, rx + 128.0, ry + 64.0, rz + 128.0) > maxDistanceSq) {
                continue;
            }
            for (int index = 0; index < RenderRegion.REGION_SIZE; index++) {
                RenderSection section = region.getSection(index);
                if (section == null || section.isDisposed() || section.getBuildCancellationToken() != null) {
                    continue;
                }
                ChunkUpdateType type = section.getPendingUpdate();
                boolean isUrgent = type == ChunkUpdateType.IMPORTANT_REBUILD;
                if (type != ChunkUpdateType.INITIAL_BUILD && type != ChunkUpdateType.REBUILD && !(isUrgent && urgent < URGENT_BUILDS)) {
                    continue;
                }
                double sx = (section.getChunkX() << 4) - camera.x;
                double sy = (section.getChunkY() << 4) - camera.y;
                double sz = (section.getChunkZ() << 4) - camera.z;
                if (CubeView.nearestDistanceSq(sx, sy, sz, sx + 16.0, sy + 16.0, sz + 16.0) > maxDistanceSq) {
                    continue;
                }
                ArrayDeque<RenderSection> queue = queues.get(type);
                if (queue != null && queue.size() < type.getMaximumQueueSize()
                        && known.computeIfAbsent(type, t -> new ReferenceOpenHashSet<>(queue)).add(section)) {
                    queue.add(section);
                    queued++;
                    urgent += isUrgent ? 1 : 0;
                }
            }
        }
        return queued;
    }
}
