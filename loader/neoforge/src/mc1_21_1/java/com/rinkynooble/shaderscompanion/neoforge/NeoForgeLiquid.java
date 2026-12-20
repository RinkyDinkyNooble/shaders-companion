package com.rinkynooble.shaderscompanion.neoforge;

import com.mojang.blaze3d.shaders.FogShape;
import com.mojang.blaze3d.systems.RenderSystem;
import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.platform.Liquid;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.FogRenderer;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.level.material.Fluid;
import net.neoforged.neoforge.client.extensions.common.IClientFluidTypeExtensions;
import net.neoforged.neoforge.common.NeoForgeMod;
import net.neoforged.neoforge.fluids.FluidType;
import net.neoforged.neoforge.registries.NeoForgeRegistries;
import org.joml.Vector3f;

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
        for (var entry : NeoForgeRegistries.FLUID_TYPES.entrySet()) {
            FluidType type = entry.getValue();
            if (type != NeoForgeMod.EMPTY_TYPE.value()) {
                all.add(new NeoForgeLiquid(entry.getKey().location().toString(), type, fluids.getOrDefault(type, List.of())));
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
        return Minecraft.getInstance().getTextureAtlas(InventoryMenu.BLOCK_ATLAS).apply(this.client().getStillTexture());
    }

    @Override
    public int tint() {
        return this.client().getTintColor();
    }

    @Override
    public float[] fogColour(Camera camera) {
        Minecraft mc = Minecraft.getInstance();
        Vector3f given = this.client().modifyFogColor(camera, 0.0F, mc.level, mc.options.getEffectiveRenderDistance(), 0.0F, new Vector3f(-1.0F));
        return given != null && given.x >= 0.0F && given.y >= 0.0F && given.z >= 0.0F ? new float[]{given.x, given.y, given.z} : null;
    }

    /** A fluid type sets its fog's distance in RenderSystem as the game's fog is set up: it is asked to, and all is put back. */
    @Override
    public float sight(Camera camera) {
        float far = Minecraft.getInstance().options.getEffectiveRenderDistance() * 16.0F;
        float start = RenderSystem.getShaderFogStart();
        float end = RenderSystem.getShaderFogEnd();
        FogShape shape = RenderSystem.getShaderFogShape();
        float[] colour = RenderSystem.getShaderFogColor().clone();
        try {
            RenderSystem.setShaderFogEnd(far);
            this.client().modifyFogRender(camera, FogRenderer.FogMode.FOG_TERRAIN, far, 0.0F, 0.0F, far, shape);
            float given = RenderSystem.getShaderFogEnd();
            return given > 0.0F && given < far * 0.5F ? given : 0.0F;
        } finally {
            RenderSystem.setShaderFogStart(start);
            RenderSystem.setShaderFogEnd(end);
            RenderSystem.setShaderFogShape(shape);
            RenderSystem.setShaderFogColor(colour[0], colour[1], colour[2], colour[3]);
        }
    }
}
