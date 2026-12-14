package com.rinkynooble.shaderscompanion.client.view;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.mixin.RenderSetupAccessor;
import com.rinkynooble.shaderscompanion.mixin.RenderTypeAccessor;
import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.util.Map;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.Nullable;

/**
 * What the views keep of a render type ({@link DrawnType}). Since 1.21.11 a render type is one class holding a name and a
 * render setup, and the setup holds its textures by sampler name; the name and the setup's texture map are read through
 * accessor mixins (the names are Mojang's on NeoForge and Fabric's intermediary ones on Fabric, which Loom's refmap maps).
 * Each texture is a package-private record of its location and its sampler; its location is read through the record
 * component whose type is a resource location, found by its shape rather than its name. The texture the views use is the
 * one the shader samples as its main texture (Sampler0).
 */
final class RenderTypeTextures {
    private static final String MAIN_SAMPLER = "Sampler0";
    private static Method location;
    private static boolean failed;
    private static java.lang.reflect.Field wrappedField;
    private static boolean unwrapFailed;

    private RenderTypeTextures() {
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

    /** Why no render type can be read, for the status line; null when they can, as far as they were looked at. */
    static @Nullable String problem() {
        return failed ? "none drawn, Minecraft's render types can't be read (see the log)" : null;
    }

    /**
     * What the views keep of one of Minecraft's render types; null for one they can't use: drawn with another vertex layout
     * than the entities' or the blocks' (which has every field the views keep, as the entities' does), without a texture, the
     * enchantment glint drawn again over a model in a type of its own, or a beam's shell. (Since 26.3 a model with glint draws
     * in one type whose main texture is the model's: that is the model, and is kept.)
     */
    static @Nullable DrawnType describe(Object renderType) {
        if (failed || !(renderType instanceof RenderType type) || !EntityDraw.entityLayout(type)) {
            return null;
        }
        try {
            String name = ((RenderTypeAccessor) (Object) type).shaderscompanion$name();
            Identifier texture = texture(type);
            return texture == null || name.contains("glint") && texture.getPath().contains("enchanted_glint") || isBeamShell(name, type, texture) ? null
                    : new DrawnType(name, new GameTexture(texture), EntityDraw.triangles(type), type.format() != DefaultVertexFormat.BLOCK);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            // A mod's own render type that can't answer
            return null;
        }
    }

    /**
     * The faint shell around a beacon's beam, whose type has the beam's name: the views keep one surface a texel, so the
     * shell would hide the beam in it.
     */
    private static boolean isBeamShell(String name, RenderType type, Identifier texture) {
        return name.equals(DrawnType.BEAM) && type == RenderTypes.beaconBeam(texture, true);
    }

    /** A render type's main texture, or null when it has none. */
    private static @Nullable Identifier texture(RenderType type) throws ReflectiveOperationException {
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
