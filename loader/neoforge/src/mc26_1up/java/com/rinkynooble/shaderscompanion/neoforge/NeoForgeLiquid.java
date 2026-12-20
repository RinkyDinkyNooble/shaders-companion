package com.rinkynooble.shaderscompanion.neoforge;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.platform.Liquid;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.FluidModel;
import net.minecraft.client.renderer.fog.FogData;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.material.Fluid;
import net.neoforged.neoforge.client.extensions.common.IClientFluidTypeExtensions;
import net.neoforged.neoforge.client.fluid.FluidTintSource;
import net.neoforged.neoforge.common.NeoForgeMod;
import net.neoforged.neoforge.fluids.FluidType;
import net.neoforged.neoforge.registries.NeoForgeRegistries;
import org.joml.Vector4f;

/** A {@link Liquid} as NeoForge describes it: one of its fluid types, with the model of its still fluid. */
record NeoForgeLiquid(String id, FluidType type, List<Fluid> fluids) implements Liquid {
    /** Every fluid type that has fluids, but the empty one. */
    static List<Liquid> all() {
        Map<FluidType, List<Fluid>> fluids = new IdentityHashMap<>();
        for (Fluid fluid : BuiltInRegistries.FLUID) {
            try {
                fluids.computeIfAbsent(fluid.getFluidType(), type -> new ArrayList<>()).add(fluid);
            } catch (RuntimeException | LinkageError t) {
                ShadersCompanion.LOGGER.warn("Shaders Companion fluids: can't read the fluid {}", BuiltInRegistries.FLUID.getKey(fluid), t);
            }
        }
        List<Liquid> all = new ArrayList<>();
        for (var entry : NeoForgeRegistries.FLUID_TYPES.entrySet()) {
            FluidType type = entry.getValue();
            if (type != NeoForgeMod.EMPTY_TYPE.value() && fluids.containsKey(type)) {
                all.add(new NeoForgeLiquid(entry.getKey().identifier().toString(), type, fluids.get(type)));
            }
        }
        return all;
    }

    private IClientFluidTypeExtensions client() {
        return IClientFluidTypeExtensions.of(this.type);
    }

    private Fluid still() {
        for (Fluid fluid : this.fluids) {
            if (fluid.isSource(fluid.defaultFluidState())) {
                return fluid;
            }
        }
        return this.fluids.get(0);
    }

    private FluidModel model() {
        return Minecraft.getInstance().getModelManager().getFluidStateModelSet().get(this.still().defaultFluidState());
    }

    @Override
    public float viscosity() {
        return this.type.getViscosity() / 1000.0F;
    }

    @Override
    public float density() {
        return this.type.getDensity() / 1000.0F;
    }

    @Override
    public float temperature() {
        return this.type.getTemperature();
    }

    @Override
    public float light() {
        return this.type.getLightLevel() / 15.0F;
    }

    @Override
    public TextureAtlasSprite texture() {
        return this.model().stillMaterial().sprite();
    }

    @Override
    public int tint() {
        FluidTintSource source = this.model().fluidTintSource();
        return source == null ? -1 : source.color(this.still().defaultFluidState());
    }

    @Override
    public float[] fogColour(Camera camera) {
        Minecraft mc = Minecraft.getInstance();
        Vector4f given = new Vector4f(-1.0F);
        this.client().modifyFogColor(camera, 0.0F, mc.level, mc.options.getEffectiveRenderDistance(), 0.0F, given);
        return given.x >= 0.0F && given.y >= 0.0F && given.z >= 0.0F ? new float[]{given.x, given.y, given.z} : null;
    }

    /** A fluid type sets its fog's distance in the values the game then draws with: it is handed some of its own here. */
    @Override
    public float sight(Camera camera) {
        int chunks = Minecraft.getInstance().options.getEffectiveRenderDistance();
        float far = chunks * 16.0F;
        FogData fog = new FogData();
        fog.environmentalEnd = far;
        fog.renderDistanceStart = far;
        fog.renderDistanceEnd = far;
        fog.skyEnd = far;
        fog.cloudEnd = far;
        this.client().modifyFogRender(camera, null, chunks, 0.0F, fog);
        float given = Math.min(fog.environmentalEnd, fog.renderDistanceEnd);
        return given > 0.0F && given < far * 0.5F ? given : 0.0F;
    }
}
