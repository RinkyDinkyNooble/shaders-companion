package com.rinkynooble.shaderscompanion.platform;

import java.nio.file.Path;
import java.util.ServiceLoader;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;

/**
 * What the shared code needs from the mod loader on both sides (a dedicated server included): paths, which mods are
 * installed and the far terrain channel. Each loader's jar provides one implementation (META-INF/services), found when
 * this interface is first used, which can be as early as the mixin config plugin at launch. Events, ticks and commands
 * are wired the other way round: each loader's entry point calls the shared code's handlers.
 */
public interface Platform {
    Platform INSTANCE = load(Platform.class);

    /** "NeoForge" or "Fabric", for log lines. */
    String loaderName();

    /** The game's folder (the instance's, with config, mods, saves and shaderpacks in it). */
    Path gameDir();

    Path configDir();

    /** Whether this is a game with a client (singleplayer and multiplayer), not a dedicated server. */
    boolean isClient();

    /** Whether a mod is installed. Works from launch on (before mods are constructed), as the mixin config plugin needs. */
    boolean isModLoaded(String modId);

    /** Sends a payload to a player (any thread). */
    void sendToPlayer(ServerPlayer player, CustomPacketPayload payload);

    /** Sends a payload to the server the client is connected to (client only; any thread). */
    void sendToServer(CustomPacketPayload payload);

    /** Whether a player's game takes this payload (the channel is optional: a game without the mod can always join). */
    boolean hasChannel(ServerPlayer player, CustomPacketPayload.Type<?> type);

    static <T> T load(Class<T> service) {
        return ServiceLoader.load(service, service.getClassLoader()).findFirst()
                .orElseThrow(() -> new IllegalStateException("Shaders Companion: no " + service.getSimpleName() + " for this mod loader"));
    }
}
