package com.rinkynooble.shaderscompanion.client.view;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.client.game.ClientCalls;
import com.rinkynooble.shaderscompanion.client.material.EntityMaterials;
import it.unimi.dsi.fastutil.objects.Object2IntFunction;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import net.irisshaders.iris.shaderpack.materialmap.NamespacedId;
import net.irisshaders.iris.shaderpack.materialmap.WorldRenderingSettings;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Collects the entities near the camera as surface geometry for the cube and the mirror view. Each entity is drawn through
 * Minecraft's own renderers ({@link EntityDraw}) into this capture, which keeps each render type's texture and stores the
 * vertices in the cube's entity layout instead of drawing them: the types entities are drawn with, and the blocks' (falling
 * blocks, what a piston moves, parts of modded machines). Render types without a texture or with another vertex layout (name
 * tags, leads, enchantment glint, shadows) are dropped, and so is the shell around a beacon's beam. Iris only wraps its own buffer sources and Sodium falls back to the
 * plain vertex calls for consumers it doesn't know, so neither changes this.
 * <p>
 * Entity LOD (config entityLod): each mob's and block entity's vertices are kept ({@link KeptVertices}), and far ones are
 * drawn again only every few collections ({@link #refreshInterval}, staggered); in between their kept vertices are copied in,
 * moved by how far they moved. Drawing through the renderers is most of the mod's processor time in crowded places; a copy
 * costs a few microseconds. Kept vertices also stand in for a mob the time budget leaves out.
 */
final class EntityCapture {
    static final int KIND_OPAQUE = 0;
    static final int KIND_TRANSLUCENT = 1;
    static final int KIND_EMISSIVE = 2;
    /** The data texture's id field for entities: this bit plus entity.properties id + 1 (0 = not listed). */
    static final int ENTITY_ID_BIT = 0x8000;
    /** Logs each render type the first time it is asked for, and whether it is kept (-Dshaderscompanion.logTypes=true). */
    private static final boolean LOG_TYPES = Boolean.getBoolean("shaderscompanion.logTypes");
    /** Failures of one entity or block entity type after which it is left out for as long as the world is loaded. */
    private static final int MAX_FAILURES = 3;
    /** Render types left out by a word of their name, unless the name says it is without ("entity_no_outline": a banner's patterns). */
    private static final String[] SKIPPED_NAMES = {"shadow", "crumbling", "outline", "lightning", "energy_swirl", "leash", "water_mask"};
    /** Entity LOD: one more collection between redraws for every this many blocks away, up to MAX_REFRESH_INTERVAL. */
    private static final double REFRESH_STEP_BLOCKS = 16.0;
    private static final int MAX_REFRESH_INTERVAL = 4;
    /** Kept vertices not used for this many collections are dropped. */
    private static final int KEEP_COLLECTIONS = 40;
    /**
     * Render types with vertex memory of their own, and render types in all, at most: past this, a collection frees them all
     * and starts over, so a mod that makes new render types as it draws doesn't grow the memory without end.
     */
    private static final int MAX_LAYERS = 1024;
    private static final int MAX_TYPES = 4096;

    /** A run of vertices sharing a texture and kind, at {@code firstVertex} in the uploaded buffer, and what they are for ({@link EntityVertices#ALL}). */
    record Batch(GameTexture texture, int kind, int firstVertex, int vertexCount, int use) {
    }

    /**
     * The sink of each render type asked for (by Minecraft's RenderType, which the shared code only compares); those left
     * out have one of their own too, that takes nothing: the game refuses to draw an enchanted item and its glint into the
     * same one.
     */
    private final Map<Object, EntitySink> sinks = new IdentityHashMap<>();
    /** The sinks of the types the views draw. */
    private final List<EntitySink> sinkList = new ArrayList<>();
    private final LayerOrder order = new LayerOrder();
    private final Map<Object, Integer> failures = new HashMap<>();
    private final List<Entity> candidates = new ArrayList<>();
    /** What was said of the candidates, when the caller chose them. */
    private final Map<Entity, Placed> places = new IdentityHashMap<>();
    /** The candidates that cast no lamp's shadow, as the game doesn't draw them this far away. */
    private final Set<Entity> shadowless = Collections.newSetFromMap(new IdentityHashMap<>());
    private final List<BlockEntity> blockCandidates = new ArrayList<>();
    private int currentId;
    private int currentLight;
    /** Entity LOD: each mob's and block entity's last drawn vertices, and the collections counted so far. */
    private final Map<Object, KeptVertices> kept = new IdentityHashMap<>();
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
        Entity entity = ClientCalls.entity(camera);
        if (mc.level == null || !EntityDraw.ready(mc) || entity == null || camera.isDetached() || !shows(entity)
                || this.gaveUp(entity.getType())) {
            return;
        }
        Vec3 origin = ClientCalls.position(camera);
        if (!this.visible(entity, origin, mirrorSeen)) {
            return;
        }
        this.candidates.clear();
        this.candidates.add(entity);
        // Never kept or reused: drawn fresh each frame
        this.lod = false;
        this.drawCandidates(mc, camera, partialTick, Long.MAX_VALUE);
        this.mirrorPlayerDrawn = this.entitiesDrawn > 0;
        this.entitiesDrawn = 0;
    }

    /**
     * Draws the entities within range that a view can see ({@code seen}, boxes relative to the camera) into the sinks,
     * nearest first, leaving out the local player in first person. Meant to run after the world is drawn, for the
     * next frame's views: renderers that keep animation state per frame (GeckoLib's share one clock per model) then
     * see the game's own draw first, as without this mod.
     *
     * @param beams what stands in the lamps' beams. It is collected from farther away than the views show it, but only while
     *              the game draws it itself: a small mob ends sooner than a large one, by the Entity Distance in the video
     *              settings, and its shadow must not stay on the wall without it
     */
    void collect(Minecraft mc, Camera camera, float partialTick, BoxTest seen, double maxDistance, BoxTest beams, int maxCount, long budgetNanos) {
        this.entitiesDrawn = 0;
        if (mc.level == null || maxCount <= 0 || !EntityDraw.ready(mc)) {
            return;
        }
        Vec3 origin = ClientCalls.position(camera);
        Entity cameraEntity = ClientCalls.entity(camera);
        double maxDistanceSq = maxDistance * maxDistance;
        double beamsDistance = Math.max(maxDistance, LampView.ENTITY_DISTANCE);
        this.candidates.clear();
        this.shadowless.clear();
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
            double distanceSq = x * x + y * y + z * z;
            // Known without a lamp too: a flash that comes next frame is drawn with what this one collects
            boolean casts = entity.shouldRender(origin.x, origin.y, origin.z);
            if (distanceSq <= maxDistanceSq && this.visible(entity, origin, seen)
                    || casts && beams != BoxTest.NONE && distanceSq <= beamsDistance * beamsDistance && this.visible(entity, origin, beams)) {
                this.candidates.add(entity);
                if (!casts) {
                    this.shadowless.add(entity);
                }
            }
        }
        if (this.candidates.isEmpty()) {
            return;
        }
        this.candidates.sort((a, b) -> Double.compare(a.distanceToSqr(origin), b.distanceToSqr(origin)));
        cut(this.candidates, maxCount, entity -> beams != BoxTest.NONE && !this.shadowless.contains(entity) && this.visible(entity, origin, beams));
        this.drawCandidates(mc, camera, partialTick, budgetNanos);
    }

    /**
     * Leaves the first ones, and those in a beam up to twice as many of them. The views' faces take turns, so who is among the
     * first changes from frame to frame: which ones in a beam are left must not depend on it, or their shadows would come and go.
     */
    static <T> void cut(List<T> nearestFirst, int most, Predicate<T> inBeam) {
        if (nearestFirst.size() > most) {
            List<T> rest = nearestFirst.subList(most, nearestFirst.size());
            long lit = nearestFirst.subList(0, most).stream().filter(inBeam).count();
            List<T> more = rest.stream().filter(inBeam).limit(2L * most - lit).toList();
            rest.clear();
            nearestFirst.addAll(more);
        }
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
            for (EquipmentSlot slot : EquipmentSlot.values()) {
                if (!stand.getItemBySlot(slot).isEmpty()) {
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
            AABB box = EntityDraw.cullingBox(entity).move(-origin.x, -origin.y, -origin.z).inflate(0.5);
            return seen.visible(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ);
        } catch (RuntimeException | LinkageError e) {
            this.countFailure(entity.getType(), String.valueOf(EntityType.getKey(entity.getType())), e);
            return false;
        }
    }

    /** An entity to draw, whether a level has it or not: in this light, and raised by this many blocks. */
    record Placed(Entity entity, int light, double raise) {
    }

    /** Draws these entities into the sinks, in their order; once the time budget is spent, only kept vertices are copied in. */
    void collect(Minecraft mc, Camera camera, float partialTick, List<Placed> placed, long budgetNanos) {
        this.entitiesDrawn = 0;
        if (mc.level == null || !EntityDraw.ready(mc)) {
            return;
        }
        this.candidates.clear();
        for (Placed one : placed) {
            if (!this.gaveUp(one.entity().getType())) {
                this.candidates.add(one.entity());
                this.places.put(one.entity(), one);
            }
        }
        try {
            this.drawCandidates(mc, camera, partialTick, budgetNanos);
        } finally {
            this.candidates.clear();
            this.places.clear();
        }
    }

    /**
     * Draws the candidates into the sinks, relative to the camera. Once the time budget is spent, only kept vertices are
     * copied in (entity LOD).
     */
    private void drawCandidates(Minecraft mc, Camera camera, float partialTick, long budgetNanos) {
        Object2IntFunction<NamespacedId> entityIds = WorldRenderingSettings.INSTANCE.getEntityIds();
        EntityRenderDispatcher dispatcher = mc.getEntityRenderDispatcher();
        Vec3 origin = ClientCalls.position(camera);
        long start = System.nanoTime();
        try (EntityDraw draw = EntityDraw.begin(mc, this, camera, partialTick)) {
            for (Entity entity : this.candidates) {
                Placed placed = this.places.get(entity);
                boolean casts = !this.shadowless.contains(entity);
                double x = Mth.lerp(partialTick, entity.xOld, entity.getX()) - origin.x;
                double y = Mth.lerp(partialTick, entity.yOld, entity.getY()) - origin.y + (placed == null ? 0.0 : placed.raise());
                double z = Mth.lerp(partialTick, entity.zOld, entity.getZ()) - origin.z;
                int[] before = casts ? null : this.vertexCounts();
                int left = this.reuseOrSkip(entity, x, y, z, System.nanoTime() - start < budgetNanos);
                if (left != DRAW) {
                    this.entitiesDrawn += left;
                    this.limitSince(before, EntityVertices.VIEWS);
                    continue;
                }
                this.currentId = ENTITY_ID_BIT | idOf(entityIds, entity);
                int[] marks = this.markSinks();
                try {
                    this.currentLight = placed != null ? placed.light() : dispatcher.getPackedLightCoords(entity, partialTick);
                    draw.entity(entity, partialTick, x, y, z, this.currentLight);
                    this.dropPartialQuads();
                    this.entitiesDrawn++;
                    this.keep(entity, marks, x, y, z);
                } catch (Throwable t) {
                    this.fail(marks, entity.getType(), String.valueOf(EntityType.getKey(entity.getType())), t);
                }
                this.limitSince(before, EntityVertices.VIEWS);
            }
        }
    }

    /**
     * Starts a collection: empties every sink, and drops kept vertices that went unused for a while. Entity LOD is used
     * when {@code lod} is set; kept vertices are dropped when it isn't or the world changed.
     */
    void begin(Object level, boolean lod) {
        this.lod = lod;
        if (this.sinkList.size() > MAX_LAYERS || this.sinks.size() > MAX_TYPES) {
            if (!this.overflowLogged) {
                this.overflowLogged = true;
                ShadersCompanion.LOGGER.warn("Shaders Companion: entities used {} render types ({} with vertices); their memory is freed and starts over"
                        + " (logged once)", this.sinks.size(), this.sinkList.size());
            }
            this.releaseSinks();
        }
        if (!lod || level != this.keptLevel) {
            this.kept.clear();
            this.keptLevel = level;
        }
        for (EntitySink sink : this.sinkList) {
            sink.drop();
            sink.out.empty();
        }
        EntityDraw.nextCollection();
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
        for (EntitySink sink : this.sinkList) {
            sink.out.free();
        }
        this.sinkList.clear();
        this.sinks.clear();
        this.kept.clear();
    }

    /** The render types with vertex memory of their own, and that memory in bytes (for the status line). */
    int sinkCount() {
        return this.sinkList.size();
    }

    long sinkBytes() {
        long bytes = 0L;
        for (EntitySink sink : this.sinkList) {
            bytes += sink.out.bytes();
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
        this.shadowless.clear();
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
        KeptVertices entry = this.lod ? this.kept.get(key) : null;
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
        KeptVertices entry = this.kept.computeIfAbsent(key, k -> new KeptVertices());
        entry.drawnAt = this.collection;
        entry.usedAt = this.collection;
        entry.x = x;
        entry.y = y;
        entry.z = z;
        entry.copyFrom(this.sinkList, marks);
    }

    /**
     * Draws the block entities (chests, signs, modded machines) of the built terrain within range that a view can see
     * ({@code seen}, boxes relative to the camera) or that stand in a lamp's beam, nearest first, until the count
     * ({@link #cut}) or the time budget runs out. What is drawn for its shadow alone has the budget once more, or costly ones
     * nearby would keep it from ever being drawn.
     *
     * @param maxDistance   how far away the views show them
     * @param beamsDistance how far away they cast lamps' shadows; past {@code maxDistance} they are drawn for those alone. The
     *                      game's own distance for each (64 blocks for most) holds as well: its dispatcher leaves out the others
     */
    void collectBlockEntities(Minecraft mc, Camera camera, float partialTick, BoxTest seen, BoxTest beams, SodiumTerrain terrain,
                              double maxDistance, double beamsDistance, int maxCount, long budgetNanos) {
        if (mc.level == null || maxCount <= 0 || !EntityDraw.ready(mc)) {
            return;
        }
        Vec3 origin = ClientCalls.position(camera);
        this.blockCandidates.clear();
        BoxTest either = seen.or(beams);
        double farthest = beams == BoxTest.NONE ? maxDistance : Math.max(maxDistance, beamsDistance);
        terrain.blockEntities(origin, either, farthest * farthest,
                blockEntities -> this.addBlockEntities(blockEntities, origin, seen, beams, maxDistance, beamsDistance));
        if (this.blockCandidates.isEmpty()) {
            return;
        }
        this.blockCandidates.sort((a, b) -> Double.compare(a.getBlockPos().distToCenterSqr(origin), b.getBlockPos().distToCenterSqr(origin)));
        cut(this.blockCandidates, maxCount, blockEntity -> visible(blockEntity, origin, beams));
        long start = System.nanoTime();
        boolean shadowsAlone = false;
        try (EntityDraw draw = EntityDraw.begin(mc, this, camera, partialTick)) {
            for (BlockEntity blockEntity : this.blockCandidates) {
                double x = blockEntity.getBlockPos().getX() - origin.x;
                double y = blockEntity.getBlockPos().getY() - origin.y;
                double z = blockEntity.getBlockPos().getZ() - origin.z;
                int use = blockEntityUse(middleDistanceSq(x, y, z), maxDistance, beamsDistance);
                if (use == EntityVertices.SHADOWS && !shadowsAlone) {
                    shadowsAlone = true;
                    start = System.nanoTime();
                }
                int[] before = use == EntityVertices.ALL ? null : this.vertexCounts();
                int left = this.reuseOrSkip(blockEntity, x, y, z, System.nanoTime() - start < budgetNanos);
                if (left != DRAW) {
                    this.blockEntitiesDrawn += left;
                    this.limitSince(before, use);
                    continue;
                }
                this.currentId = ENTITY_ID_BIT;
                this.currentLight = 0xF000F0;
                int[] marks = this.markSinks();
                try {
                    draw.blockEntity(blockEntity, partialTick, x, y, z);
                    this.dropPartialQuads();
                    this.blockEntitiesDrawn++;
                    this.keep(blockEntity, marks, x, y, z);
                } catch (Throwable t) {
                    this.fail(marks, blockEntity.getType(), "block entity " + BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(blockEntity.getType()), t);
                }
                this.limitSince(before, use);
            }
        }
    }

    /** What a block entity this far away is drawn for, within one of the two distances. */
    static int blockEntityUse(double distanceSq, double viewsDistance, double beamsDistance) {
        return distanceSq > viewsDistance * viewsDistance ? EntityVertices.SHADOWS : distanceSq > beamsDistance * beamsDistance ? EntityVertices.VIEWS : EntityVertices.ALL;
    }

    /** From the camera to the middle of a block, whose corner is at x, y, z relative to it. */
    private static double middleDistanceSq(double x, double y, double z) {
        return (x + 0.5) * (x + 0.5) + (y + 0.5) * (y + 0.5) + (z + 0.5) * (z + 0.5);
    }

    private void addBlockEntities(BlockEntity[] blockEntities, Vec3 origin, BoxTest seen, BoxTest beams, double maxDistance, double beamsDistance) {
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
            double distanceSq = middleDistanceSq(x, y, z);
            if (distanceSq <= maxDistance * maxDistance && visible(blockEntity, origin, seen)
                    || distanceSq <= beamsDistance * beamsDistance && visible(blockEntity, origin, beams)) {
                this.blockCandidates.add(blockEntity);
            }
        }
    }

    /** Whether a view can see the block entity, which may be larger than its block. */
    private static boolean visible(BlockEntity blockEntity, Vec3 origin, BoxTest seen) {
        double x = blockEntity.getBlockPos().getX() - origin.x;
        double y = blockEntity.getBlockPos().getY() - origin.y;
        double z = blockEntity.getBlockPos().getZ() - origin.z;
        return seen.visible(x - 1.0, y - 1.0, z - 1.0, x + 2.0, y + 2.0, z + 2.0);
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
            ShadersCompanion.LOGGER.warn("Shaders Companion: drawing {} into the cube or the far terrain failed{}", name,
                    failed == MAX_FAILURES ? "; leaving it out from now on" : "", t);
        }
    }

    /** Writes the vertex each sink was given last, where nothing else says that it is complete ({@link EntitySink#finish}). */
    private void finishVertices() {
        for (EntitySink sink : this.sinkList) {
            sink.finish();
        }
    }

    /** Another entity comes: the vertex counts of every sink, so its geometry can be told apart, and dropped if it fails. */
    private int[] markSinks() {
        this.finishVertices();
        this.order.nextEntity();
        return this.vertexCounts();
    }

    private int[] vertexCounts() {
        int[] counts = new int[this.sinkList.size()];
        for (int i = 0; i < counts.length; i++) {
            counts[i] = this.sinkList.get(i).out.count();
        }
        return counts;
    }

    /** What every sink got since these counts is for this alone (null: for all); sinks past them are new and count from 0. */
    private void limitSince(int[] counts, int use) {
        if (counts == null) {
            return;
        }
        for (int i = 0; i < this.sinkList.size(); i++) {
            this.sinkList.get(i).out.limitFrom(i < counts.length ? counts[i] : 0, use);
        }
    }

    /** An entity that left a quad unfinished would shift every quad after it. */
    private void dropPartialQuads() {
        this.finishVertices();
        for (EntitySink sink : this.sinkList) {
            sink.out.cutToQuads();
        }
    }

    private void rollBack(int[] marks) {
        for (int i = 0; i < this.sinkList.size(); i++) {
            EntitySink sink = this.sinkList.get(i);
            sink.drop();
            // Sinks created during the failed entity come after the marked ones and start empty.
            sink.out.cutTo(i < marks.length ? marks[i] : 0);
        }
    }

    /** Total vertices collected this frame. */
    int vertexCount() {
        int total = 0;
        for (EntitySink sink : this.sinkList) {
            total += sink.out.count();
        }
        return total;
    }

    /**
     * Copies the collected vertices to {@code target} (at least {@link #vertexCount()} * STRIDE bytes) and returns the
     * batches, opaque ones first, those of a kind in their {@link LayerOrder}.
     */
    List<Batch> write(ByteBuffer target) {
        this.sinkList.sort(Comparator.comparingLong(sink -> sink.out.place));
        List<Batch> batches = new ArrayList<>();
        int vertex = 0;
        for (int kind = 0; kind <= KIND_EMISSIVE; kind++) {
            for (EntitySink sink : this.sinkList) {
                EntityVertices out = sink.out;
                if (out.count() == 0 || out.kind != kind) {
                    continue;
                }
                out.writeTo(target, vertex);
                GameTexture texture = out.type.texture();
                int start = vertex;
                out.eachRun((first, count, use) -> batches.add(new Batch(texture, out.kind, start + first, count, use)));
                vertex += out.count();
            }
        }
        return batches;
    }

    /** Where a renderer's vertices for a render type (Minecraft's RenderType) go. */
    EntitySink sink(Object type) {
        EntitySink sink = this.sinks.get(type);
        if (sink == null) {
            DrawnType drawn = RenderTypeTextures.describe(type);
            boolean kept = drawn != null && !leftOut(drawn.name());
            if (LOG_TYPES) {
                ShadersCompanion.LOGGER.info("Shaders Companion: render type {} {}", type, kept ? "kept" : "left out");
            }
            sink = new EntitySink(kept ? new EntityVertices(drawn, kind(drawn.name())) : EntityVertices.nowhere(), this);
            this.sinks.put(type, sink);
            if (kept) {
                this.sinkList.add(sink);
            }
        }
        if (!sink.out.takesNothing()) {
            this.order.use(sink.out);
        }
        return sink;
    }

    /** The id and the light of what is being drawn, for the sinks. */
    int id() {
        return this.currentId;
    }

    int light() {
        return this.currentLight;
    }

    private static int idOf(Object2IntFunction<NamespacedId> entityIds, Entity entity) {
        if (entityIds == null) {
            return 0;
        }
        int id = entityIds.applyAsInt(EntityMaterials.irisId(entity.getType()));
        return id < 0 ? 0 : Math.min(id + 1, 0x3FFF);
    }

    /** Whether the views leave render types of this name out. */
    static boolean leftOut(String name) {
        for (String skipped : SKIPPED_NAMES) {
            int at = name.indexOf(skipped);
            if (at >= 0 && !name.startsWith("no_", at - 3)) {
                return true;
            }
        }
        return false;
    }

    /** Whether a render type of this name glows (spider eyes, a beacon's beam), shows what is behind it, or neither. */
    static int kind(String name) {
        return name.contains("eyes") || name.contains("emissive") || name.equals(DrawnType.BEAM) ? KIND_EMISSIVE
                : name.contains("translucent") ? KIND_TRANSLUCENT : KIND_OPAQUE;
    }
}
