package com.rinkynooble.shaderscompanion.client.view;

import com.rinkynooble.shaderscompanion.client.far.FarViews;
import com.rinkynooble.shaderscompanion.client.gl.Gl;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.List;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL32C;
import org.lwjgl.system.MemoryUtil;

/**
 * Draws one view (a cube face or the mirror view) into the bound target as surface data (see API.md): the built
 * chunk meshes ({@link SodiumTerrain}), the collected entities with a program of the mod's own, and the mod's far terrain
 * ({@link FarViews}). {@link CubeView} runs the frame and says what to draw.
 */
final class ViewRenderer {
    /** The cut plane of a view without one, and the camera offset of a view whose origin is the camera. */
    static final float[] NO_CLIP = {0.0F, 0.0F, 0.0F, 1.0F};
    static final float[] NO_OFFSET = {0.0F, 0.0F, 0.0F};

    private static final String[] ENTITY_ATTRIBUTES = {"a_Position", "a_Color", "a_TexCoord", "a_Light", "a_Normal", "a_Meta"};
    private static final int[] ENTITY_LOCATIONS = {0, 1, 2, 3, 4, 5};
    /** Entities cast no lamp's shadow from nearer to it than this (blocks): the holder's hand, the gun beside its lens. */
    private static final float LAMP_ENTITY_NEAR = 0.8F;

    // Counts for the status line: this frame's views together
    static int sectionsDrawn;
    static int drawCalls;
    static long quadsDrawn;

    /** The view being drawn: its projection, cut plane and the camera relative to its origin (none and zero for the cube). */
    private static FloatBuffer matrixBuffer;
    private static float[] viewClipPlane = NO_CLIP;
    private static float[] viewCamera = NO_OFFSET;
    /** 1 / log2(far / near) for this frame's views. */
    private static float logDepth;
    /** The mobs and block entities (a frame old) and the local player in first person (this frame's, mirror view only). */
    private static List<EntityCapture.Batch> entityBatches = List.of();
    private static List<EntityCapture.Batch> playerBatches = List.of();
    /** The offset that takes the collected entities' vertices to this frame's camera. */
    private static final float[] entityOffset = {0.0F, 0.0F, 0.0F};

    // GL objects, created on first use.
    private static ViewProgram entityProgram;
    private static int uEntityTranslucent;
    private static ViewProgram entityShadowProgram;
    private static int uShadowTranslucent;
    private static int entityVertexArray;
    private static int entityBuffer;
    private static int playerVertexArray;
    private static int playerBuffer;
    private static ByteBuffer entityStaging;

    private ViewRenderer() {
    }

    /** Creates the programs, buffers and vertex arrays on first use. */
    static void ensureResources() {
        if (entityProgram != null) {
            return;
        }
        ViewProgram entities = new ViewProgram("cube_entity", EntityVertices.DEFINES, ENTITY_ATTRIBUTES, ENTITY_LOCATIONS);
        ViewProgram shadows = new ViewProgram("cube_entity", EntityVertices.DEFINES, ViewProgram.SHADOW, ENTITY_ATTRIBUTES, ENTITY_LOCATIONS);
        SodiumTerrain.createResources();
        uEntityTranslucent = entities.uniform("u_Translucent");
        entityBuffer = GL15C.glGenBuffers();
        entityVertexArray = createEntityVertexArray(entityBuffer);
        playerBuffer = GL15C.glGenBuffers();
        playerVertexArray = createEntityVertexArray(playerBuffer);
        Gl.bindVertexArray(0);
        Gl.useProgram(entities.id);
        GL20C.glUniform1i(entities.uniform("u_Texture"), 0);
        Gl.useProgram(shadows.id);
        GL20C.glUniform1i(shadows.uniform("u_Texture"), 0);
        uShadowTranslucent = shadows.uniform("u_Translucent");
        entityShadowProgram = shadows;
        matrixBuffer = MemoryUtil.memAllocFloat(16);
        entityProgram = entities;
    }

    /** A vertex array over an entity buffer, in {@link EntityVertices}' layout, with the shared quad indices. */
    static int createEntityVertexArray(int buffer) {
        int array = GL30C.glGenVertexArrays();
        Gl.bindVertexArray(array);
        Gl.bindBuffer(GL15C.GL_ARRAY_BUFFER, buffer);
        int stride = EntityVertices.STRIDE;
        GL20C.glVertexAttribPointer(0, 3, GL11C.GL_FLOAT, false, stride, 0L);
        GL20C.glVertexAttribPointer(1, 4, GL11C.GL_UNSIGNED_BYTE, true, stride, 12L);
        GL20C.glVertexAttribPointer(2, 2, GL11C.GL_FLOAT, false, stride, 16L);
        GL30C.glVertexAttribIPointer(3, 2, GL11C.GL_UNSIGNED_SHORT, stride, 24L);
        GL20C.glVertexAttribPointer(4, 3, GL11C.GL_BYTE, true, stride, 28L);
        GL30C.glVertexAttribIPointer(5, 2, GL11C.GL_UNSIGNED_SHORT, stride, 32L);
        for (int location = 0; location < ENTITY_ATTRIBUTES.length; location++) {
            GL20C.glEnableVertexAttribArray(location);
        }
        QuadIndices.bind();
        return array;
    }

    /**
     * Starts a frame's drawing: zeroes the counts, sets the depth scale for the views' far plane and sets the GL state
     * every view draws with (the caller has saved it, and binds each view's target).
     */
    static void beginFrame(float near, float far) {
        sectionsDrawn = 0;
        drawCalls = 0;
        quadsDrawn = 0;
        logDepth = (float) (1.0 / (Math.log(far / near) / Math.log(2.0)));
        setState();
    }

    private static void setState() {
        Gl.disableBlend();
        Gl.disableCull();
        Gl.enableDepthTest();
        Gl.depthFunc(GL11C.GL_LESS);
        Gl.depthMask(true);
        Gl.colorMask(true, true, true, true);
        Gl.stencilMask(0xFF);
        Gl.enableScissorTest();
        Gl.activeTexture(GL13C.GL_TEXTURE0);
        GameTexture.filterAsGame();
    }

    /** Takes the local player's vertices for this frame's mirror view (none when the capture is empty). */
    static void setPlayer(EntityCapture capture) {
        playerBatches = upload(capture, playerVertexArray, playerBuffer);
    }

    /** Takes the mobs' and block entities' vertices for the next frame's views. */
    static void setEntities(EntityCapture capture) {
        entityBatches = upload(capture, entityVertexArray, entityBuffer);
    }

    static void clearPlayer() {
        playerBatches = List.of();
    }

    static void clearEntities() {
        entityBatches = List.of();
    }

    /** No entities of either kind, and the memory their vertices went through is freed. */
    static void forgetEntities() {
        clearPlayer();
        clearEntities();
        MemoryUtil.memFree(entityStaging);
        entityStaging = null;
    }

    /** The offset that takes the collected entities' vertices (relative to the camera they were collected at) to this frame's camera. */
    static void setEntityOffset(float x, float y, float z) {
        entityOffset[0] = x;
        entityOffset[1] = y;
        entityOffset[2] = z;
    }

    /** Uploads a collection's vertices to its buffer and returns its batches. */
    static List<EntityCapture.Batch> upload(EntityCapture capture, int array, int buffer) {
        int vertices = capture.vertexCount();
        if (vertices == 0) {
            return List.of();
        }
        int bytes = vertices * EntityVertices.STRIDE;
        if (entityStaging == null || entityStaging.capacity() < bytes) {
            if (entityStaging != null) {
                MemoryUtil.memFree(entityStaging);
            }
            entityStaging = MemoryUtil.memAlloc(Math.max(bytes, 1 << 20));
        }
        List<EntityCapture.Batch> batches = capture.write(entityStaging);
        entityStaging.position(0).limit(bytes);
        Gl.bindBuffer(GL15C.GL_ARRAY_BUFFER, buffer);
        GL15C.glBufferData(GL15C.GL_ARRAY_BUFFER, entityStaging, GL15C.GL_STREAM_DRAW);
        entityStaging.clear();
        int maxQuads = 0;
        for (EntityCapture.Batch batch : batches) {
            maxQuads = Math.max(maxQuads, batch.vertexCount() / 4);
        }
        Gl.bindVertexArray(array);
        QuadIndices.bind();
        QuadIndices.ensure(maxQuads);
        return batches;
    }

    /**
     * How a view gets the far terrain ({@link FarViews}): the matrix its far terrain is culled by, for positions relative
     * to the camera (null: the view's own), its cut plane for positions relative to the camera (null for none), and
     * whether that plane is level (far water up to a voxel above it is the mirror's own water, cut with it).
     */
    record Far(Matrix4f cull, float[] cut, boolean levelPlane) {
    }

    /**
     * Draws a view into the bound target (viewport and scissor set): opaque surfaces first (blocks, entities, far
     * terrain), then translucent ones (water, glass) over them with the depth test, so each texel keeps the nearest
     * surface. The far terrain is drawn only where the chunk terrain and the entities drew nothing (the stencil).
     *
     * @param viewProjection the view's matrix for positions relative to its origin
     * @param seen           the chunk sections and entities the view can see (boxes relative to the camera)
     * @param far            how the view gets the far terrain, or null for none
     * @param origin         the view's origin: the camera for the cube, the mirrored camera for the mirror view
     * @param clipPlane      the view's cut plane ({@link #NO_CLIP} for none)
     * @param cameraOffset   the camera relative to the view's origin
     * @param terrain        the chunk terrain
     * @param mirror         whether this is the mirror view, which also draws the local player
     * @param afterOpaque    run between the opaque and the translucent surfaces (null for nothing)
     */
    static void drawView(Matrix4f viewProjection, BoxTest seen, Far far, Vec3 camera, Vec3 origin, float[] clipPlane, float[] cameraOffset,
                         SodiumTerrain terrain, boolean mirror, Runnable afterOpaque) {
        viewProjection.get(matrixBuffer);
        viewClipPlane = clipPlane;
        viewCamera = cameraOffset;
        // The far terrain's selection for this view, before anything is drawn: positions relative to the camera
        int farSlice = -1;
        if (far != null) {
            Matrix4f farMatrix = new Matrix4f(viewProjection).translate((float) (camera.x - origin.x), (float) (camera.y - origin.y), (float) (camera.z - origin.z));
            farSlice = FarViews.select(far.cull() != null ? far.cull() : farMatrix, farMatrix, (float) (origin.x - camera.x), (float) (origin.y - camera.y),
                    (float) (origin.z - camera.z), far.cut(), far.levelPlane(), mirror);
        }
        GL11C.glEnable(GL11C.GL_STENCIL_TEST);
        try {
            markTexels(true);
            terrain.draw(seen, camera, origin, false);
            drawEntities(false, mirror);
            markTexels(false);
            drawFar(farSlice, false);
            if (afterOpaque != null) {
                afterOpaque.run();
            }
            markTexels(true);
            terrain.draw(seen, camera, origin, true);
            drawEntities(true, mirror);
            markTexels(false);
            drawFar(farSlice, true);
        } finally {
            GL11C.glDisable(GL11C.GL_STENCIL_TEST);
            viewClipPlane = NO_CLIP;
            viewCamera = NO_OFFSET;
        }
    }

    /** Sets the GL state lamps' shadow maps are drawn with (the caller has saved it, and binds their target). */
    static void beginShadows() {
        setState();
    }

    /**
     * Draws a lamp's shadow map into the bound target (viewport and scissor set, its depth cleared): the depth of the chunk
     * meshes and of the entities the last frame collected that cast shadows, as shares of the lamp's reach. Water and glass
     * let its light through. The counts of the frame's views stay as they are.
     *
     * @param viewProjection the lamp's matrix for positions relative to it
     * @param seen           what lies in its beam (boxes relative to the camera)
     * @param beforePlants   run once all but the plants ({@link LampPlants}) is drawn, which then come on top (null: all in one go)
     */
    static void drawShadow(Matrix4f viewProjection, BoxTest seen, Vec3 camera, Vec3 lamp, SodiumTerrain terrain, float reach, Runnable beforePlants) {
        int sections = sectionsDrawn;
        int draws = drawCalls;
        long quads = quadsDrawn;
        float viewsDepth = logDepth;
        viewProjection.get(matrixBuffer);
        logDepth = 1.0F / reach;
        viewCamera = new float[]{(float) (camera.x - lamp.x), (float) (camera.y - lamp.y), (float) (camera.z - lamp.z)};
        if (beforePlants != null) {
            LampPlants.bind();
        }
        try {
            terrain.drawShadow(seen, camera, lamp, beforePlants == null ? LampPlants.ALL : LampPlants.WITHOUT);
            if (!entityBatches.isEmpty()) {
                entityShadowProgram.use(matrixBuffer, logDepth, LAMP_ENTITY_NEAR, NO_CLIP, viewCamera);
                entityShadowProgram.setCamera(viewCamera[0] + entityOffset[0], viewCamera[1] + entityOffset[1], viewCamera[2] + entityOffset[2]);
                Gl.bindVertexArray(entityVertexArray);
                for (int translucent = 0; translucent <= 1; translucent++) {
                    GL20C.glUniform1i(uShadowTranslucent, translucent);
                    drawEntityBatches(entityBatches, translucent != 0, true);
                }
            }
            if (beforePlants != null) {
                beforePlants.run();
                terrain.drawShadow(seen, camera, lamp, LampPlants.ALONE);
            }
        } finally {
            if (beforePlants != null) {
                LampPlants.unbind();
            }
            viewCamera = NO_OFFSET;
            logDepth = viewsDepth;
            sectionsDrawn = sections;
            drawCalls = draws;
            quadsDrawn = quads;
        }
    }

    /**
     * The stencil for a view's passes: chunk terrain and entities mark the texels they draw (mark true), and the far
     * terrain is drawn only where nothing is marked (false). So the chunk terrain stays in front wherever it reaches, as
     * in the main view, and the far terrain doesn't show through it where both describe the same surface near the
     * render distance's edge.
     */
    private static void markTexels(boolean mark) {
        if (mark) {
            Gl.stencilFunc(GL11C.GL_ALWAYS, 1, 0xFF);
            Gl.stencilOp(GL11C.GL_KEEP, GL11C.GL_KEEP, GL11C.GL_REPLACE);
        } else {
            Gl.stencilFunc(GL11C.GL_EQUAL, 0, 0xFF);
            Gl.stencilOp(GL11C.GL_KEEP, GL11C.GL_KEEP, GL11C.GL_KEEP);
        }
    }

    /** Binds a program with the current view's projection, depth scale, cut plane and camera offset. */
    static void use(ViewProgram viewProgram) {
        viewProgram.use(matrixBuffer, logDepth, CubeView.NEAR, viewClipPlane, viewCamera);
    }

    /**
     * Draws the collected entities: opaque and glowing layers, or translucent ones. The mobs and block entities were
     * collected after the last frame, relative to its camera; the mirror view also draws the local player.
     */
    private static void drawEntities(boolean translucent, boolean mirror) {
        if (entityBatches.isEmpty() && (!mirror || playerBatches.isEmpty())) {
            return;
        }
        use(entityProgram);
        GL20C.glUniform1i(uEntityTranslucent, translucent ? 1 : 0);
        // Overlay layers (eyes, armour, clothing) sit exactly on the model's surface
        Gl.depthFunc(GL11C.GL_LEQUAL);
        if (mirror && !playerBatches.isEmpty()) {
            Gl.bindVertexArray(playerVertexArray);
            drawEntityBatches(playerBatches, translucent, false);
        }
        if (!entityBatches.isEmpty()) {
            entityProgram.setCamera(viewCamera[0] + entityOffset[0], viewCamera[1] + entityOffset[1], viewCamera[2] + entityOffset[2]);
            Gl.bindVertexArray(entityVertexArray);
            drawEntityBatches(entityBatches, translucent, false);
        }
        Gl.depthFunc(GL11C.GL_LESS);
    }

    private static void drawEntityBatches(List<EntityCapture.Batch> batches, boolean translucent, boolean shadows) {
        int notFor = shadows ? EntityVertices.VIEWS : EntityVertices.SHADOWS;
        GameTexture bound = null;
        boolean skip = false;
        for (EntityCapture.Batch batch : batches) {
            if ((batch.kind() == EntityCapture.KIND_TRANSLUCENT) != translucent || batch.use() == notFor) {
                continue;
            }
            if (!batch.texture().equals(bound)) {
                bound = batch.texture();
                int id = bound.glId();
                skip = id == 0;
                if (!skip) {
                    Gl.bindTexture(id);
                }
            }
            if (skip) {
                continue;
            }
            GL32C.glDrawElementsBaseVertex(GL11C.GL_TRIANGLES, batch.vertexCount() / 4 * 6, GL11C.GL_UNSIGNED_INT, 0L, batch.firstVertex());
            drawCalls++;
            quadsDrawn += batch.vertexCount() / 4;
        }
    }

    /** Draws a view's far terrain, its opaque or translucent part, where the stencil leaves room (its slice from FarViews.select). */
    private static void drawFar(int slice, boolean translucent) {
        if (slice < 0) {
            return;
        }
        FarViews.draw(slice, translucent, logDepth, CubeView.NEAR);
        drawCalls++;
    }
}
