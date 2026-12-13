package com.rinkynooble.shaderscompanion.client;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.rinkynooble.shaderscompanion.ShadersCompanion;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.irisshaders.iris.shaderpack.materialmap.NamespacedId;
import net.irisshaders.iris.shaderpack.materialmap.WorldRenderingSettings;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import me.jellysquid.mods.sodium.client.render.chunk.RenderSection;
import me.jellysquid.mods.sodium.client.render.chunk.region.RenderRegion;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.fml.util.ObfuscationReflectionHelper;
import org.lwjgl.system.MemoryUtil;
import it.unimi.dsi.fastutil.objects.Object2IntFunction;

/**
 * Collects the entities near the camera as surface geometry for the cube and the mirror view. Each entity is drawn through
 * Minecraft's own {@link EntityRenderDispatcher} into this buffer source, which keeps each render type's texture and
 * stores the vertices in the cube's entity layout instead of drawing them: the types entities are drawn with, and the
 * blocks' (falling blocks, what a piston moves, parts of modded machines). Render types without a texture or with
 * another vertex layout (name tags, leads, enchantment glint, shadows) are dropped. Oculus only wraps its own buffer
 * sources and Embeddium falls back to the plain vertex calls for consumers it doesn't know, so neither changes this.
 * <p>
 * Entity LOD (config entityLod): each mob's and block entity's vertices are kept, and far ones are drawn again only
 * every few collections ({@link #refreshInterval}, staggered); in between their kept vertices are copied in, moved by
 * how far they moved. Drawing through the renderers is most of the mod's processor time in crowded places; a copy
 * costs a few microseconds. Kept vertices also stand in for a mob the time budget leaves out.
 */
final class EntityCapture implements MultiBufferSource {
    /**
     * Bytes per vertex: position float3, colour ubyte4, texture float2, light ushort2, normal byte4, id ushort, then a
     * ushort with 1 on a glowing layer and the overlay's code from bit 8 on (cube_entity.vsh).
     */
    static final int STRIDE = 36;
    static final int KIND_OPAQUE = 0;
    static final int KIND_TRANSLUCENT = 1;
    static final int KIND_EMISSIVE = 2;
    /** The data texture's id field for entities: this bit plus entity.properties id + 1 (0 = not listed). */
    static final int ENTITY_ID_BIT = 0x8000;
    /** The overlay's code for a hurt mob's red; 0 is none, 1 to 15 a whiter and whiter flash. */
    private static final int RED_OVERLAY = 16;

    private static final Class<?> COMPOSITE_TYPE = compositeType();
    private static final Field STATE = field(COMPOSITE_TYPE, "f_110511_");
    private static final Field TEXTURE_STATE = field(RenderType.CompositeState.class, "f_110576_");
    private static final Field NAME = field(RenderStateShard.class, "f_110133_");
    private static final Field SHOULD_RENDER_SHADOW = field(EntityRenderDispatcher.class, "f_114368_");
    private static final Method CUTOUT_TEXTURE = method(RenderStateShard.EmptyTextureStateShard.class, "m_142706_");
    private static final TypeInfo SKIP = new TypeInfo(null, -1, false);
    /** Logs each render type the first time it is asked for, and whether it is kept (-Dshaderscompanion.logTypes=true). */
    private static final boolean LOG_TYPES = Boolean.getBoolean("shaderscompanion.logTypes");
    /** Failures of one entity or block entity type after which it is left out for as long as the world is loaded. */
    private static final int MAX_FAILURES = 3;
    private static final String[] SKIPPED_NAMES = {"glint", "shadow", "crumbling", "outline", "lightning", "energy_swirl", "leash", "water_mask"};
    /** Entity LOD: one more collection between redraws for every this many blocks away, up to MAX_REFRESH_INTERVAL. */
    private static final double REFRESH_STEP_BLOCKS = 16.0;
    private static final int MAX_REFRESH_INTERVAL = 4;
    /** Kept vertices not used for this many collections are dropped. */
    private static final int KEEP_COLLECTIONS = 40;
    /**
     * Render types with vertex memory of their own (and render types looked at) at most: past this, a collection frees
     * them all and starts over, so a mod that makes new render types as it draws doesn't grow the memory without end.
     */
    private static final int MAX_SINKS = 1024;
    private static final int MAX_TYPES = 4096;
    private static final int INTS_PER_VERTEX = STRIDE / 4;

    /** {@code triangles}: drawn as triangles, kept as quads whose last corner is there twice. */
    record TypeInfo(ResourceLocation texture, int kind, boolean triangles) {
    }

    /** A run of vertices sharing a texture and kind, at {@code firstVertex} in the uploaded buffer. */
    record Batch(ResourceLocation texture, int kind, int firstVertex, int vertexCount) {
    }

    private final Map<RenderType, TypeInfo> types = new IdentityHashMap<>();
    private final Map<RenderType, Sink> sinks = new IdentityHashMap<>();
    private final List<Sink> sinkList = new ArrayList<>();
    private final Map<Object, Integer> failures = new HashMap<>();
    private final List<Entity> candidates = new ArrayList<>();
    private final List<BlockEntity> blockCandidates = new ArrayList<>();
    private final VertexConsumer discard = new Sink(SKIP);
    private int currentId;
    private int currentLight;
    /** Entity LOD: each mob's and block entity's last drawn vertices, and the collections counted so far. */
    private final Map<Object, Kept> kept = new IdentityHashMap<>();
    private Object keptLevel;
    private int collection;
    private boolean lod;
    private boolean overflowLogged;

    int entitiesDrawn;
    int blockEntitiesDrawn;
    /** Of those, the ones whose kept vertices were copied in (entity LOD). */
    int reused;
    boolean mirrorPlayerDrawn;

    /**
     * Draws the local player in first person into the sinks, for the mirror view only ({@code mirrorSeen}, boxes
     * relative to the camera): the cube's camera sits inside its head. The game doesn't draw that player itself, so
     * this can run before the world is drawn and show this frame's pose. Meant for a capture of its own, which only
     * the mirror view draws.
     */
    void collectLocalPlayer(Minecraft mc, Camera camera, float partialTick, BoxTest mirrorSeen) {
        this.mirrorPlayerDrawn = false;
        EntityRenderDispatcher dispatcher = mc.getEntityRenderDispatcher();
        Entity entity = camera.getEntity();
        if (mc.level == null || dispatcher.camera == null || entity == null || camera.isDetached() || !shows(entity)
                || this.gaveUp(entity.getType())) {
            return;
        }
        Vec3 origin = camera.getPosition();
        if (!this.visible(entity, origin, mirrorSeen)) {
            return;
        }
        this.candidates.clear();
        this.candidates.add(entity);
        // Never kept or reused: drawn fresh each frame
        this.lod = false;
        this.drawCandidates(dispatcher, origin, partialTick, 1, Long.MAX_VALUE);
        this.mirrorPlayerDrawn = this.entitiesDrawn > 0;
        this.entitiesDrawn = 0;
    }

    /**
     * Draws the entities within range that a view can see ({@code seen}, boxes relative to the camera) into the sinks,
     * nearest first, leaving out the local player in first person. Meant to run after the world is drawn, for the
     * next frame's views: renderers that keep animation state per frame (GeckoLib's share one clock per model) then
     * see the game's own draw first, as without this mod.
     */
    void collect(Minecraft mc, Camera camera, float partialTick, BoxTest seen, double maxDistance, int maxCount, long budgetNanos) {
        this.entitiesDrawn = 0;
        EntityRenderDispatcher dispatcher = mc.getEntityRenderDispatcher();
        if (mc.level == null || maxCount <= 0 || dispatcher.camera == null) {
            return;
        }
        Vec3 origin = camera.getPosition();
        Entity cameraEntity = camera.getEntity();
        double maxDistanceSq = maxDistance * maxDistance;
        this.candidates.clear();
        for (Entity entity : mc.level.entitiesForRendering()) {
            if (!shows(entity) || this.gaveUp(entity.getType())) {
                continue;
            }
            if (entity == cameraEntity && !camera.isDetached()) {
                continue;
            }
            double x = Mth.lerp(partialTick, entity.xOld, entity.getX()) - origin.x;
            double y = Mth.lerp(partialTick, entity.yOld, entity.getY()) - origin.y;
            double z = Mth.lerp(partialTick, entity.zOld, entity.getZ()) - origin.z;
            if (x * x + y * y + z * z > maxDistanceSq) {
                continue;
            }
            if (this.visible(entity, origin, seen)) {
                this.candidates.add(entity);
            }
        }
        if (this.candidates.isEmpty()) {
            return;
        }
        this.candidates.sort((a, b) -> Double.compare(a.distanceToSqr(origin), b.distanceToSqr(origin)));
        this.drawCandidates(dispatcher, origin, partialTick, maxCount, budgetNanos);
    }

    /**
     * Whether the game draws anything of the entity. Invisible ones aren't left out: the renderers hide a mob's body or an
     * item frame's frame, and still draw its armour and what it holds. Armour stands with nothing on them are, since
     * servers use crowds of those for floating text, and they would take the places of the mobs around them.
     */
    private static boolean shows(Entity entity) {
        if (entity.isSpectator()) {
            return false;
        }
        if (entity instanceof ArmorStand stand && stand.isInvisible()) {
            for (ItemStack worn : stand.getAllSlots()) {
                if (!worn.isEmpty()) {
                    return true;
                }
            }
            return false;
        }
        return true;
    }

    /** Whether a view can see the entity; a modded one that can't say how large it is counts as one that can't be drawn. */
    private boolean visible(Entity entity, Vec3 origin, BoxTest seen) {
        try {
            AABB box = entity.getBoundingBoxForCulling().move(-origin.x, -origin.y, -origin.z).inflate(0.5);
            return seen.visible(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ);
        } catch (RuntimeException | LinkageError e) {
            this.countFailure(entity.getType(), String.valueOf(EntityType.getKey(entity.getType())), e);
            return false;
        }
    }

    /**
     * Draws the first candidates into the sinks, relative to {@code origin}, until the count runs out. Once the time
     * budget is spent, only kept vertices are copied in (entity LOD).
     */
    private void drawCandidates(EntityRenderDispatcher dispatcher, Vec3 origin, float partialTick, int maxCount, long budgetNanos) {
        Object2IntFunction<NamespacedId> entityIds = WorldRenderingSettings.INSTANCE.getEntityIds();
        boolean shadows = readShadowSetting(dispatcher);
        dispatcher.setRenderShadow(false);
        long start = System.nanoTime();
        try (CaptureBufferSource.Redirect redirect = CaptureBufferSource.redirect(this)) {
            PoseStack poseStack = new PoseStack();
            int count = Math.min(maxCount, this.candidates.size());
            for (int i = 0; i < count; i++) {
                Entity entity = this.candidates.get(i);
                double x = Mth.lerp(partialTick, entity.xOld, entity.getX()) - origin.x;
                double y = Mth.lerp(partialTick, entity.yOld, entity.getY()) - origin.y;
                double z = Mth.lerp(partialTick, entity.zOld, entity.getZ()) - origin.z;
                int left = this.reuseOrSkip(entity, x, y, z, System.nanoTime() - start < budgetNanos);
                if (left != DRAW) {
                    this.entitiesDrawn += left;
                    continue;
                }
                float yaw = Mth.lerp(partialTick, entity.yRotO, entity.getYRot());
                this.currentId = ENTITY_ID_BIT | idOf(entityIds, entity);
                int[] marks = this.markSinks();
                try {
                    this.currentLight = dispatcher.getPackedLightCoords(entity, partialTick);
                    dispatcher.render(entity, x, y, z, yaw, partialTick, poseStack, this, this.currentLight);
                    this.dropPartialQuads();
                    this.entitiesDrawn++;
                    this.keep(entity, marks, x, y, z);
                } catch (Throwable t) {
                    this.fail(marks, entity.getType(), String.valueOf(EntityType.getKey(entity.getType())), t);
                    poseStack = new PoseStack();
                }
            }
        } finally {
            dispatcher.setRenderShadow(shadows);
        }
    }

    /**
     * Starts a collection: empties every sink, and drops kept vertices that went unused for a while. Entity LOD is used
     * when {@code lod} is set; kept vertices are dropped when it isn't or the world changed.
     */
    void begin(Object level, boolean lod) {
        this.lod = lod;
        if (this.sinkList.size() > MAX_SINKS || this.types.size() > MAX_TYPES) {
            if (!this.overflowLogged) {
                this.overflowLogged = true;
                ShadersCompanion.LOGGER.warn("Shaders Companion: entities used {} render types ({} with vertices); their memory is freed and starts over"
                        + " (logged once)", this.types.size(), this.sinkList.size());
            }
            this.releaseSinks();
        }
        if (!lod || level != this.keptLevel) {
            this.kept.clear();
            this.keptLevel = level;
        }
        for (Sink sink : this.sinkList) {
            sink.vertices = 0;
        }
        this.entitiesDrawn = 0;
        this.blockEntitiesDrawn = 0;
        this.reused = 0;
        this.mirrorPlayerDrawn = false;
        this.collection++;
        if (this.collection % KEEP_COLLECTIONS == 0) {
            this.kept.values().removeIf(entry -> this.collection - entry.usedAt > KEEP_COLLECTIONS);
        }
    }

    /** Frees every sink's vertex memory and forgets the render types and kept vertices (which point into the sinks). */
    private void releaseSinks() {
        for (Sink sink : this.sinkList) {
            MemoryUtil.memFree(sink.data);
            sink.data = null;
        }
        this.sinkList.clear();
        this.sinks.clear();
        this.types.clear();
        this.kept.clear();
    }

    /** The render types with vertex memory of their own, and that memory in bytes (for the status line). */
    int sinkCount() {
        return this.sinkList.size();
    }

    long sinkBytes() {
        long bytes = 0L;
        for (Sink sink : this.sinkList) {
            bytes += sink.data.capacity();
        }
        return bytes;
    }

    /**
     * Lets go of every entity, block entity and world this capture refers to (no world loaded), and frees the sinks'
     * vertex memory (the next collection makes its sinks again). Types that failed get another chance.
     */
    void forget() {
        this.releaseSinks();
        this.failures.clear();
        this.keptLevel = null;
        this.candidates.clear();
        this.blockCandidates.clear();
    }

    /** {@link #reuseOrSkip}: the entity has to be drawn. */
    private static final int DRAW = -1;

    /** Entity LOD: collections between redraws at this squared distance from the camera. */
    static int refreshInterval(double distanceSq) {
        return Math.min(MAX_REFRESH_INTERVAL, 1 + (int) (Math.sqrt(distanceSq) / REFRESH_STEP_BLOCKS));
    }

    /**
     * Entity LOD and the time budget, for a mob or block entity at x, y, z relative to the camera: copies its kept
     * vertices into the sinks, moved to where it is now, when it isn't due to be drawn again or the budget is spent
     * (returns 1, one more drawn); returns 0 when it is left out (budget spent, nothing kept) and DRAW when it has to
     * be drawn.
     */
    private int reuseOrSkip(Object key, double x, double y, double z, boolean inBudget) {
        Kept entry = this.lod ? this.kept.get(key) : null;
        if (entry == null) {
            return inBudget ? DRAW : 0;
        }
        int interval = refreshInterval(x * x + y * y + z * z);
        // Staggered, so a crowd seen at once isn't all drawn again in the same frame
        boolean due = this.collection - entry.drawnAt >= interval || Math.floorMod(this.collection + System.identityHashCode(key), interval) == 0;
        if (due && inBudget) {
            return DRAW;
        }
        entry.usedAt = this.collection;
        entry.copyTo((float) (x - entry.x), (float) (y - entry.y), (float) (z - entry.z));
        this.reused++;
        return 1;
    }

    /** Entity LOD: keeps the vertices a mob or block entity just added to the sinks (after marks), drawn at x, y, z. */
    private void keep(Object key, int[] marks, double x, double y, double z) {
        if (!this.lod) {
            return;
        }
        Kept entry = this.kept.computeIfAbsent(key, k -> new Kept());
        entry.drawnAt = this.collection;
        entry.usedAt = this.collection;
        entry.x = x;
        entry.y = y;
        entry.z = z;
        entry.copyFrom(this.sinkList, marks);
    }

    /**
     * Draws the block entities (chests, signs, modded machines) of Embeddium's sections within range that a view can
     * see ({@code seen}, boxes relative to the camera), nearest first, until the count or the time budget runs out.
     */
    void collectBlockEntities(Minecraft mc, Camera camera, float partialTick, BoxTest seen, Iterable<RenderRegion> regions,
                              double maxDistance, int maxCount, long budgetNanos) {
        BlockEntityRenderDispatcher dispatcher = mc.getBlockEntityRenderDispatcher();
        if (mc.level == null || maxCount <= 0 || dispatcher.camera == null) {
            return;
        }
        Vec3 origin = camera.getPosition();
        double maxDistanceSq = maxDistance * maxDistance;
        this.blockCandidates.clear();
        for (RenderRegion region : regions) {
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
                if (CubeView.nearestDistanceSq(sx, 0.0, sz, sx + 16.0, 0.0, sz + 16.0) > maxDistanceSq) {
                    continue;
                }
                this.addBlockEntities(section.getCulledBlockEntities(), origin, seen, maxDistanceSq);
                this.addBlockEntities(section.getGlobalBlockEntities(), origin, seen, maxDistanceSq);
            }
        }
        if (this.blockCandidates.isEmpty()) {
            return;
        }
        this.blockCandidates.sort((a, b) -> Double.compare(a.getBlockPos().distToCenterSqr(origin), b.getBlockPos().distToCenterSqr(origin)));
        long start = System.nanoTime();
        PoseStack poseStack = new PoseStack();
        int count = Math.min(maxCount, this.blockCandidates.size());
        try (CaptureBufferSource.Redirect redirect = CaptureBufferSource.redirect(this)) {
            for (int i = 0; i < count; i++) {
                BlockEntity blockEntity = this.blockCandidates.get(i);
                double x = blockEntity.getBlockPos().getX() - origin.x;
                double y = blockEntity.getBlockPos().getY() - origin.y;
                double z = blockEntity.getBlockPos().getZ() - origin.z;
                int left = this.reuseOrSkip(blockEntity, x, y, z, System.nanoTime() - start < budgetNanos);
                if (left != DRAW) {
                    this.blockEntitiesDrawn += left;
                    continue;
                }
                this.currentId = ENTITY_ID_BIT;
                this.currentLight = 0xF000F0;
                int[] marks = this.markSinks();
                try {
                    poseStack.pushPose();
                    poseStack.translate(x, y, z);
                    dispatcher.render(blockEntity, partialTick, poseStack, this);
                    poseStack.popPose();
                    this.dropPartialQuads();
                    this.blockEntitiesDrawn++;
                    this.keep(blockEntity, marks, x, y, z);
                } catch (Throwable t) {
                    this.fail(marks, blockEntity.getType(), "block entity " + BlockEntityType.getKey(blockEntity.getType()), t);
                    poseStack = new PoseStack();
                }
            }
        }
    }

    private void addBlockEntities(BlockEntity[] blockEntities, Vec3 origin, BoxTest seen, double maxDistanceSq) {
        if (blockEntities == null) {
            return;
        }
        for (BlockEntity blockEntity : blockEntities) {
            if (blockEntity == null || blockEntity.isRemoved() || this.gaveUp(blockEntity.getType())) {
                continue;
            }
            double x = blockEntity.getBlockPos().getX() - origin.x;
            double y = blockEntity.getBlockPos().getY() - origin.y;
            double z = blockEntity.getBlockPos().getZ() - origin.z;
            if ((x + 0.5) * (x + 0.5) + (y + 0.5) * (y + 0.5) + (z + 0.5) * (z + 0.5) > maxDistanceSq) {
                continue;
            }
            if (seen.visible(x - 1.0, y - 1.0, z - 1.0, x + 2.0, y + 2.0, z + 2.0)) {
                this.blockCandidates.add(blockEntity);
            }
        }
    }

    /** Whether drawing this entity or block entity type failed often enough to leave it out. */
    private boolean gaveUp(Object type) {
        return !this.failures.isEmpty() && this.failures.getOrDefault(type, 0) >= MAX_FAILURES;
    }

    /**
     * Handles an entity or block entity whose drawing threw: drops its partial geometry and counts the failure for its
     * type, logging the first one and the one after which the type is left out.
     */
    private void fail(int[] marks, Object type, String name, Throwable t) {
        this.rollBack(marks);
        this.countFailure(type, name, t);
    }

    private void countFailure(Object type, String name, Throwable t) {
        int failed = this.failures.merge(type, 1, Integer::sum);
        if (failed == 1 || failed == MAX_FAILURES) {
            ShadersCompanion.LOGGER.warn("Shaders Companion: drawing {} into the cube failed{}", name,
                    failed == MAX_FAILURES ? "; leaving it out from now on" : "", t);
        }
    }

    /** Vertex counts of every sink, so a failed entity's partial geometry can be dropped. */
    private int[] markSinks() {
        int[] marks = new int[this.sinkList.size()];
        for (int i = 0; i < marks.length; i++) {
            marks[i] = this.sinkList.get(i).vertices;
        }
        return marks;
    }

    /** An entity that left a quad unfinished would shift every quad after it. */
    private void dropPartialQuads() {
        for (Sink sink : this.sinkList) {
            sink.vertices -= sink.vertices % 4;
        }
    }

    private void rollBack(int[] marks) {
        for (int i = 0; i < this.sinkList.size(); i++) {
            Sink sink = this.sinkList.get(i);
            // Sinks created during the failed entity come after the marked ones and start empty.
            sink.vertices = i < marks.length ? marks[i] : 0;
            sink.discardPartialVertex();
        }
    }

    /** Total vertices collected this frame. */
    int vertexCount() {
        int total = 0;
        for (Sink sink : this.sinkList) {
            total += sink.vertices;
        }
        return total;
    }

    /**
     * Copies the collected vertices to {@code target} (at least {@link #vertexCount()} * STRIDE bytes) and returns the
     * batches, opaque ones first.
     */
    List<Batch> write(ByteBuffer target) {
        List<Batch> batches = new ArrayList<>();
        int vertex = 0;
        for (int kind = 0; kind <= KIND_EMISSIVE; kind++) {
            for (Sink sink : this.sinkList) {
                int count = sink.vertices;
                if (count == 0 || sink.info.kind != kind) {
                    continue;
                }
                MemoryUtil.memCopy(MemoryUtil.memAddress(sink.data), MemoryUtil.memAddress(target) + (long) vertex * STRIDE, (long) count * STRIDE);
                batches.add(new Batch(sink.info.texture, kind, vertex, count));
                vertex += count;
            }
        }
        return batches;
    }

    @Override
    public VertexConsumer getBuffer(RenderType type) {
        Sink sink = this.sinks.get(type);
        if (sink != null) {
            return sink;
        }
        TypeInfo info = this.types.get(type);
        if (info == null) {
            info = resolve(type);
            this.types.put(type, info);
            if (LOG_TYPES) {
                ShadersCompanion.LOGGER.info("Shaders Companion: render type {} {}", type, info == SKIP ? "left out" : "kept");
            }
        }
        if (info == SKIP) {
            return this.discard;
        }
        sink = new Sink(info);
        this.sinks.put(type, sink);
        this.sinkList.add(sink);
        return sink;
    }

    private static int idOf(Object2IntFunction<NamespacedId> entityIds, Entity entity) {
        if (entityIds == null) {
            return 0;
        }
        int id = entityIds.applyAsInt(Materials.namespacedId(BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType())));
        return id < 0 ? 0 : Math.min(id + 1, 0x3FFF);
    }

    /** What a render type draws: its texture and whether it is opaque, translucent or glowing; SKIP when the cube can't use it. */
    private static TypeInfo resolve(RenderType type) {
        try {
            // The block layout has every field the sinks keep, as the entities' does
            if (type.format() != DefaultVertexFormat.NEW_ENTITY && type.format() != DefaultVertexFormat.BLOCK
                    || type.mode() != VertexFormat.Mode.QUADS && type.mode() != VertexFormat.Mode.TRIANGLES || COMPOSITE_TYPE == null || !COMPOSITE_TYPE.isInstance(type)) {
                return SKIP;
            }
            String name = String.valueOf(NAME.get(type));
            for (String skipped : SKIPPED_NAMES) {
                if (name.contains(skipped)) {
                    return SKIP;
                }
            }
            Object textureState = TEXTURE_STATE.get(STATE.get(type));
            Object texture = textureState == null ? null : CUTOUT_TEXTURE.invoke(textureState);
            if (!(texture instanceof Optional<?> optional) || optional.isEmpty() || !(optional.get() instanceof ResourceLocation location)) {
                return SKIP;
            }
            int kind = name.contains("eyes") || name.contains("emissive") ? KIND_EMISSIVE
                    : name.contains("translucent") ? KIND_TRANSLUCENT : KIND_OPAQUE;
            return new TypeInfo(location, kind, type.mode() == VertexFormat.Mode.TRIANGLES);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return SKIP;
        }
    }

    private static boolean readShadowSetting(EntityRenderDispatcher dispatcher) {
        try {
            return SHOULD_RENDER_SHADOW == null || SHOULD_RENDER_SHADOW.getBoolean(dispatcher);
        } catch (IllegalAccessException e) {
            return true;
        }
    }

    private static Class<?> compositeType() {
        try {
            return Class.forName("net.minecraft.client.renderer.RenderType$CompositeRenderType");
        } catch (ClassNotFoundException e) {
            ShadersCompanion.LOGGER.warn("Shaders Companion: RenderType$CompositeRenderType not found; entities won't be drawn");
            return null;
        }
    }

    private static Field field(Class<?> owner, String srgName) {
        if (owner == null) {
            return null;
        }
        try {
            return ObfuscationReflectionHelper.findField(owner, srgName);
        } catch (RuntimeException e) {
            ShadersCompanion.LOGGER.warn("Shaders Companion: field {} not found in {}", srgName, owner.getName());
            return null;
        }
    }

    private static Method method(Class<?> owner, String srgName) {
        try {
            return ObfuscationReflectionHelper.findMethod(owner, srgName);
        } catch (RuntimeException e) {
            ShadersCompanion.LOGGER.warn("Shaders Companion: method {} not found in {}", srgName, owner.getName());
            return null;
        }
    }

    /**
     * Entity LOD: one mob's or block entity's vertices as last drawn, per sink, with where it was then (relative to the
     * camera then) and the collections it was drawn and last used in.
     */
    private static final class Kept {
        int drawnAt;
        int usedAt;
        double x;
        double y;
        double z;
        private Sink[] sinks = new Sink[0];
        private int[] counts = new int[0];
        private int[] data = new int[0];
        private int parts;

        /** Copies the vertices each sink got after its mark (sinks past the marks are new and count from 0). */
        void copyFrom(List<Sink> sinkList, int[] marks) {
            int total = 0;
            int parts = 0;
            for (int i = 0; i < sinkList.size(); i++) {
                int added = sinkList.get(i).vertices - (i < marks.length ? marks[i] : 0);
                if (added > 0) {
                    total += added;
                    parts++;
                }
            }
            if (this.sinks.length < parts) {
                this.sinks = new Sink[parts];
                this.counts = new int[parts];
            }
            if (this.data.length < total * INTS_PER_VERTEX) {
                this.data = new int[total * INTS_PER_VERTEX];
            }
            this.parts = 0;
            int at = 0;
            for (int i = 0; i < sinkList.size(); i++) {
                Sink sink = sinkList.get(i);
                int from = i < marks.length ? marks[i] : 0;
                int added = sink.vertices - from;
                if (added <= 0) {
                    continue;
                }
                this.sinks[this.parts] = sink;
                this.counts[this.parts] = added;
                this.parts++;
                int ints = added * INTS_PER_VERTEX;
                MemoryUtil.memIntBuffer(MemoryUtil.memAddress(sink.data) + (long) from * STRIDE, ints).get(this.data, at, ints);
                at += ints;
            }
        }

        /** Appends the kept vertices to their sinks, moved by dx, dy, dz. */
        void copyTo(float dx, float dy, float dz) {
            int at = 0;
            for (int part = 0; part < this.parts; part++) {
                Sink sink = this.sinks[part];
                int count = this.counts[part];
                int ints = count * INTS_PER_VERTEX;
                sink.reserve(count);
                long address = MemoryUtil.memAddress(sink.data) + (long) sink.vertices * STRIDE;
                MemoryUtil.memIntBuffer(address, ints).put(this.data, at, ints);
                // Then each vertex's position moved
                for (int v = 0; v < count; v++, address += STRIDE, at += INTS_PER_VERTEX) {
                    MemoryUtil.memPutFloat(address, Float.intBitsToFloat(this.data[at]) + dx);
                    MemoryUtil.memPutFloat(address + 4, Float.intBitsToFloat(this.data[at + 1]) + dy);
                    MemoryUtil.memPutFloat(address + 8, Float.intBitsToFloat(this.data[at + 2]) + dz);
                }
                sink.vertices += count;
            }
        }
    }

    /** Stores one render type's vertices in the cube's entity layout. */
    private final class Sink implements VertexConsumer {
        final TypeInfo info;
        ByteBuffer data;
        int vertices;
        private float x;
        private float y;
        private float z;
        private float u;
        private float v;
        private int color = -1;
        private int light;
        private int overlay;
        private float nx;
        private float ny = 1.0F;
        private float nz;
        private boolean defaultColorSet;
        private int defaultColor = -1;

        Sink(TypeInfo info) {
            this.info = info;
            this.data = info == SKIP ? null : MemoryUtil.memAlloc(STRIDE * 1024);
        }

        void discardPartialVertex() {
            this.color = this.defaultColorSet ? this.defaultColor : -1;
        }

        /** Makes room for this many more vertices. */
        void reserve(int more) {
            long needed = (long) (this.vertices + more) * STRIDE;
            if (needed > this.data.capacity()) {
                int capacity = this.data.capacity();
                while (capacity < needed) {
                    capacity *= 2;
                }
                this.data = MemoryUtil.memRealloc(this.data, capacity);
            }
        }

        @Override
        public VertexConsumer vertex(double x, double y, double z) {
            this.x = (float) x;
            this.y = (float) y;
            this.z = (float) z;
            return this;
        }

        @Override
        public VertexConsumer color(int r, int g, int b, int a) {
            this.color = (r & 255) | (g & 255) << 8 | (b & 255) << 16 | (a & 255) << 24;
            return this;
        }

        @Override
        public VertexConsumer uv(float u, float v) {
            this.u = u;
            this.v = v;
            return this;
        }

        @Override
        public VertexConsumer overlayCoords(int u, int v) {
            // Minecraft's overlay texture: its upper rows are the hurt mob's red, the lower ones whiter from left to right
            this.overlay = v < 8 ? RED_OVERLAY : Mth.clamp(u, 0, 15);
            return this;
        }

        @Override
        public VertexConsumer uv2(int u, int v) {
            this.light = (u & 0xFFFF) | (v & 0xFFFF) << 16;
            return this;
        }

        @Override
        public VertexConsumer normal(float x, float y, float z) {
            this.nx = x;
            this.ny = y;
            this.nz = z;
            return this;
        }

        @Override
        public void endVertex() {
            if (this.data == null) {
                return;
            }
            this.reserve(1);
            long address = MemoryUtil.memAddress(this.data) + (long) this.vertices * STRIDE;
            MemoryUtil.memPutFloat(address, this.x);
            MemoryUtil.memPutFloat(address + 4, this.y);
            MemoryUtil.memPutFloat(address + 8, this.z);
            MemoryUtil.memPutInt(address + 12, this.color);
            MemoryUtil.memPutFloat(address + 16, this.u);
            MemoryUtil.memPutFloat(address + 20, this.v);
            int lightValue = this.info.kind == KIND_EMISSIVE ? (240 | 240 << 16) : this.light;
            MemoryUtil.memPutShort(address + 24, (short) (lightValue & 0xFFFF));
            MemoryUtil.memPutShort(address + 26, (short) (lightValue >>> 16));
            MemoryUtil.memPutByte(address + 28, normalByte(this.nx));
            MemoryUtil.memPutByte(address + 29, normalByte(this.ny));
            MemoryUtil.memPutByte(address + 30, normalByte(this.nz));
            MemoryUtil.memPutByte(address + 31, (byte) 0);
            MemoryUtil.memPutShort(address + 32, (short) EntityCapture.this.currentId);
            MemoryUtil.memPutShort(address + 34, (short) ((this.info.kind == KIND_EMISSIVE ? 1 : 0) | this.overlay << 8));
            this.vertices++;
            if (this.info.triangles && this.vertices % 4 == 3) {
                this.reserve(1);
                address = MemoryUtil.memAddress(this.data) + (long) this.vertices * STRIDE;
                MemoryUtil.memCopy(address - STRIDE, address, STRIDE);
                this.vertices++;
            }
            this.color = this.defaultColorSet ? this.defaultColor : -1;
            this.light = EntityCapture.this.currentLight;
            this.overlay = 0;
        }

        private static byte normalByte(float value) {
            return (byte) Math.round(Mth.clamp(value, -1.0F, 1.0F) * 127.0F);
        }

        @Override
        public void defaultColor(int r, int g, int b, int a) {
            this.defaultColorSet = true;
            this.defaultColor = (r & 255) | (g & 255) << 8 | (b & 255) << 16 | (a & 255) << 24;
            this.color = this.defaultColor;
        }

        @Override
        public void unsetDefaultColor() {
            this.defaultColorSet = false;
            this.defaultColor = -1;
        }
    }
}
