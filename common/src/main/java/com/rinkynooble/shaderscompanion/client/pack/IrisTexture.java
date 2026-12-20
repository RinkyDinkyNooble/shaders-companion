package com.rinkynooble.shaderscompanion.client.pack;

import java.util.function.IntSupplier;
import net.irisshaders.iris.gl.sampler.GlSampler;
import net.irisshaders.iris.gl.texture.TextureAccess;
import net.irisshaders.iris.gl.texture.TextureType;

/**
 * One of the mod's textures as a shader pack's custom texture: read with the filter, the edges and the comparison it was made
 * with. (Iris's own TextureWrapper has every texture read unfiltered and repeating since Iris 1.10.)
 */
public final class IrisTexture implements TextureAccess {
    private final TextureType type;
    private final IntSupplier id;

    /** @param id its GL name, asked for on every bind */
    public IrisTexture(TextureType type, IntSupplier id) {
        this.type = type;
        this.id = id;
    }

    @Override
    public TextureType getType() {
        return this.type;
    }

    @Override
    public IntSupplier getTextureId() {
        return this.id;
    }

    /** The sampler object bound over the texture's own settings: none. In TextureAccess only since Iris 1.10. */
    public GlSampler getSampling() {
        return null;
    }
}
