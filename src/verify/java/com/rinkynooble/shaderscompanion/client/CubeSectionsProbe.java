package com.rinkynooble.shaderscompanion.client;

import me.jellysquid.mods.sodium.client.render.SodiumWorldRenderer;
import me.jellysquid.mods.sodium.client.render.chunk.ChunkUpdateType;
import me.jellysquid.mods.sodium.client.render.chunk.RenderSection;
import me.jellysquid.mods.sodium.client.render.chunk.RenderSectionManager;
import me.jellysquid.mods.sodium.client.render.chunk.region.RenderRegion;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;

/**
 * Dev runs only (-PdevSway): Embeddium's chunk sections within the cube's range by build state, ahead of the camera and
 * behind it. The main view never asks for the sections behind it, so those wait for the cube's build requests (or
 * Oculus's shadow pass) alone.
 */
public final class CubeSectionsProbe {
    private CubeSectionsProbe() {
    }

    public static String describe(Minecraft mc) {
        SodiumWorldRenderer renderer = SodiumWorldRenderer.instanceNullable();
        if (renderer == null || mc.player == null) {
            return "no world renderer";
        }
        try {
            RenderSectionManager sections = EmbeddiumAccess.sectionManager(renderer);
            Vec3 camera = mc.gameRenderer.getMainCamera().getPosition();
            double yaw = Math.toRadians(mc.player.getYRot());
            double forwardX = -Math.sin(yaw);
            double forwardZ = Math.cos(yaw);
            double maxDistanceSq = (double) CubeView.lastMaxDistance() * CubeView.lastMaxDistance();
            // [ahead, behind] x [built, never built and not queued or running, building, rebuild pending]
            int[][] counts = new int[2][4];
            for (RenderRegion region : EmbeddiumAccess.regions(sections).getLoadedRegions()) {
                for (int index = 0; index < RenderRegion.REGION_SIZE; index++) {
                    RenderSection section = region.getSection(index);
                    if (section == null || section.isDisposed()) {
                        continue;
                    }
                    double sx = (section.getChunkX() << 4) - camera.x;
                    double sy = (section.getChunkY() << 4) - camera.y;
                    double sz = (section.getChunkZ() << 4) - camera.z;
                    if (CubeView.nearestDistanceSq(sx, sy, sz, sx + 16.0, sy + 16.0, sz + 16.0) > maxDistanceSq) {
                        continue;
                    }
                    int side = (sx + 8.0) * forwardX + (sz + 8.0) * forwardZ >= 0.0 ? 0 : 1;
                    int state = section.getBuildCancellationToken() != null ? 2
                            : !section.isBuilt() ? 1
                            : section.getPendingUpdate() == ChunkUpdateType.REBUILD || section.getPendingUpdate() == ChunkUpdateType.IMPORTANT_REBUILD ? 3 : 0;
                    counts[side][state]++;
                }
            }
            return String.format("within the cube's range (%.0f blocks): ahead %d built, %d waiting, %d building, %d to rebuild; behind %d built, %d waiting, "
                            + "%d building, %d to rebuild; the cube queued %d this frame", CubeView.lastMaxDistance(), counts[0][0], counts[0][1], counts[0][2],
                    counts[0][3], counts[1][0], counts[1][1], counts[1][2], counts[1][3], CubeView.sectionsQueued);
        } catch (IllegalAccessException | RuntimeException e) {
            return "probe failed: " + e;
        }
    }
}
