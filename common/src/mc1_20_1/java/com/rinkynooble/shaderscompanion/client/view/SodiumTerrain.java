package com.rinkynooble.shaderscompanion.client.view;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.client.gl.Gl;
import java.nio.IntBuffer;
import java.util.function.Consumer;
import me.jellysquid.mods.sodium.client.gl.attribute.GlVertexAttribute;
import me.jellysquid.mods.sodium.client.gl.attribute.GlVertexFormat;
import me.jellysquid.mods.sodium.client.model.quad.properties.ModelQuadFacing;
import me.jellysquid.mods.sodium.client.render.SodiumWorldRenderer;
import me.jellysquid.mods.sodium.client.render.chunk.LocalSectionIndex;
import me.jellysquid.mods.sodium.client.render.chunk.RenderSection;
import me.jellysquid.mods.sodium.client.render.chunk.RenderSectionManager;
import me.jellysquid.mods.sodium.client.render.chunk.data.SectionRenderDataStorage;
import me.jellysquid.mods.sodium.client.render.chunk.data.SectionRenderDataUnsafe;
import me.jellysquid.mods.sodium.client.render.chunk.region.RenderRegion;
import me.jellysquid.mods.sodium.client.render.chunk.region.RenderRegionManager;
import me.jellysquid.mods.sodium.client.render.chunk.terrain.DefaultTerrainRenderPasses;
import me.jellysquid.mods.sodium.client.render.chunk.terrain.TerrainRenderPass;
import me.jellysquid.mods.sodium.client.render.chunk.vertex.format.ChunkMeshAttribute;
import me.jellysquid.mods.sodium.client.render.chunk.vertex.format.ChunkVertexType;
import net.irisshaders.iris.compat.sodium.impl.vertex_format.IrisChunkMeshAttributes;
import net.irisshaders.iris.compat.sodium.impl.vertex_format.terrain_xhfp.XHFPModelVertexType;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.PointerBuffer;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL32C;
import org.lwjgl.system.MemoryUtil;

/**
 * The chunk renderer's terrain as the views use it, on Embeddium 0.3.31 (Sodium's port to Forge 1.20.1, in Sodium's old
 * package): draws its built chunk meshes with the mod's own program, as Embeddium draws them, hands over the block entities
 * of its sections and has the sections a view needs built. The newer versions' class of this name does the same on Sodium.
 */
public final class SodiumTerrain {
    private static final String[] ATTRIBUTE_NAMES = {"a_PosId", "a_Color", "a_TexCoord", "a_LightCoord", "a_Normal", "a_BlockId", "a_MidBlock"};
    private static final int[] ATTRIBUTE_LOCATIONS = {1, 2, 3, 4, 10, 11, 14};
    private static final int MAX_DRAWS = 256 * ModelQuadFacing.COUNT;

    /** One of the programs the terrain is drawn with, and where its uniforms are. */
    private record Drawer(ViewProgram program, int regionOffset, int translucent, int plants) {
        static Drawer make(String defines, String fragmentDefines) {
            ViewProgram program = new ViewProgram("cube_terrain", defines, fragmentDefines, ATTRIBUTE_NAMES, ATTRIBUTE_LOCATIONS);
            Gl.useProgram(program.id);
            GL20C.glUniform1i(program.uniform("u_BlockAtlas"), 0);
            GL20C.glUniform1i(program.uniform("u_PlantIds"), LampPlants.UNIT);
            return new Drawer(program, program.uniform("u_RegionOffset"), program.uniform("u_Translucent"), program.uniform("u_Plants"));
        }
    }

    // GL objects, created on first use.
    private static Drawer views;
    private static Drawer shadows;
    /** The shadows with the plants apart ({@link LampPlants}), made once a shader pack wants them so. */
    private static Drawer plantShadows;
    private static int vertexArray;
    private static IntBuffer drawCounts;
    private static IntBuffer drawBaseVertices;
    private static PointerBuffer drawOffsets;
    /** The indices of the largest draw {@link #gather} put there. */
    private static int mostElements;

    /** The terrain vertex format last checked, its attributes (null when it can't be drawn) and why not. */
    private static ChunkVertexType checkedVertexType;
    private static GlVertexAttribute[] vertexAttributes;
    private static String formatProblem;

    private final RenderSectionManager sections;
    private final RenderRegionManager regions;

    private SodiumTerrain(RenderSectionManager sections) throws IllegalAccessException {
        this.sections = sections;
        this.regions = SodiumAccess.regions(sections);
    }

    /** The terrain now; null while the chunk renderer has no world. */
    static @Nullable SodiumTerrain current() throws IllegalAccessException {
        SodiumWorldRenderer renderer = SodiumWorldRenderer.instanceNullable();
        RenderSectionManager sections = renderer == null ? null : SodiumAccess.sectionManager(renderer);
        return sections == null ? null : new SodiumTerrain(sections);
    }

    /** Why the views can't draw it, or null when they can. */
    @Nullable String problem() throws IllegalAccessException {
        return checkVertexType(SodiumAccess.vertexType(this.sections));
    }

    /** Why Embeddium's terrain can't be drawn with this vertex format, or null when it can. */
    private static @Nullable String checkVertexType(ChunkVertexType type) {
        if (type == checkedVertexType) {
            return formatProblem;
        }
        checkedVertexType = type;
        vertexAttributes = null;
        formatProblem = null;
        if (!(type instanceof XHFPModelVertexType)) {
            formatProblem = "terrain isn't in Oculus's shader vertex format";
            return formatProblem;
        }
        GlVertexFormat<ChunkMeshAttribute> format = type.getVertexFormat();
        ChunkMeshAttribute[] keys = {
                ChunkMeshAttribute.POSITION_MATERIAL_MESH, ChunkMeshAttribute.COLOR_SHADE, ChunkMeshAttribute.BLOCK_TEXTURE,
                ChunkMeshAttribute.LIGHT_TEXTURE, IrisChunkMeshAttributes.NORMAL, IrisChunkMeshAttributes.BLOCK_ID, IrisChunkMeshAttributes.MID_BLOCK
        };
        GlVertexAttribute[] attributes = new GlVertexAttribute[keys.length];
        for (int i = 0; i < keys.length; i++) {
            try {
                attributes[i] = keys[i] == null ? null : format.getAttribute(keys[i]);
            } catch (RuntimeException e) {
                attributes[i] = null;
            }
            if (attributes[i] == null) {
                formatProblem = "terrain vertex format lacks " + ATTRIBUTE_NAMES[i];
                return formatProblem;
            }
        }
        vertexAttributes = attributes;
        ShadersCompanion.LOGGER.info("Shaders Companion: terrain vertex format accepted (stride {} bytes)", format.getStride());
        return null;
    }

    /** Creates the programs, the vertex array and the draw lists (once). */
    static void createResources() {
        views = Drawer.make("", "");
        shadows = Drawer.make("", ViewProgram.SHADOW);
        vertexArray = GL30C.glGenVertexArrays();
        Gl.bindVertexArray(vertexArray);
        for (int location : ATTRIBUTE_LOCATIONS) {
            GL20C.glEnableVertexAttribArray(location);
        }
        QuadIndices.bind();
        Gl.bindVertexArray(0);
        drawCounts = MemoryUtil.memAllocInt(MAX_DRAWS);
        drawBaseVertices = MemoryUtil.memAllocInt(MAX_DRAWS);
        drawOffsets = MemoryUtil.memCallocPointer(MAX_DRAWS);
    }

    /**
     * Has the sections within reach of the camera that have no mesh yet built in this frame's chunk update: what is behind
     * the player would stay without one ({@link SodiumAccess#queueBuilds}).
     */
    void build(Vec3 camera, float maxDistance) throws IllegalAccessException {
        CubeView.sectionsQueued = SodiumAccess.queueBuilds(this.sections, this.regions, camera, maxDistance);
    }

    /**
     * Hands over the block entities of the sections within reach that a view can see ({@code seen}, boxes relative to
     * {@code origin}), an array at a time (null ones too).
     */
    void blockEntities(Vec3 origin, BoxTest seen, double maxDistanceSq, Consumer<BlockEntity[]> out) {
        for (RenderRegion region : this.regions.getLoadedRegions()) {
            double rx = region.getOriginX() - origin.x;
            double ry = region.getOriginY() - origin.y;
            double rz = region.getOriginZ() - origin.z;
            if (CubeView.nearestDistanceSq(rx, ry, rz, rx + 128.0, ry + 64.0, rz + 128.0) > maxDistanceSq
                    || !seen.visible(rx, ry, rz, rx + 128.0, ry + 64.0, rz + 128.0)) {
                continue;
            }
            for (int index = 0; index < RenderRegion.REGION_SIZE; index++) {
                RenderSection section = region.getSection(index);
                if (section == null) {
                    continue;
                }
                double sx = (section.getChunkX() << 4) - origin.x;
                double sz = (section.getChunkZ() << 4) - origin.z;
                if (CubeView.nearestDistanceSq(sx, 0.0, sz, sx + 16.0, 0.0, sz + 16.0) <= maxDistanceSq) {
                    out.accept(section.getCulledBlockEntities());
                    out.accept(section.getGlobalBlockEntities());
                }
            }
        }
    }

    /**
     * Draws the chunk meshes a view can see ({@code seen}, boxes relative to the camera), positioned relative to the
     * view's origin: the camera for the cube, the mirrored camera for the mirror view.
     */
    void draw(BoxTest seen, Vec3 camera, Vec3 origin, boolean translucent) {
        this.draw(views, seen, camera, origin, translucent, LampPlants.ALL);
    }

    /**
     * Draws the depth of the opaque chunk meshes in a lamp's beam ({@code seen}, boxes relative to the camera), positioned
     * relative to the lamp: of them all, or all but plants, or plants alone ({@link LampPlants}, whose table is bound for those two).
     */
    void drawShadow(BoxTest seen, Vec3 camera, Vec3 lamp, int plants) {
        if (plants != LampPlants.ALL && plantShadows == null) {
            plantShadows = Drawer.make(LampPlants.defines(), ViewProgram.SHADOW);
        }
        this.draw(plants == LampPlants.ALL ? shadows : plantShadows, seen, camera, lamp, false, plants);
    }

    private void draw(Drawer drawer, BoxTest seen, Vec3 camera, Vec3 origin, boolean translucent, int plants) {
        ViewRenderer.use(drawer.program);
        Gl.depthFunc(GL11C.GL_LESS);
        Gl.activeTexture(GL13C.GL_TEXTURE0);
        Gl.bindTexture(GameTexture.BLOCKS.glId());
        Gl.bindVertexArray(vertexArray);
        QuadIndices.bind();

        BlockPos originBlock = BlockPos.containing(origin);
        // Embeddium sorts translucent geometry by default: then each section's quads sit in the UNASSIGNED facing
        // with their own indices in the region's index buffer, and the other passes share a quad index pattern.
        TerrainRenderPass[] passes = translucent
                ? new TerrainRenderPass[]{DefaultTerrainRenderPasses.TRANSLUCENT}
                : plants == LampPlants.ALONE ? new TerrainRenderPass[]{DefaultTerrainRenderPasses.CUTOUT}
                : new TerrainRenderPass[]{DefaultTerrainRenderPasses.SOLID, DefaultTerrainRenderPasses.CUTOUT};
        int boundBuffer = -1;
        int boundElements = QuadIndices.buffer();
        for (TerrainRenderPass pass : passes) {
            boolean sorted = pass.isSorted();
            GL20C.glUniform1i(drawer.translucent, pass == DefaultTerrainRenderPasses.TRANSLUCENT ? 1 : 0);
            if (plants != LampPlants.ALL) {
                // Plants are cut out: what the solid pass has goes in whole, or neither draw would have it
                GL20C.glUniform1i(drawer.plants, pass == DefaultTerrainRenderPasses.SOLID ? LampPlants.ALL : plants);
            }
            for (RenderRegion region : this.regions.getLoadedRegions()) {
                SectionRenderDataStorage storage = region.getStorage(pass);
                RenderRegion.DeviceResources resources = region.getResources();
                if (storage == null || resources == null) {
                    continue;
                }
                double cx = region.getOriginX() - camera.x;
                double cy = region.getOriginY() - camera.y;
                double cz = region.getOriginZ() - camera.z;
                if (!seen.visible(cx, cy, cz, cx + 128.0, cy + 64.0, cz + 128.0)) {
                    continue;
                }

                int draws = gather(region, storage, sorted, seen, camera, originBlock);
                if (draws == 0) {
                    continue;
                }

                int vertexBuffer = resources.getVertexBuffer().handle();
                if (vertexBuffer != boundBuffer) {
                    bindVertexBuffer(vertexBuffer);
                    boundBuffer = vertexBuffer;
                }
                int elementBuffer = sorted ? resources.getIndexBuffer().handle() : QuadIndices.buffer();
                if (elementBuffer != boundElements) {
                    GL15C.glBindBuffer(GL15C.GL_ELEMENT_ARRAY_BUFFER, elementBuffer);
                    boundElements = elementBuffer;
                }
                if (!sorted) {
                    QuadIndices.ensure(mostElements / 6);
                }
                GL20C.glUniform3f(drawer.regionOffset, (float) (region.getOriginX() - origin.x), (float) (region.getOriginY() - origin.y),
                        (float) (region.getOriginZ() - origin.z));
                drawCounts.position(0).limit(draws);
                drawBaseVertices.position(0).limit(draws);
                drawOffsets.position(0).limit(draws);
                GL32C.glMultiDrawElementsBaseVertex(GL11C.GL_TRIANGLES, drawCounts, GL11C.GL_UNSIGNED_INT, drawOffsets, drawBaseVertices);
                drawCounts.clear();
                drawBaseVertices.clear();
                drawOffsets.clear();
                ViewRenderer.drawCalls++;
            }
        }
        if (boundElements != QuadIndices.buffer()) {
            QuadIndices.bind();
        }
    }

    /**
     * Puts the draws of a region's chunk meshes that a view can see into the draw buffers, one per quad facing that can face
     * the view's origin; returns how many ({@link #mostElements}: the indices of the largest).
     */
    private static int gather(RenderRegion region, SectionRenderDataStorage storage, boolean sorted, BoxTest seen, Vec3 camera, BlockPos origin) {
        int draws = 0;
        mostElements = 0;
        for (int index = 0; index < RenderRegion.REGION_SIZE; index++) {
            long mesh = storage.getDataPointer(index);
            int slices = SectionRenderDataUnsafe.getSliceMask(mesh);
            if (slices == 0) {
                continue;
            }
            int chunkX = region.getChunkX() + LocalSectionIndex.unpackX(index);
            int chunkY = region.getChunkY() + LocalSectionIndex.unpackY(index);
            int chunkZ = region.getChunkZ() + LocalSectionIndex.unpackZ(index);
            double sx = (chunkX << 4) - camera.x;
            double sy = (chunkY << 4) - camera.y;
            double sz = (chunkZ << 4) - camera.z;
            if (!seen.visible(sx, sy, sz, sx + 16.0, sy + 16.0, sz + 16.0)) {
                continue;
            }
            if (!sorted) {
                slices &= visibleFacings(origin, chunkX, chunkY, chunkZ);
                if (slices == 0) {
                    continue;
                }
            }
            ViewRenderer.sectionsDrawn++;
            for (int facing = 0; facing < ModelQuadFacing.COUNT; facing++) {
                if ((slices >> facing & 1) == 0) {
                    continue;
                }
                int elements = SectionRenderDataUnsafe.getElementCount(mesh, facing);
                if (elements == 0) {
                    continue;
                }
                drawCounts.put(draws, elements);
                drawBaseVertices.put(draws, SectionRenderDataUnsafe.getVertexOffset(mesh, facing));
                drawOffsets.put(draws, sorted ? Integer.toUnsignedLong(SectionRenderDataUnsafe.getIndexOffset(mesh, facing)) : 0L);
                draws++;
                mostElements = Math.max(mostElements, elements);
                ViewRenderer.quadsDrawn += elements / 6;
            }
        }
        return draws;
    }

    private static void bindVertexBuffer(int handle) {
        Gl.bindBuffer(GL15C.GL_ARRAY_BUFFER, handle);
        for (int i = 0; i < ATTRIBUTE_LOCATIONS.length; i++) {
            GlVertexAttribute attribute = vertexAttributes[i];
            if (attribute.isIntType()) {
                GL30C.glVertexAttribIPointer(ATTRIBUTE_LOCATIONS[i], attribute.getCount(), attribute.getFormat(), attribute.getStride(), attribute.getPointer());
            } else {
                GL20C.glVertexAttribPointer(ATTRIBUTE_LOCATIONS[i], attribute.getCount(), attribute.getFormat(), attribute.isNormalized(), attribute.getStride(), attribute.getPointer());
            }
        }
    }

    /** The quad facings of a section that can face the view's origin (the same rule Embeddium uses for the main view). */
    private static int visibleFacings(BlockPos origin, int chunkX, int chunkY, int chunkZ) {
        int minX = chunkX << 4;
        int minY = chunkY << 4;
        int minZ = chunkZ << 4;
        int planes = 1 << ModelQuadFacing.UNASSIGNED.ordinal();
        if (origin.getX() > minX - 3) planes |= 1 << ModelQuadFacing.POS_X.ordinal();
        if (origin.getY() > minY - 3) planes |= 1 << ModelQuadFacing.POS_Y.ordinal();
        if (origin.getZ() > minZ - 3) planes |= 1 << ModelQuadFacing.POS_Z.ordinal();
        if (origin.getX() < minX + 16 + 3) planes |= 1 << ModelQuadFacing.NEG_X.ordinal();
        if (origin.getY() < minY + 16 + 3) planes |= 1 << ModelQuadFacing.NEG_Y.ordinal();
        if (origin.getZ() < minZ + 16 + 3) planes |= 1 << ModelQuadFacing.NEG_Z.ordinal();
        return planes;
    }
}
