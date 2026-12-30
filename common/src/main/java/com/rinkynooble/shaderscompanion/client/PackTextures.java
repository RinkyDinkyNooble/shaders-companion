package com.rinkynooble.shaderscompanion.client;

import com.rinkynooble.shaderscompanion.client.cloud.Clouds;
import com.rinkynooble.shaderscompanion.client.far.FarTextures;
import com.rinkynooble.shaderscompanion.client.fog.Fog;
import com.rinkynooble.shaderscompanion.client.heat.Heat;
import com.rinkynooble.shaderscompanion.client.lattice.Lattice;
import com.rinkynooble.shaderscompanion.client.liquid.Fluids;
import com.rinkynooble.shaderscompanion.client.material.Materials;
import com.rinkynooble.shaderscompanion.client.pack.TextureDemand;
import com.rinkynooble.shaderscompanion.client.pack.TextureNames;
import com.rinkynooble.shaderscompanion.client.view.CubeTextures;
import com.rinkynooble.shaderscompanion.client.view.LampView;
import com.rinkynooble.shaderscompanion.client.world.RainCover;
import java.util.HashMap;
import java.util.Map;
import java.util.function.IntSupplier;

/**
 * The mod's textures by the names shader packs bind them under, {@code customTexture.<sampler> = shaderscompanion:<name>}
 * in shaders.properties (API.md): every feature's, which it names and makes itself. {@code CustomTextureMixin} hands them
 * to Iris as it builds a pipeline; Iris then asks each for its GL name on every bind, which counts as demand
 * ({@link TextureDemand}). Render thread only.
 */
public final class PackTextures {
    private static final Map<String, IntSupplier> flat = new HashMap<>();
    private static final Map<String, IntSupplier> volumes = new HashMap<>();

    private PackTextures() {
    }

    /** Asked for the first time, the features name their textures (no GL work): a pipeline can be built before the client's setup. */
    private static void name() {
        if (!flat.isEmpty()) {
            return;
        }
        TextureNames names = new TextureNames() {
            @Override
            public void flat(String name, IntSupplier texture) {
                flat.put(name, texture);
            }

            @Override
            public void volume(String name, IntSupplier texture) {
                volumes.put(name, texture);
            }
        };
        CubeTextures.name(names);
        RainCover.name(names);
        Materials.name(names);
        Fluids.name(names);
        Lattice.name(names);
        FarTextures.name(names);
        Clouds.name(names);
        Fog.name(names);
        Heat.name(names);
        LampView.name(names);
    }

    /** A 2D texture by its name, or null for a name the mod doesn't have. */
    public static IntSupplier flat(String name) {
        name();
        return flat.get(name);
    }

    /** A 3D texture by its name, or null. */
    public static IntSupplier volume(String name) {
        name();
        return volumes.get(name);
    }

    /** Makes them all, most 1 x 1 until their feature has something in them (render thread, once the game has started). */
    static void allocate() {
        CubeTextures.allocate();
        RainCover.allocate();
        Materials.allocate();
        Fluids.allocate();
        Lattice.allocate();
        FarTextures.allocate();
        Clouds.allocate();
        Fog.allocate();
        Heat.allocate();
        LampView.allocate();
    }
}
