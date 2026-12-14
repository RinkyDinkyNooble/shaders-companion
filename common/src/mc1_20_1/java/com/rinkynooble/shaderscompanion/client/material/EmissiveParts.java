package com.rinkynooble.shaderscompanion.client.material;

import com.mojang.blaze3d.platform.NativeImage;
import com.rinkynooble.shaderscompanion.ShadersCompanion;
import it.unimi.dsi.fastutil.objects.Reference2BooleanOpenHashMap;
import java.io.IOException;
import java.io.InputStream;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import me.jellysquid.mods.sodium.client.render.immediate.model.ModelCuboid;
import me.jellysquid.mods.sodium.client.render.immediate.model.ModelPartData;
import net.irisshaders.iris.shadows.ShadowRenderingState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.util.Mth;

/**
 * Which model parts have a glowing overlay of Entity Texture Features (ETF) to show (see FleroviumEntityMixin): those whose
 * own area of the emissive texture ({@code _e.png}) has a pixel that isn't clear, a zombie's head for its eyes but not its
 * arms and legs. Nothing glows in the shadow pass. Render thread only.
 */
public final class EmissiveParts {
    /** ETF's interface on the vertex consumers it knows the texture of; null when ETF isn't as expected (then nothing glows). */
    private static final Class<?> CONSUMER = find("traben.entity_texture_features.utils.ETFVertexConsumer");
    private static final Class<?> TEXTURE = find("traben.entity_texture_features.features.texture_handlers.ETFTexture");
    private static final MethodHandle TEXTURE_OF = handle(CONSUMER, "etf$getETFTexture", TEXTURE, Object.class);
    private static final MethodHandle IS_EMISSIVE = handle(TEXTURE, "isEmissive", boolean.class, boolean.class);
    private static final MethodHandle DOES_BLINK = handle(TEXTURE, "doesBlink", boolean.class, boolean.class);
    private static final MethodHandle EMISSIVE_ID = handle(TEXTURE, "getEmissiveIdentifierOfCurrentState", ResourceLocation.class, ResourceLocation.class);
    private static boolean usable = TEXTURE_OF != null && IS_EMISSIVE != null && DOES_BLINK != null && EMISSIVE_ID != null;

    /** What each of ETF's textures has been found to show, until ETF drops the texture (it makes new ones at a resource reload). */
    private static final Map<Object, Glow> GLOWS = new WeakHashMap<>();

    private EmissiveParts() {
    }

    /** An emissive texture's pixels that aren't clear, and the parts already looked up in them. */
    private static final class Glow {
        private final int width;
        private final int height;
        /** Row by row; null when every part counts as glowing (a texture that blinks has several, or it couldn't be read). */
        private final boolean[] shown;
        private final Reference2BooleanOpenHashMap<ModelPart> parts = new Reference2BooleanOpenHashMap<>();

        private Glow(int width, int height, boolean[] shown) {
            this.width = width;
            this.height = height;
            this.shown = shown;
        }

        private boolean on(ModelPart part) {
            if (this.shown == null) {
                return true;
            }
            if (this.parts.containsKey(part)) {
                return this.parts.getBoolean(part);
            }
            boolean glows = this.search(part);
            this.parts.put(part, glows);
            return glows;
        }

        /** The part's and its children's boxes, each by the rectangle its faces take up in the texture. */
        private boolean search(ModelPart part) {
            ModelPartData data = ModelPartData.from(part);
            for (ModelCuboid box : data.getCuboids()) {
                if (box.u0 < 0.0F || box.v0 < 0.0F || box.u5 > 1.0F || box.v2 > 1.0F) {
                    return true;
                }
                int x1 = Mth.ceil(box.u5 * this.width - 0.001F);
                int y1 = Mth.ceil(box.v2 * this.height - 0.001F);
                for (int y = Mth.floor(box.v0 * this.height + 0.001F); y < y1; y++) {
                    for (int x = Mth.floor(box.u0 * this.width + 0.001F); x < x1; x++) {
                        if (this.shown[y * this.width + x]) {
                            return true;
                        }
                    }
                }
            }
            for (ModelPart child : data.getChildren()) {
                if (this.search(child)) {
                    return true;
                }
            }
            return false;
        }
    }

    /** Whether ETF has a glowing overlay to draw over this part, with the texture these vertices are drawn with. */
    public static boolean glows(Object writer, ModelPart part) {
        if (!usable || !CONSUMER.isInstance(writer)) {
            return false;
        }
        try {
            Object texture = (Object) TEXTURE_OF.invokeExact(writer);
            if (texture == null || !(boolean) IS_EMISSIVE.invokeExact(texture) || ShadowRenderingState.areShadowsCurrentlyBeingRendered()) {
                return false;
            }
            Glow glow = GLOWS.get(texture);
            if (glow == null) {
                glow = read((boolean) DOES_BLINK.invokeExact(texture) ? null : (ResourceLocation) EMISSIVE_ID.invokeExact(texture));
                GLOWS.put(texture, glow);
            }
            return glow.on(part);
        } catch (Throwable e) {
            usable = false;
            ShadersCompanion.LOGGER.warn("Shaders Companion: reading Entity Texture Features' textures failed; its emissive textures stay off with Flerovium", e);
            return false;
        }
    }

    private static Glow read(ResourceLocation id) {
        Optional<Resource> resource = id == null ? Optional.empty() : Minecraft.getInstance().getResourceManager().getResource(id);
        if (resource.isPresent()) {
            try (InputStream in = resource.get().open(); NativeImage image = NativeImage.read(in)) {
                int width = image.getWidth();
                boolean[] shown = new boolean[width * image.getHeight()];
                for (int i = 0; i < shown.length; i++) {
                    shown[i] = image.getPixelRGBA(i % width, i / width) >>> 24 != 0;
                }
                return new Glow(width, image.getHeight(), shown);
            } catch (IOException e) {
                ShadersCompanion.LOGGER.warn("Shaders Companion: couldn't read {} ({}); every part of a mob with it is drawn with its glow", id, e.toString());
            }
        }
        return new Glow(0, 0, null);
    }

    private static Class<?> find(String name) {
        try {
            return Class.forName(name);
        } catch (ClassNotFoundException | LinkageError e) {
            ShadersCompanion.LOGGER.warn("Shaders Companion: Entity Texture Features has no {} ({}); its emissive textures stay off with Flerovium",
                    name.substring(name.lastIndexOf('.') + 1), e.toString());
            return null;
        }
    }

    /** A public getter of {@code owner} as a handle from Object to {@code as}; null when it isn't there. */
    private static MethodHandle handle(Class<?> owner, String name, Class<?> result, Class<?> as) {
        if (owner == null || result == null) {
            return null;
        }
        try {
            return MethodHandles.publicLookup().findVirtual(owner, name, MethodType.methodType(result)).asType(MethodType.methodType(as, Object.class));
        } catch (ReflectiveOperationException | LinkageError e) {
            ShadersCompanion.LOGGER.warn("Shaders Companion: Entity Texture Features' {} isn't as expected ({}); its emissive textures stay off with Flerovium",
                    owner.getSimpleName(), e.toString());
            return null;
        }
    }
}
