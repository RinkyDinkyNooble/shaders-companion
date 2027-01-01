package com.rinkynooble.shaderscompanion.forge;

import com.mojang.blaze3d.shaders.FogShape;
import com.mojang.blaze3d.systems.RenderSystem;
import com.rinkynooble.shaderscompanion.client.ClientCommands;
import com.rinkynooble.shaderscompanion.client.ClientInit;
import com.rinkynooble.shaderscompanion.client.DebugOverlay;
import com.rinkynooble.shaderscompanion.client.far.FarTerrain;
import com.rinkynooble.shaderscompanion.client.game.ClientCalls;
import com.rinkynooble.shaderscompanion.client.hud.HudCanvas;
import com.rinkynooble.shaderscompanion.client.lamps.TaczGuns;
import com.rinkynooble.shaderscompanion.client.levels.LevelsLaunch;
import com.rinkynooble.shaderscompanion.client.levels.LevelsMenu;
import com.rinkynooble.shaderscompanion.client.world.StandIns;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.FogRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraftforge.client.event.ModelEvent;
import net.minecraftforge.client.event.RegisterClientCommandsEvent;
import net.minecraftforge.client.event.RegisterGuiOverlaysEvent;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.GameShuttingDownEvent;
import net.minecraftforge.event.TagsUpdatedEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.level.ChunkEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;

/** Forge's client events, wired to the shared client handlers ({@link ClientInit}). */
final class ForgeClient {
    private ForgeClient() {
    }

    static void init(IEventBus modBus) {
        StandIns.init(DistantChannel::sendToServer);
        modBus.addListener(ForgeClient::onClientSetup);
        modBus.addListener(ForgeClient::onRegisterOverlays);
        modBus.addListener(ForgeClient::onModelsBaked);
        MinecraftForge.EVENT_BUS.addListener(ForgeClient::onRegisterCommands);
        MinecraftForge.EVENT_BUS.addListener(ForgeClient::onLevelUnload);
        MinecraftForge.EVENT_BUS.addListener(ForgeClient::onChunkLoad);
        MinecraftForge.EVENT_BUS.addListener(ForgeClient::onChunkUnload);
        MinecraftForge.EVENT_BUS.addListener(ForgeClient::onClientTick);
        MinecraftForge.EVENT_BUS.addListener(ForgeClient::onTagsUpdated);
        MinecraftForge.EVENT_BUS.addListener(ForgeClient::onRenderFog);
        MinecraftForge.EVENT_BUS.addListener(EventPriority.HIGHEST, ForgeClient::onOverlay);
        if (LevelsLaunch.on()) {
            MinecraftForge.EVENT_BUS.addListener(ForgeClient::beforeScreen);
            MinecraftForge.EVENT_BUS.addListener(ForgeClient::onScreen);
            MinecraftForge.EVENT_BUS.addListener(ForgeClient::onClosing);
        }
    }

    private static void onClientSetup(FMLClientSetupEvent event) {
        event.enqueueWork(ClientInit::clientSetup);
        event.enqueueWork(SuperbWarfareRotors::add);
        event.enqueueWork(HeatMods::add);
        event.enqueueWork(TaczGuns::add);
        event.enqueueWork(TaczShots::add);
    }

    private static void onRegisterOverlays(RegisterGuiOverlaysEvent event) {
        event.registerAboveAll("cube_debug", (gui, graphics, partialTick, width, height) -> DebugOverlay.render(new HudCanvas(graphics)));
    }

    /**
     * Turns depth writes on at the vignette, the HUD's first vanilla overlay. The vanilla vignette ends by turning them
     * on; Oculus skips it for packs with "vignette = false", and a mod's overlay below it (Superb Warfare's vehicle HUD)
     * leaves them off. Without them an item's inside is drawn over its outside in the hotbar.
     */
    private static void onOverlay(RenderGuiOverlayEvent.Pre event) {
        if (event.getOverlay() == VanillaGuiOverlay.VIGNETTE.type()) {
            RenderSystem.depthMask(true);
        }
    }

    /** The terrain's fog of the far terrain's debug view. */
    private static void onRenderFog(ViewportEvent.RenderFog event) {
        Minecraft mc = Minecraft.getInstance();
        if (event.getMode() != FogRenderer.FogMode.FOG_TERRAIN || mc.level == null) {
            return;
        }
        BlockPos at = event.getCamera().getBlockPosition();
        boolean thickFog = mc.level.effects().isFoggyAt(at.getX(), at.getZ()) || ClientCalls.bossFog();
        float end = FarTerrain.fogEnd(event.getCamera(), event.getFarPlaneDistance(), thickFog);
        if (end > 0) {
            event.setNearPlaneDistance(end * FarTerrain.FOG_START);
            event.setFarPlaneDistance(end);
            event.setFogShape(FogShape.SPHERE);
            event.setCanceled(true);
        }
    }

    private static void onModelsBaked(ModelEvent.BakingCompleted event) {
        ClientInit.modelsBaked();
    }

    private static void onRegisterCommands(RegisterClientCommandsEvent event) {
        ClientCommands.register(event.getDispatcher(), (source, line) -> source.sendSuccess(() -> line, false));
    }

    private static void onLevelUnload(LevelEvent.Unload event) {
        ClientInit.levelUnloaded(event.getLevel());
    }

    private static void onChunkLoad(ChunkEvent.Load event) {
        if (event.getLevel() instanceof Level level) {
            ClientInit.chunkLoaded(level, event.getChunk());
        }
    }

    private static void onChunkUnload(ChunkEvent.Unload event) {
        if (event.getLevel() instanceof Level level) {
            ClientInit.chunkUnloaded(level, event.getChunk());
        }
    }

    private static void onTagsUpdated(TagsUpdatedEvent event) {
        if (event.shouldUpdateStaticData()) {
            ClientInit.tagsChanged();
        }
    }

    private static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase == TickEvent.Phase.END) {
            ClientInit.clientTick();
            StandIns.tick(Minecraft.getInstance());
            LevelsMenu.tick();
        }
    }

    private static void beforeScreen(ScreenEvent.Init.Pre event) {
        LevelsMenu.screenOpening(event.getScreen());
    }

    private static void onScreen(ScreenEvent.Init.Post event) {
        LevelsMenu.screenOpened(event.getScreen(), event::addListener);
    }

    private static void onClosing(GameShuttingDownEvent event) {
        LevelsMenu.closing();
    }
}
