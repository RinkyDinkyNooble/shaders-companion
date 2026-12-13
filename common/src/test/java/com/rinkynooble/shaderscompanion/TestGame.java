package com.rinkynooble.shaderscompanion;

import net.minecraft.SharedConstants;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;

/** Minecraft's registries for tests that use blocks, biomes or saved chunks: filled with vanilla's content, no game running. */
public final class TestGame {
    private static boolean started;

    private TestGame() {
    }

    public static synchronized void start() {
        if (!started) {
            started = true;
            SharedConstants.tryDetectVersion();
            try {
                Bootstrap.bootStrap();
            } catch (ExceptionInInitializerError e) {
                // On Forge 1.20.1 the last step, after the registries: its network classes need the class transformer of
                // a running game
                if (BuiltInRegistries.BLOCK.keySet().isEmpty()) {
                    throw e;
                }
            }
        }
    }
}
