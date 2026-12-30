package com.rinkynooble.shaderscompanion.client.levels;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/** Texts that the main menu button and the screen share. */
final class Texts {
    private Texts() {
    }

    /** The level's name in the player's language. */
    static Component name(Level level) {
        return Component.literal(level.name(Minecraft.getInstance().getLanguageManager().getSelected()));
    }

    /** "High", "High (changed)" or "My settings". */
    static Component inUse(LevelManager.Status status) {
        return switch (status.kind()) {
            case OWN -> Component.translatable("shaderscompanion.levels.my_settings");
            case LEVEL -> name(status.level());
            case CHANGED -> Component.translatable("shaderscompanion.levels.changed", name(status.level()));
        };
    }

    /** What is recommended, with a hint if the graphics card is a new one. */
    static Component recommended(LevelManager manager) {
        Level level = manager.recommendation().level();
        if (level == null) {
            return Component.translatable("shaderscompanion.levels.recommended.none");
        }
        return Component.translatable(manager.newCard() ? "shaderscompanion.levels.recommended.new_card" : "shaderscompanion.levels.recommended", name(level));
    }

    /** What a level is, and why it can't be chosen or may be a bad choice. */
    static Component about(LevelManager manager, Level level, boolean newSettings) {
        switch (manager.blockOf(level)) {
            case PACK_MISSING -> {
                return Component.translatable("shaderscompanion.levels.about.pack_missing", level.pack());
            }
            case NEEDS_GL43 -> {
                return Component.translatable("shaderscompanion.levels.about.needs_gl43");
            }
            default -> {
            }
        }
        MutableComponent text = !level.shaders() ? Component.translatable("shaderscompanion.levels.about.off")
                : level.profile() == null ? Component.translatable("shaderscompanion.levels.about.pack", level.pack())
                : Component.translatable("shaderscompanion.levels.about.pack_and_preset", level.pack(), level.profile());
        Hardware hardware = manager.hardware();
        if (hardware.memoryMb() > 0 && hardware.memoryMb() < level.minMemoryMb()) {
            text.append("\n").append(Component.translatable("shaderscompanion.levels.about.memory", level.minMemoryMb(), hardware.memoryMb()));
        }
        if (newSettings) {
            text.append("\n").append(Component.translatable("shaderscompanion.levels.about.new_settings"));
        }
        return text;
    }
}
