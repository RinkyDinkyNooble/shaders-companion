package com.rinkynooble.shaderscompanion.client;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.mixin.RenderSetupAccessor;
import com.rinkynooble.shaderscompanion.mixin.RenderTypeAccessor;
import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.util.Map;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.resources.Identifier;

/**
 * A render type's name and texture. Since 1.21.11 a render type is one class holding a name and a render setup, and the
 * setup holds its textures by sampler name; the name and the setup's texture map are read through accessor mixins (the
 * names are Mojang's on NeoForge and Fabric's intermediary ones on Fabric, which Loom's refmap maps). Each texture is a
 * package-private record of its location and its sampler; its location is read through the record component whose type
 * is a resource location, found by its shape rather than its name. The texture the views use is the one the shader
 * samples as its main texture (Sampler0), as the 1.20.1 build read the texture shard's.
 */
final class RenderTypeTextures {
    private static final String MAIN_SAMPLER = "Sampler0";
    private static Method location;
    private static boolean failed;
    private static java.lang.reflect.Field wrappedField;
    private static boolean unwrapFailed;

    private RenderTypeTextures() {
    }

    /** Whether render types can be read here. */
    static boolean available() {
        return !failed;
    }

    /**
     * The render type a block entity really draws with: Iris 1.10 wraps the render types block entities submit in one
     * of its own (OuterWrappedRenderType, a new one each time, with an empty setup), which holds the real one; null-safe.
     */
    static RenderType unwrap(RenderType type) {
        while (type instanceof net.irisshaders.iris.layer.OuterWrappedRenderType && !unwrapFailed) {
            try {
                if (wrappedField == null) {
                    wrappedField = net.irisshaders.iris.layer.OuterWrappedRenderType.class.getDeclaredField("wrapped");
                    wrappedField.setAccessible(true);
                }
                type = (RenderType) wrappedField.get(type);
            } catch (ReflectiveOperationException | RuntimeException e) {
                unwrapFailed = true;
                ShadersCompanion.LOGGER.warn("Shaders Companion: Iris's wrapped render types can't be read ({}); block entities won't be drawn", e.toString());
            }
        }
        return type;
    }

    /** A render type's name ("entity_cutout_no_cull" ...). */
    static String name(RenderType type) {
        return ((RenderTypeAccessor) (Object) type).shaderscompanion$name();
    }

    /** A render type's main texture, or null when it has none. */
    static Identifier texture(RenderType type) throws ReflectiveOperationException {
        Map<String, ?> textures = ((RenderSetupAccessor) (Object) ((RenderTypeAccessor) (Object) type).shaderscompanion$state()).shaderscompanion$textures();
        Object binding = textures == null ? null : textures.get(MAIN_SAMPLER);
        if (binding == null) {
            return null;
        }
        Method accessor = location(binding.getClass());
        Object value = accessor == null ? null : accessor.invoke(binding);
        return value instanceof Identifier id ? id : null;
    }

    /** The texture record's location accessor (found once). */
    private static Method location(Class<?> record) {
        if (location == null && !failed) {
            if (record.isRecord()) {
                for (RecordComponent component : record.getRecordComponents()) {
                    if (component.getType() == Identifier.class) {
                        location = component.getAccessor();
                        location.setAccessible(true);
                    }
                }
            }
            if (location == null) {
                failed = true;
                ShadersCompanion.LOGGER.warn("Shaders Companion: render type textures can't be read ({} has no location); entities won't be drawn", record.getName());
            }
        }
        return location;
    }
}
