package com.rinkynooble.shaderscompanion.client;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.rinkynooble.shaderscompanion.ShadersCompanion;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Optional;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

/**
 * What the views keep of a render type ({@link DrawnType}), read from Minecraft's private render state by reflection. The
 * fields are found by their shape, not their names, so the same code reads them under Mojang's names, Forge's SRG and
 * Fabric's intermediary ones: the composite type's one field holding its state (a class nested in RenderType), the state's
 * one shard field whose class has a method taking nothing and returning an Optional (the texture shard's cutout texture),
 * and a shard's one String field (its name).
 */
final class RenderTypeTextures {
    private static final Class<?> COMPOSITE;
    private static final Field STATE;
    private static final Field TEXTURE_STATE;
    private static final Method CUTOUT_TEXTURE;
    private static final Field NAME;

    static {
        Class<?> composite = null;
        Field state = null;
        Field textureState = null;
        Method cutoutTexture = null;
        Field name = null;
        try {
            composite = RenderType.entityCutoutNoCull(MissingTextureAtlasSprite.getLocation()).getClass();
            for (Field field : composite.getDeclaredFields()) {
                if (!Modifier.isStatic(field.getModifiers()) && field.getType().getDeclaringClass() == RenderType.class) {
                    state = field;
                }
            }
            if (state != null) {
                for (Field field : state.getType().getDeclaredFields()) {
                    if (Modifier.isStatic(field.getModifiers()) || !RenderStateShard.class.isAssignableFrom(field.getType())) {
                        continue;
                    }
                    for (Method method : field.getType().getDeclaredMethods()) {
                        if (!Modifier.isStatic(method.getModifiers()) && method.getParameterCount() == 0 && method.getReturnType() == Optional.class) {
                            textureState = field;
                            cutoutTexture = method;
                        }
                    }
                }
            }
            for (Field field : RenderStateShard.class.getDeclaredFields()) {
                if (!Modifier.isStatic(field.getModifiers()) && field.getType() == String.class) {
                    name = field;
                }
            }
            for (java.lang.reflect.AccessibleObject member : new java.lang.reflect.AccessibleObject[]{state, textureState, cutoutTexture, name}) {
                if (member != null) {
                    member.setAccessible(true);
                }
            }
        } catch (RuntimeException e) {
            ShadersCompanion.LOGGER.warn("Shaders Companion: render types can't be read ({}); entities won't be drawn", e.toString());
        }
        if (composite != null && (state == null || textureState == null || cutoutTexture == null || name == null)) {
            ShadersCompanion.LOGGER.warn("Shaders Companion: render types can't be read (state {}, texture {}, name {}); entities won't be drawn",
                    state != null, textureState != null && cutoutTexture != null, name != null);
        }
        COMPOSITE = composite;
        STATE = state;
        TEXTURE_STATE = textureState;
        CUTOUT_TEXTURE = cutoutTexture;
        NAME = name;
    }

    private RenderTypeTextures() {
    }

    /**
     * What the views keep of one of Minecraft's render types; null for one they can't use: drawn with another vertex layout
     * than the entities' or the blocks' (which has every field the views keep, as the entities' does), without a texture, or
     * the enchantment glint drawn again over a model.
     */
    static @Nullable DrawnType describe(Object renderType) {
        if (TEXTURE_STATE == null || NAME == null || !COMPOSITE.isInstance(renderType)) {
            return null;
        }
        RenderType type = (RenderType) renderType;
        boolean triangles = type.mode() == VertexFormat.Mode.TRIANGLES;
        if (type.format() != DefaultVertexFormat.NEW_ENTITY && type.format() != DefaultVertexFormat.BLOCK || !triangles && type.mode() != VertexFormat.Mode.QUADS) {
            return null;
        }
        try {
            String name = String.valueOf(NAME.get(type));
            Object textureState = TEXTURE_STATE.get(STATE.get(type));
            Object texture = textureState == null ? null : CUTOUT_TEXTURE.invoke(textureState);
            return !name.contains("glint") && texture instanceof Optional<?> optional && optional.orElse(null) instanceof ResourceLocation location
                    ? new DrawnType(name, new GameTexture(location), triangles) : null;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }
}
