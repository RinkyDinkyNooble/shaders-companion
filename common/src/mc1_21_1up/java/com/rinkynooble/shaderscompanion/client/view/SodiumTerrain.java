package com.rinkynooble.shaderscompanion.client.view;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.client.gl.Gl;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.caffeinemc.mods.sodium.client.model.quad.properties.ModelQuadFacing;
import net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer;
import net.caffeinemc.mods.sodium.client.render.chunk.LocalSectionIndex;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager;
import net.caffeinemc.mods.sodium.client.render.chunk.data.SectionRenderDataStorage;
import net.caffeinemc.mods.sodium.client.render.chunk.data.SectionRenderDataUnsafe;
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion;
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegionManager;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.DefaultTerrainRenderPasses;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.TerrainRenderPass;
import net.caffeinemc.mods.sodium.client.render.chunk.vertex.format.ChunkVertexType;
import net.irisshaders.iris.vertices.sodium.terrain.XHFPModelVertexType;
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
 * The chunk renderer's terrain as the views use it, on Sodium 0.8 and 0.9 (Minecraft 1.21.1 and later): draws its built
 * chunk meshes with the mod's own program, as Sodium draws them, hands over the block entities of its sections and has the
 * sections a view needs built. 1.20.1's class of this name does the same on Embeddium. What differs between Sodium 0.8 and
 * 0.9 is in {@link SodiumAccess} and {@link TerrainGl}.
 */
public final class SodiumTerrain {
    /**
     * Sodium's chunk vertex attributes and Iris's additions (see cube_terrain.vsh), at the locations Sodium and Iris bind
     * them to. Iris adds only the attributes the shader pack's programs use: the normal, block id and mid-block ones may
     * be missing, and the program then takes a constant (and works the normal out per pixel).
     */
    private static final String[] ATTRIBUTE_NAMES = {"a_Position", "a_Color", "a_TexCoord", "a_LightAndData", "a_Normal", "a_BlockId", "a_MidBlock"};
    private static final int[] ATTRIBUTE_LOCATIONS = {0, 1, 2, 3, 10, 11, 14};
    /** The first attributes every format has; the rest are optional. */
    private static final int REQUIRED_ATTRIBUTES = 4;
    private static final int NORMAL_ATTRIBUTE = 4;
    private static final int MAX_DRAWS = 256 * ModelQuadFacing.COUNT;

    /** One of the programs the terrain is drawn with, and where its uniforms are. */
    private record Drawer(ViewProgram program, int regionOffset, int translucent, int plants, int alphaCutoff, int hasNormal) {
        static Drawer make(String defines, String fragmentDefines) {
            ViewProgram program = new ViewProgram("cube_terrain", defines, fragmentDefines, ATTRIBUTE_NAMES, ATTRIBUTE_LOCATIONS);
            Gl.useProgram(program.id);
            GL20C.glUniform1i(program.uniform("u_BlockAtlas"), 0);
            GL20C.glUniform1i(program.uniform("u_PlantIds"), LampPlants.UNIT);
            return new Drawer(program, program.uniform("u_RegionOffset"), program.uniform("u_Translucent"), program.uniform("u_Plants"),
                    program.uniform("u_AlphaCutoff"), program.uniform("u_HasNormal"));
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

    /** The terrain vertex format last checked, its attributes (null when it can't be drawn; an optional one may be null) and why not. */
    private static ChunkVertexType checkedVertexType;
    private static Attribute[] vertexAttributes;
    private static String formatProblem;
    /** The vertex format whose attributes the vertex array is set up for (enabled arrays, constants for missing ones). */
    private static Attribute[] appliedAttributes;

    /** This frame's wish for built sections, taken by {@link #beforeChunkUpdate}: the camera (null for none) and the views' range. */
    private static Vec3 buildCamera;
    private static float buildDistance;

    private final RenderSectionManager sections;
    private final RenderRegionManager regions;
    /** Whether the translucent pass reads each region's own index buffer (Sodium's translucency sorting on). */
    private final boolean indexedTranslucent;

    /**
     * One terrain vertex attribute as the vertex array binds it: its component count and GL type, whether it is
     * normalized or read as integers, the stride and its offset (from {@link TerrainGl}, per Minecraft line).
     */
    record Attribute(int count, int glType, boolean normalized, boolean integer, int stride, int offset) {
    }

    private SodiumTerrain(RenderSectionManager sections) throws IllegalAccessException {
        this.sections = sections;
        this.regions = SodiumAccess.regions(sections);
        this.indexedTranslucent = SodiumAccess.indexedTranslucent(sections);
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

    /** Why Sodium's terrain can't be drawn with this vertex format, or null when it can. */
    private static @Nullable String checkVertexType(ChunkVertexType type) {
        if (type == checkedVertexType) {
            return formatProblem;
        }
        checkedVertexType = type;
        vertexAttributes = null;
        formatProblem = null;
        if (!(type instanceof XHFPModelVertexType)) {
            // Sodium's own compact format: the shader pack's programs use none of Iris's attributes (or no pack is on)
            formatProblem = type == null ? "Sodium's chunk renderer has no vertex format" : "terrain isn't in Iris's shader vertex format";
            return formatProblem;
        }
        Attribute[] attributes = TerrainGl.attributes(type);
        List<String> missing = new ArrayList<>();
        for (int i = 0; i < ATTRIBUTE_NAMES.length; i++) {
            if (attributes[i] == null) {
                if (i < REQUIRED_ATTRIBUTES) {
                    formatProblem = "terrain vertex format lacks " + ATTRIBUTE_NAMES[i];
                    return formatProblem;
                }
                missing.add(ATTRIBUTE_NAMES[i]);
            }
        }
        vertexAttributes = attributes;
        appliedAttributes = null;
        ShadersCompanion.LOGGER.info("Shaders Companion: terrain vertex format accepted (stride {} bytes{})", TerrainGl.stride(type),
                missing.isEmpty() ? "" : "; the shader pack uses no " + String.join(", ", missing) + ": drawn without");
        return null;
    }

    /** Creates the programs, the vertex array and the draw lists (once). */
    static void createResources() {
        views = Drawer.make("", "");
        shadows = Drawer.make("", ViewProgram.SHADOW);
        vertexArray = GL30C.glGenVertexArrays();
        Gl.bindVertexArray(vertexArray);
        QuadIndices.bind();
        Gl.bindVertexArray(0);
        drawCounts = MemoryUtil.memAllocInt(MAX_DRAWS);
        drawBaseVertices = MemoryUtil.memAllocInt(MAX_DRAWS);
        drawOffsets = MemoryUtil.memCallocPointer(MAX_DRAWS);
    }

    /**
     * Has the sections within reach of the camera that have no mesh yet built in this frame's chunk update: what is behind
     * the player would stay without one. Sodium's visibility pass, which runs before that update, replaces its build queues,
     * so they are queued only as the update starts ({@link #beforeChunkUpdate}); Embeddium's submits first, so 1.20.1 queues
     * them at once.
     */
    void build(Vec3 camera, float maxDistance) {
        buildCamera = camera;
        buildDistance = maxDistance;
    }

    /** Sodium's chunk update for the main view starts (SodiumChunkUpdateMixin, after its visibility pass). */
    public static void beforeChunkUpdate(RenderSectionManager sections) {
        Vec3 camera = buildCamera;
        buildCamera = null;
        if (camera != null) {
            CubeView.guarded(() -> CubeView.sectionsQueued = SodiumAccess.queueBuilds(sections, SodiumAccess.regions(sections), camera, buildDistance));
        }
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
                BlockEntity[] culled = SodiumAccess.culledBlockEntities(region, index);
                BlockEntity[] global = SodiumAccess.globalBlockEntities(region, index);
                if (culled == null && global == null) {
                    continue;
                }
                double sx = ((region.getChunkX() + LocalSectionIndex.unpackX(index)) << 4) - origin.x;
                double sz = ((region.getChunkZ() + LocalSectionIndex.unpackZ(index)) << 4) - origin.z;
                if (CubeView.nearestDistanceSq(sx, 0.0, sz, sx + 16.0, 0.0, sz + 16.0) <= maxDistanceSq) {
                    out.accept(culled);
                    out.accept(global);
                }
            }
        }
    }

    /**
     * Draws the chunk meshes a view can see ({@code seen}, boxes relative to the camera), positioned relative to the
     * view's origin: the camera for the cube, the mirrored camera for the mirror view. As Sodium's own renderer draws
     * them: per section, its base vertex and its quad facings' vertex counts (in the order of its facing list), one draw
     * per facing that can face the view's origin; the translucent pass with sorting on reads the region's own index
     * buffer (sorted sections their own indices, the rest the region's quad pattern), every other pass the shared quad
     * pattern ({@link QuadIndices}).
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
        applyAttributes();
        GL20C.glUniform1i(drawer.hasNormal, vertexAttributes[NORMAL_ATTRIBUTE] != null ? 1 : 0);

        BlockPos originBlock = BlockPos.containing(origin);
        TerrainRenderPass[] passes = translucent
                ? new TerrainRenderPass[]{DefaultTerrainRenderPasses.TRANSLUCENT}
                : plants == LampPlants.ALONE ? new TerrainRenderPass[]{DefaultTerrainRenderPasses.CUTOUT}
                : new TerrainRenderPass[]{DefaultTerrainRenderPasses.SOLID, DefaultTerrainRenderPasses.CUTOUT};
        int boundBuffer = -1;
        int boundElements = QuadIndices.buffer();
        for (TerrainRenderPass pass : passes) {
            boolean regionIndices = pass.isTranslucent() && this.indexedTranslucent;
            GL20C.glUniform1i(drawer.translucent, pass == DefaultTerrainRenderPasses.TRANSLUCENT ? 1 : 0);
            if (plants != LampPlants.ALL) {
                // Plants are cut out: what the solid pass has goes in whole, or neither draw would have it
                GL20C.glUniform1i(drawer.plants, pass == DefaultTerrainRenderPasses.SOLID ? LampPlants.ALL : plants);
            }
            // Iris's vertex format has no material bits: the pass says what is cut out (Sodium cuts every cutout block at 0.1)
            GL20C.glUniform1f(drawer.alphaCutoff, pass.supportsFragmentDiscard() ? 0.1F : 0.0F);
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

                int draws = gather(region, storage, pass.isTranslucent(), regionIndices, seen, camera, originBlock);
                if (draws == 0) {
                    continue;
                }

                int vertexBuffer = TerrainGl.geometryBuffer(resources);
                if (vertexBuffer != boundBuffer) {
                    bindVertexBuffer(vertexBuffer);
                    boundBuffer = vertexBuffer;
                }
                int elementBuffer = regionIndices ? TerrainGl.indexBuffer(resources) : QuadIndices.buffer();
                if (elementBuffer != boundElements) {
                    GL15C.glBindBuffer(GL15C.GL_ELEMENT_ARRAY_BUFFER, elementBuffer);
                    boundElements = elementBuffer;
                }
                if (!regionIndices) {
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
    private static int gather(RenderRegion region, SectionRenderDataStorage storage, boolean translucent, boolean regionIndices, BoxTest seen, Vec3 camera, BlockPos origin) {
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
            if (!translucent) {
                slices &= visibleFacings(origin, chunkX, chunkY, chunkZ);
                if (slices == 0) {
                    continue;
                }
            }
            if (draws + ModelQuadFacing.COUNT > MAX_DRAWS) {
                break;
            }
            ViewRenderer.sectionsDrawn++;
            long baseVertex = SectionRenderDataUnsafe.getBaseVertex(mesh);
            if (regionIndices && SectionRenderDataUnsafe.isLocalIndex(mesh)) {
                // A sorted section: its own indices, one run per facing in facing order
                long element = SectionRenderDataUnsafe.getBaseElement(mesh);
                for (int facing = 0; facing < ModelQuadFacing.COUNT; facing++) {
                    long vertices = SectionRenderDataUnsafe.getVertexCount(mesh, facing);
                    int elements = (int) ((vertices >> 2) * 6L);
                    if (elements > 0 && (slices >> facing & 1) != 0) {
                        put(draws++, elements, baseVertex, element << 2);
                    }
                    baseVertex += vertices;
                    element += elements;
                }
            } else {
                // Quads in the order of the section's facing list, all indexed by the same quad pattern
                long patternOffset = regionIndices ? SectionRenderDataUnsafe.getBaseElement(mesh) << 2 : 0L;
                long facingList = SectionRenderDataUnsafe.getFacingList(mesh);
                for (int slot = 0; slot < ModelQuadFacing.COUNT; slot++) {
                    long vertices = SectionRenderDataUnsafe.getVertexCount(mesh, slot);
                    if (vertices == 0L) {
                        continue;
                    }
                    int facing = (int) (facingList >>> slot * 8 & 0xFFL);
                    int elements = (int) ((vertices >> 2) * 6L);
                    if ((slices >> facing & 1) != 0) {
                        put(draws++, elements, baseVertex, patternOffset);
                    }
                    baseVertex += vertices;
                }
            }
        }
        return draws;
    }

    private static void put(int draw, int elements, long baseVertex, long indexOffset) {
        drawCounts.put(draw, elements);
        drawBaseVertices.put(draw, (int) baseVertex);
        drawOffsets.put(draw, indexOffset);
        mostElements = Math.max(mostElements, elements);
        ViewRenderer.quadsDrawn += elements / 6;
    }

    /**
     * Sets the bound terrain vertex array up for the current vertex format: the attributes it has read from the
     * vertex buffer, the optional ones it lacks a constant (block id 0 is "not listed", mid-block 0 is no light).
     */
    private static void applyAttributes() {
        if (appliedAttributes == vertexAttributes) {
            return;
        }
        appliedAttributes = vertexAttributes;
        for (int i = 0; i < ATTRIBUTE_LOCATIONS.length; i++) {
            if (vertexAttributes[i] != null) {
                GL20C.glEnableVertexAttribArray(ATTRIBUTE_LOCATIONS[i]);
            } else {
                GL20C.glDisableVertexAttribArray(ATTRIBUTE_LOCATIONS[i]);
                if (i == ATTRIBUTE_LOCATIONS.length - 1) {
                    GL20C.glVertexAttrib4f(ATTRIBUTE_LOCATIONS[i], 0.0F, 0.0F, 0.0F, 0.0F);
                } else {
                    GL30C.glVertexAttribI4ui(ATTRIBUTE_LOCATIONS[i], 0, 0, 0, 0);
                }
            }
        }
    }

    private static void bindVertexBuffer(int handle) {
        Gl.bindBuffer(GL15C.GL_ARRAY_BUFFER, handle);
        for (int i = 0; i < ATTRIBUTE_LOCATIONS.length; i++) {
            Attribute attribute = vertexAttributes[i];
            if (attribute == null) {
                continue;
            }
            if (attribute.integer()) {
                GL30C.glVertexAttribIPointer(ATTRIBUTE_LOCATIONS[i], attribute.count(), attribute.glType(), attribute.stride(), attribute.offset());
            } else {
                GL20C.glVertexAttribPointer(ATTRIBUTE_LOCATIONS[i], attribute.count(), attribute.glType(), attribute.normalized(), attribute.stride(), attribute.offset());
            }
        }
    }

    /** The quad facings of a section that can face the view's origin (the same rule Sodium uses for the main view). */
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
