package com.rinkynooble.shaderscompanion;

import net.minecraft.SharedConstants;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
import org.junit.platform.launcher.LauncherSession;
import org.junit.platform.launcher.LauncherSessionListener;

/**
 * Fills Minecraft's registries with vanilla's content before the first test class loads (JUnit finds this class through
 * META-INF/services), so any test can use blocks, biomes and saved chunks. No game runs: no mods, tags or resources.
 */
public final class TestGame implements LauncherSessionListener {
    @Override
    public void launcherSessionOpened(LauncherSession session) {
        SharedConstants.tryDetectVersion();
        try {
            Bootstrap.bootStrap();
        } catch (ExceptionInInitializerError e) {
            // On Forge 1.20.1 the last step, after the registries: its network classes need the class transformer of a
            // running game
            if (BuiltInRegistries.BLOCK.keySet().isEmpty()) {
                throw e;
            }
        }
        if (Block.BLOCK_STATE_REGISTRY.size() == 0) {
            // Forge numbers the block states as its mods load
            for (Block block : BuiltInRegistries.BLOCK) {
                block.getStateDefinition().getPossibleStates().forEach(Block.BLOCK_STATE_REGISTRY::add);
            }
        }
    }
}
