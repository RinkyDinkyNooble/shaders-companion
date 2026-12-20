package com.rinkynooble.shaderscompanion.fabric;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.platform.Liquid;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.fabricmc.fabric.api.client.render.fluid.v1.FluidRenderHandler;
import net.fabricmc.fabric.api.client.render.fluid.v1.FluidRenderHandlerRegistry;
import net.fabricmc.fabric.api.transfer.v1.fluid.FluidConstants;
import net.fabricmc.fabric.api.transfer.v1.fluid.FluidVariant;
import net.fabricmc.fabric.api.transfer.v1.fluid.FluidVariantAttributes;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;

/**
 * A {@link Liquid} as Fabric describes it: a still fluid with its flowing one, their attributes and their render handler.
 * Fabric has no word for how heavy a liquid is, nor for its fog.
 */
record FabricLiquid(String id, Fluid still, List<Fluid> fluids) implements Liquid {
    /** Every still fluid but the empty one, with its flowing one. */
    static List<Liquid> all() {
        Map<Fluid, List<Fluid>> fluids = new LinkedHashMap<>();
        for (Fluid fluid : BuiltInRegistries.FLUID) {
            if (fluid == Fluids.EMPTY) {
                continue;
            }
            try {
                fluids.computeIfAbsent(fluid instanceof FlowingFluid flowing ? flowing.getSource() : fluid, still -> new ArrayList<>()).add(fluid);
            } catch (RuntimeException | LinkageError t) {
                ShadersCompanion.LOGGER.warn("Shaders Companion fluids: can't read the fluid {}", BuiltInRegistries.FLUID.getKey(fluid), t);
            }
        }
        List<Liquid> all = new ArrayList<>();
        fluids.forEach((still, both) -> all.add(new FabricLiquid(BuiltInRegistries.FLUID.getKey(still).toString(), still, both)));
        return all;
    }

    private FluidVariant variant() {
        return FluidVariant.of(this.still);
    }

    /** What draws it; a fluid without a handler of its own is drawn as Minecraft does, as water or lava. */
    private FluidRenderHandler handler() {
        FluidRenderHandler own = FluidRenderHandlerRegistry.INSTANCE.get(this.still);
        return own != null ? own : FluidRenderHandlerRegistry.INSTANCE.get(this.still.defaultFluidState().is(FluidTags.LAVA) ? Fluids.LAVA : Fluids.WATER);
    }

    @Override
    public float viscosity() {
        return FluidVariantAttributes.getViscosity(this.variant(), null) / (float) FluidConstants.WATER_VISCOSITY;
    }

    @Override
    public float density() {
        return this.still == Fluids.LAVA ? 3.0F : FluidVariantAttributes.isLighterThanAir(this.variant()) ? -1.0F : 1.0F;
    }

    @Override
    public float temperature() {
        return FluidVariantAttributes.getTemperature(this.variant());
    }

    @Override
    public float light() {
        return FluidVariantAttributes.getLuminance(this.variant()) / 15.0F;
    }

    @Override
    public TextureAtlasSprite texture() {
        return this.handler().getFluidSprites(null, null, this.still.defaultFluidState())[0];
    }

    /** A render handler's colour has no alpha that counts: its texture's is the liquid's. */
    @Override
    public int tint() {
        return this.handler().getFluidColor(null, null, this.still.defaultFluidState()) | 0xFF000000;
    }

    @Override
    public float[] fogColour(Camera camera) {
        return null;
    }

    @Override
    public float sight(Camera camera) {
        return 0.0F;
    }
}
