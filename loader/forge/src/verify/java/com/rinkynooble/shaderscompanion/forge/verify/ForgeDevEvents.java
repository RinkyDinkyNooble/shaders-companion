package com.rinkynooble.shaderscompanion.forge.verify;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.client.view.SunBeams;
import com.rinkynooble.shaderscompanion.verify.DevRun;
import java.lang.reflect.Method;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.pipeline.ShaderRenderingPipeline;
import net.irisshaders.iris.pipeline.programs.ShaderKey;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.ClientCommandHandler;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Dev runs only (never shipped): Forge's events for the dev check ({@link DevRun}). */
@Mod.EventBusSubscriber(modid = ShadersCompanion.MOD_ID, value = Dist.CLIENT)
public final class ForgeDevEvents {
    private static String recording = "";

    static {
        DevRun.clientCommand = ClientCommandHandler::runCommand;
        DevRun.otherPlayer = OtherPlayers::command;
    }

    private ForgeDevEvents() {
    }

    @SubscribeEvent
    public static void onFrame(TickEvent.RenderTickEvent event) {
        DevRun.frame(event.phase == TickEvent.Phase.START);
    }

    /** Puts the camera where the view wants it, outside the player. */
    @SubscribeEvent
    public static void onCamera(ViewportEvent.ComputeCameraAngles event) throws ReflectiveOperationException {
        double[] at = DevRun.outside();
        if (at == null) {
            return;
        }
        Method place = Camera.class.getDeclaredMethod("setPosition", double.class, double.class, double.class);
        Method turn = Camera.class.getDeclaredMethod("setRotation", float.class, float.class);
        place.setAccessible(true);
        turn.setAccessible(true);
        turn.invoke(event.getCamera(), (float) at[3], (float) at[4]);
        place.invoke(event.getCamera(), at[0], at[1], at[2]);
        event.setYaw((float) at[3]);
        event.setPitch((float) at[4]);
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase == TickEvent.Phase.END) {
            OtherPlayers.tick();
        }
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase == TickEvent.Phase.END) {
            DevRun.clientTick();
            LevelsProbe.tick();
            logRecording();
        }
    }

    /** Whether the pack's shadow program counts as one that records the world ({@link SunBeams#packRecords}), each time that changes. */
    private static void logRecording() {
        if (Minecraft.getInstance().level != null) {
            Object mobs = Iris.getPipelineManager().getPipelineNullable() instanceof ShaderRenderingPipeline pipeline ? pipeline.getShaderMap().getShader(ShaderKey.SHADOW_ENTITIES_CUTOUT) : "no pipeline";
            String now = Minecraft.getInstance().level.dimension().location() + ", the shadow program writes images: " + SunBeams.packRecords() + ", for mobs there is "
                    + (mobs == null ? "none" : mobs.getClass().getSimpleName());
            if (!now.equals(recording)) {
                recording = now;
                ShadersCompanion.LOGGER.info("Shaders Companion dev run: {}", now);
            }
        }
    }
}
