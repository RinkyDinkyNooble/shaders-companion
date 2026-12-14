package com.rinkynooble.shaderscompanion.client.material;

import it.unimi.dsi.fastutil.objects.Object2IntFunction;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2IntMap;
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.irisshaders.iris.shaderpack.materialmap.NamespacedId;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;

/**
 * Material classes for entities. Iris draws each entity with the id the shader pack's entity.properties lists for its
 * type ({@code entityId}); entity types with a class get {@code 16384 | class} here, as items do ({@link ItemMaterials}).
 * Sources, in order: the jar's entity table (minecarts), the user's rules ({@link MaterialRules}), then inference the
 * first time an entity of a type is drawn (an entity type doesn't name its class before that): vehicles (an entity class
 * or superclass named ...Vehicle..., Superb Warfare's) take the paint class. Armour, held items and dropped items carry
 * their item's class already ({@code currentRenderedItemId}).
 */
public final class EntityMaterials {
    private static final String TABLE = "/assets/shaderscompanion/materials/entities.json";
    private static final int PAINT = Materials.classNumber("paint");

    /** Classes by entity id. Main thread: built with the blocks' classes, grown as entities are first drawn. */
    private static final Object2IntOpenHashMap<NamespacedId> classes = new Object2IntOpenHashMap<>();
    /** Entity types whose class is settled (from a table or rule, or inferred from a drawn entity). */
    private static final Set<EntityType<?>> settled = Collections.newSetFromMap(new IdentityHashMap<>());
    /** {@link #irisId}, made once per type: every entity the views draw is looked up. */
    private static final Map<EntityType<?>, NamespacedId> irisIds = new IdentityHashMap<>();
    private static boolean active;
    private static int fromTables;
    private static int inferred;
    private static int overrides;
    static String status = "";

    private EntityMaterials() {
    }

    /** Entities get no classes. */
    static void clear() {
        active = false;
        classes.clear();
        settled.clear();
        status = "";
    }

    /**
     * Iris is setting a pipeline's entity id map: returns it with the entity classes in, as they are when an entity is
     * looked up (there are none while the pipeline's pack doesn't read the material table).
     */
    public static Object2IntFunction<NamespacedId> wrap(Object2IntFunction<NamespacedId> packIds) {
        return packIds == null ? null : Materials.withClasses(packIds, classes);
    }

    /** The tables' and the user's classes (after the blocks'). */
    static void build(List<String> problems, List<MaterialRules.Rule> user, boolean tagsThere) {
        Reference2IntOpenHashMap<EntityType<?>> fixed = new Reference2IntOpenHashMap<>();
        MaterialRules.apply(MaterialRules.resource(TABLE, MaterialRules.Kind.ENTITY, "the entity table", problems), MaterialRules.Kind.ENTITY,
                BuiltInRegistries.ENTITY_TYPE, fixed, type -> null, tagsThere, problems);
        overrides = MaterialRules.apply(user, MaterialRules.Kind.ENTITY, BuiltInRegistries.ENTITY_TYPE, fixed, type -> null, tagsThere, problems);
        classes.clear();
        settled.clear();
        classes.defaultReturnValue(0);
        fromTables = 0;
        inferred = 0;
        for (Reference2IntMap.Entry<EntityType<?>> entry : fixed.reference2IntEntrySet()) {
            settled.add(entry.getKey());
            InferredMaterials.remove(MaterialRules.Kind.ENTITY, id(entry.getKey()));
            if (entry.getIntValue() > 0) {
                classes.put(irisId(entry.getKey()), entry.getIntValue());
                fromTables++;
            }
        }
        active = true;
        status = entityStatus();
    }

    /** An entity about to be drawn (main thread): the first of its type settles the type's class. */
    public static void drawing(Entity entity) {
        if (!active) {
            return;
        }
        EntityType<?> type = entity.getType();
        if (!settled.add(type)) {
            return;
        }
        int material = infer(entity);
        if (material > 0) {
            classes.put(irisId(type), material);
            inferred++;
            status = entityStatus();
            InferredMaterials.add(MaterialRules.Kind.ENTITY, id(type), material);
        }
    }

    /** An entity's class from its own class: vehicles are painted. */
    static int infer(Entity entity) {
        for (Class<?> c = entity.getClass(); c != null && c != Entity.class; c = c.getSuperclass()) {
            if (c.getSimpleName().contains("Vehicle")) {
                return PAINT;
            }
        }
        return 0;
    }

    private static String id(EntityType<?> type) {
        return BuiltInRegistries.ENTITY_TYPE.getKey(type).toString();
    }

    /** What Iris's entity id map is looked up by. */
    public static NamespacedId irisId(EntityType<?> type) {
        return irisIds.computeIfAbsent(type, t -> new NamespacedId(id(t)));
    }

    private static String entityStatus() {
        return String.format("%d entity types given a class: %d from the entity table and rules%s, %d inferred as they were drawn",
                fromTables + inferred, fromTables, overrides > 0 ? " (" + overrides + " overrides)" : "", inferred);
    }
}
