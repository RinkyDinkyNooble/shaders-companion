package com.rinkynooble.shaderscompanion.fabric;

import com.rinkynooble.shaderscompanion.client.ClientCommands;
import com.rinkynooble.shaderscompanion.client.ClientInit;
import com.rinkynooble.shaderscompanion.client.DebugOverlay;
import com.rinkynooble.shaderscompanion.client.HudCanvas;
import com.rinkynooble.shaderscompanion.far.net.FarNet;
import com.rinkynooble.shaderscompanion.far.net.FarPayload;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.event.lifecycle.v1.CommonLifecycleEvents;
import net.minecraft.resources.Identifier;
import com.rinkynooble.shaderscompanion.ShadersCompanion;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.metadata.ModDependency;

/**
 * Fabric's client entry point: Fabric API's client events wired to the shared client handlers ({@link ClientInit}); a
 * level unloading comes from FabricMinecraftMixin. Iris and Sodium are needed on the client only (a dedicated server
 * shares far terrain without them), which fabric.mod.json can't say per side: the client checks them here.
 */
public final class ShadersCompanionFabricClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        requireOnClient("iris", "Iris");
        requireOnClient("sodium", "Sodium");
        ClientPlayNetworking.registerGlobalReceiver(FarPayload.TYPE, (payload, context) -> FarNet.toClient(payload.message()));
        ClientLifecycleEvents.CLIENT_STARTED.register(client -> ClientInit.clientSetup());
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath(ShadersCompanion.MOD_ID, "cube_debug"), (graphics, deltaTracker) -> DebugOverlay.render(new HudCanvas(graphics)));
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> ClientCommands.register(dispatcher,
                FabricClientCommandSource::sendFeedback));
        ClientTickEvents.END_CLIENT_TICK.register(client -> ClientInit.clientTick());
        CommonLifecycleEvents.TAGS_LOADED.register((registries, client) -> ClientInit.tagsChanged());
        ClientChunkEvents.CHUNK_LOAD.register(ClientInit::chunkLoaded);
        ClientChunkEvents.CHUNK_UNLOAD.register(ClientInit::chunkUnloaded);
    }

    /**
     * Stops the game when a mod the client needs is missing or older than this jar's fabric.mod.json recommends (the
     * build writes each Minecraft line's Iris and Sodium there).
     */
    private static void requireOnClient(String id, String name) {
        ModContainer mod = FabricLoader.getInstance().getModContainer(id).orElse(null);
        ModDependency wanted = FabricLoader.getInstance().getModContainer(ShadersCompanion.MOD_ID).stream()
                .flatMap(self -> self.getMetadata().getDependencies().stream())
                .filter(dependency -> dependency.getKind() == ModDependency.Kind.RECOMMENDS && dependency.getModId().equals(id))
                .findFirst().orElse(null);
        boolean ok = mod != null && (wanted == null || wanted.matches(mod.getMetadata().getVersion()));
        if (!ok) {
            String range = wanted == null ? "" : " " + wanted.getVersionRequirements().stream().map(Object::toString)
                    .collect(java.util.stream.Collectors.joining(" or "));
            throw new IllegalStateException("Shaders Companion needs " + name + range + " on the client"
                    + (mod == null ? " (not installed)" : " (found " + mod.getMetadata().getVersion().getFriendlyString() + ")"));
        }
    }
}
