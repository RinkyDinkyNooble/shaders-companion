package com.rinkynooble.shaderscompanion.platform;

import java.util.List;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.world.level.material.Fluid;
import org.jetbrains.annotations.Nullable;

/**
 * A liquid as the mod loader describes it, with what Minecraft's own fluids don't say (Forge's and NeoForge's fluid types):
 * its still and flowing fluids together. The loader's {@link ClientPlatform} lists them. Any of it may ask a mod's code,
 * which may throw.
 */
public interface Liquid {
    /** Its id, such as "minecraft:water". */
    String id();

    /** Its fluids, the still and the flowing ones. */
    List<Fluid> fluids();

    /** How thick it is; water is 1. */
    float viscosity();

    /** How heavy it is; water is 1, and one below 0 is a gas that rises. */
    float density();

    /** Its temperature in kelvin. */
    float temperature();

    /** How much light it gives, 0 to 1. */
    float light();

    /** The texture of its still surface. */
    TextureAtlasSprite texture();

    /** What that texture is multiplied by, 0xAARRGGBB. */
    int tint();

    /** The fog colour the camera gets while inside it (red, green and blue from 0 to 1, as on the screen); null when it sets none. */
    float @Nullable [] fogColour(Camera camera);

    /** How far the camera sees while inside it, in blocks; 0 when it doesn't say. */
    float sight(Camera camera);
}
