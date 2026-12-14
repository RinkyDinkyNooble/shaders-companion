package com.rinkynooble.shaderscompanion.client.view;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.mixin.CompositeStateAccessor;
import com.rinkynooble.shaderscompanion.mixin.CompositeTypeAccessor;
import com.rinkynooble.shaderscompanion.mixin.RenderStateShardAccessor;
import com.rinkynooble.shaderscompanion.mixin.TextureShardInvoker;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

/**
 * What the views keep of a render type ({@link DrawnType}), from Minecraft's private render state through accessor mixins.
 */
final class RenderTypeTextures {
    /** Why no render type can be read, or null; found out once, with a type that has all of it. */
    private static final @Nullable String PROBLEM = check();

    private RenderTypeTextures() {
    }

    private static @Nullable String check() {
        Object type = RenderType.solid();
        Object state = type instanceof CompositeTypeAccessor composite ? composite.shaderscompanion$state() : null;
        Object texture = state instanceof CompositeStateAccessor accessor ? accessor.shaderscompanion$textureState() : null;
        if (type instanceof RenderStateShardAccessor && texture instanceof TextureShardInvoker) {
            return null;
        }
        String missing = !(type instanceof CompositeTypeAccessor) ? "CompositeTypeAccessor" : !(state instanceof CompositeStateAccessor) ? "CompositeStateAccessor"
                : !(type instanceof RenderStateShardAccessor) ? "RenderStateShardAccessor" : "TextureShardInvoker";
        ShadersCompanion.LOGGER.error("Shaders Companion: Minecraft's render types can't be read, because the patch {} isn't in: reflections show no mobs, items or chests", missing);
        return "none drawn, the patch " + missing + " isn't in";
    }

    /** Why no render type can be read, for the status line; null when they can. */
    static @Nullable String problem() {
        return PROBLEM;
    }

    /**
     * What the views keep of one of Minecraft's render types; null for one they can't use: drawn with another vertex layout
     * than the entities' or the blocks' (which has every field the views keep, as the entities' does), without a texture, the
     * enchantment glint drawn again over a model, or a beam's shell.
     */
    static @Nullable DrawnType describe(Object renderType) {
        if (PROBLEM != null || !(renderType instanceof CompositeTypeAccessor composite)) {
            return null;
        }
        try {
            RenderType type = (RenderType) renderType;
            boolean triangles = type.mode() == VertexFormat.Mode.TRIANGLES;
            if (type.format() != DefaultVertexFormat.NEW_ENTITY && type.format() != DefaultVertexFormat.BLOCK || !triangles && type.mode() != VertexFormat.Mode.QUADS) {
                return null;
            }
            String name = ((RenderStateShardAccessor) type).shaderscompanion$name();
            Object state = composite.shaderscompanion$state();
            ResourceLocation texture = ((TextureShardInvoker) ((CompositeStateAccessor) state).shaderscompanion$textureState()).shaderscompanion$texture().orElse(null);
            return texture == null || name.contains("glint") || isBeamShell(name, type, texture) ? null : new DrawnType(name, new GameTexture(texture),
                    triangles, type.format() != DefaultVertexFormat.BLOCK);
        } catch (RuntimeException | LinkageError e) {
            // A mod's own render type or shard that can't answer
            return null;
        }
    }

    /**
     * The faint shell around a beacon's beam, whose type has the beam's name: the views keep one surface a texel, so the
     * shell would hide the beam in it.
     */
    static boolean isBeamShell(String name, RenderType type, ResourceLocation texture) {
        return name.equals(DrawnType.BEAM) && type == RenderType.beaconBeam(texture, true);
    }
}
