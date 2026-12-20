package com.rinkynooble.shaderscompanion.fabric;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.platform.Liquid;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.fabricmc.fabric.api.transfer.v1.client.fluid.FluidVariantRendering;
import net.fabricmc.fabric.api.transfer.v1.fluid.FluidVariant;
import net.fabricmc.fabric.api.transfer.v1.fluid.FluidVariantAttributes;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;

/**
 * A {@link Liquid} as Fabric describes it: a still fluid with its flowing one, named after the still one, by its
 * fluid attributes and its model. Fabric knows no fog of a fluid's own, and of its weight only whether it rises.
 */
record FabricLiquid(String id, Fluid still, List<Fluid> fluids) implements Liquid {
    /** Lava's density on the mod loaders that have one. */
    private static final float LAVA_DENSITY = 3.0F;

    /** Every still fluid but the empty one, with its flowing fluid. */
    static List<Liquid> all() {
        Map<Fluid, List<Fluid>> fluids = new LinkedHashMap<>();
        for (Fluid fluid : BuiltInRegistries.FLUID) {
            if (fluid == Fluids.EMPTY) {
                continue;
            }
            try {
                Fluid still = fluid instanceof FlowingFluid flowing ? flowing.getSource() : fluid;
                fluids.computeIfAbsent(still, f -> new ArrayList<>()).add(fluid);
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

    @Override
    public float viscosity() {
        return FluidVariantAttributes.getViscosity(this.variant(), null) / 1000.0F;
    }

    @Override
    public float density() {
        return this.still == Fluids.LAVA ? LAVA_DENSITY : FluidVariantAttributes.isLighterThanAir(this.variant()) ? -1.0F : 1.0F;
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
        return Minecraft.getInstance().getModelManager().getFluidStateModelSet().get(this.still.defaultFluidState()).stillMaterial().sprite();
    }

    @Override
    public int tint() {
        return FluidVariantRendering.getColor(this.variant());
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
