package com.rinkynooble.shaderscompanion.client;

import java.util.HashMap;
import java.util.Map;
import java.util.function.IntSupplier;

/**
 * The mod's textures by the names shader packs bind them under, {@code customTexture.<sampler> = shaderscompanion:<name>}
 * in shaders.properties. {@code CustomTextureMixin} hands them to Iris as it builds a pipeline; Iris then asks each for its
 * GL name on every bind, and the texture counts that as demand ({@link TextureDemand}). Render thread only.
 */
public final class PackTextures {
    private static final Map<String, IntSupplier> flat = new HashMap<>();
    private static boolean published;

    private PackTextures() {
    }

    /** Makes a 2D texture bindable under this name. */
    static void publish(String name, IntSupplier texture) {
        flat.put(name, texture);
    }

    /** A 2D texture by its name, or null for a name the mod doesn't have. A pipeline can be built before the client's setup. */
    public static IntSupplier flat(String name) {
        if (!published) {
            published = true;
            CubeTextures.publish();
            FarTextures.publish();
            Clouds.publish();
            Fog.publish();
        }
        return flat.get(name);
    }

    /** A 3D texture by its name, or null. */
    public static IntSupplier volume(String name) {
        IntSupplier texture = Lattice.textureForPack(name);
        if (texture == null) {
            texture = Clouds.textureForPack(name);
        }
        return texture != null ? texture : Fog.textureForPack(name);
    }
}
