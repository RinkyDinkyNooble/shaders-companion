package com.rinkynooble.shaderscompanion.client.levels;

import java.util.ArrayList;
import java.util.List;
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

    /** "High", "High (changed)", "My settings" or "Other settings". */
    static Component inUse(LevelManager.Status status) {
        return switch (status.kind()) {
            case OWN -> Component.translatable("shaderscompanion.levels.my_settings");
            case LEVEL -> name(status.level());
            case CHANGED -> Component.translatable("shaderscompanion.levels.changed", name(status.level()));
            case OTHER -> Component.translatable("shaderscompanion.levels.other");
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

    /** The lines at the top of the screen: the card, its score, the level in use. */
    static List<Component> about(Card card, Recommendation recommendation, LevelManager.Status status) {
        List<Component> lines = new ArrayList<>();
        lines.add(Component.translatable("shaderscompanion.levels.card", card.name()));
        if (card.known()) {
            Pixels pixels = recommendation.pixels();
            lines.add(Component.translatable("shaderscompanion.levels.score", recommendation.score(), pixels.width(), pixels.height()));
        }
        lines.add(Component.translatable("shaderscompanion.levels.in_use", inUse(status)));
        return lines;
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
        int memory = manager.card().memoryMb();
        if (memory > 0 && memory < level.minMemoryMb()) {
            text.append("\n").append(Component.translatable("shaderscompanion.levels.about.memory", level.minMemoryMb(), memory));
        }
        if (newSettings) {
            text.append("\n").append(Component.translatable("shaderscompanion.levels.about.new_settings"));
        }
        return text;
    }
}
