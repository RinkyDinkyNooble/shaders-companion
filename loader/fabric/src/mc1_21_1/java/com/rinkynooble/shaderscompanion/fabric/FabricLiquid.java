package com.rinkynooble.shaderscompanion.fabric;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.platform.Liquid;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.fabricmc.fabric.api.client.render.fluid.v1.FluidRenderHandler;
import net.fabricmc.fabric.api.client.render.fluid.v1.FluidRenderHandlerRegistry;
import net.fabricmc.fabric.api.transfer.v1.fluid.FluidVariant;
import net.fabricmc.fabric.api.transfer.v1.fluid.FluidVariantAttributes;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import org.jetbrains.annotations.Nullable;

/**
 * A {@link Liquid} as Fabric describes it: a still fluid with its flowing one, its attributes and its render handler. Fabric
 * knows no weight but "lighter than air", and no fog.
 */
record FabricLiquid(String id, Fluid still, List<Fluid> fluids) implements Liquid {
    /** Every still fluid but the empty one, with the fluids that flow from it. */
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
        fluids.forEach((still, its) -> all.add(new FabricLiquid(BuiltInRegistries.FLUID.getKey(still).toString(), still, its)));
        return all;
    }

    private FluidVariant variant() {
        return FluidVariant.of(this.still);
    }

    private @Nullable FluidRenderHandler handler() {
        return FluidRenderHandlerRegistry.INSTANCE.get(this.still);
    }

    @Override
    public float viscosity() {
        return FluidVariantAttributes.getViscosity(this.variant(), null) / 1000.0F;
    }

    /** Lava's is what Forge and NeoForge give it. */
    @Override
    public float density() {
        return FluidVariantAttributes.isLighterThanAir(this.variant()) ? -1.0F : this.still == Fluids.LAVA ? 3.0F : 1.0F;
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

    /** Fabric's colours have no alpha. */
    @Override
    public int tint() {
        FluidRenderHandler handler = this.handler();
        return handler == null ? 0xFFFFFFFF : 0xFF000000 | handler.getFluidColor(null, null, this.still.defaultFluidState());
    }

    @Override
    public float @Nullable [] fogColour(Camera camera) {
        return null;
    }

    @Override
    public float sight(Camera camera) {
        return 0.0F;
    }
}
