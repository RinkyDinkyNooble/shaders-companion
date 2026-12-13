package com.rinkynooble.shaderscompanion.client;

import java.util.function.IntSupplier;

/** Where a feature names its textures for shader packs ({@link PackTextures}): each answers its GL name on every bind. */
public interface TextureNames {
    void flat(String name, IntSupplier texture);

    /** A 3D texture. */
    void volume(String name, IntSupplier texture);
}
