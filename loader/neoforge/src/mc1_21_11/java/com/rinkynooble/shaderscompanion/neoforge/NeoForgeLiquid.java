package com.rinkynooble.shaderscompanion.neoforge;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.platform.Liquid;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.fog.FogData;
import net.minecraft.client.renderer.fog.environment.AtmosphericFogEnvironment;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.data.AtlasIds;
import net.minecraft.world.level.material.Fluid;
import net.neoforged.neoforge.client.extensions.common.IClientFluidTypeExtensions;
import net.neoforged.neoforge.common.NeoForgeMod;
import net.neoforged.neoforge.fluids.FluidType;
import net.neoforged.neoforge.registries.NeoForgeRegistries;
import org.joml.Vector4f;

/** A {@link Liquid} as NeoForge describes it: one of its fluid types. */
record NeoForgeLiquid(String id, FluidType type, List<Fluid> fluids) implements Liquid {
    /** Every fluid type but the empty one, with its fluids. */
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
        for (FluidType type : NeoForgeRegistries.FLUID_TYPES) {
            if (type != NeoForgeMod.EMPTY_TYPE.value()) {
                all.add(new NeoForgeLiquid(NeoForgeRegistries.FLUID_TYPES.getKey(type).toString(), type, fluids.getOrDefault(type, List.of())));
            }
        }
        return all;
    }

    private IClientFluidTypeExtensions client() {
        return IClientFluidTypeExtensions.of(this.type);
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
        return Minecraft.getInstance().getAtlasManager().getAtlasOrThrow(AtlasIds.BLOCKS).getSprite(this.client().getStillTexture());
    }

    @Override
    public int tint() {
        return this.client().getTintColor();
    }

    @Override
    public float[] fogColour(Camera camera) {
        Minecraft mc = Minecraft.getInstance();
        Vector4f given = this.client().modifyFogColor(camera, 0.0F, mc.level, mc.options.getEffectiveRenderDistance(), 0.0F, new Vector4f(-1.0F));
        return given != null && given.x >= 0.0F && given.y >= 0.0F && given.z >= 0.0F ? new float[]{given.x, given.y, given.z} : null;
    }

    /** A fluid type sets its fog's distances in the game's fog data: it is given a set of its own, clear to the render distance. */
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
        this.client().modifyFogRender(camera, new AtmosphericFogEnvironment(), chunks, 0.0F, fog);
        float given = Math.min(fog.environmentalEnd, fog.renderDistanceEnd);
        return given > 0.0F && given < far * 0.5F ? given : 0.0F;
    }
}
