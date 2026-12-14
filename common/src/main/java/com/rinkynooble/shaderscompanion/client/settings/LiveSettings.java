package com.rinkynooble.shaderscompanion.client.settings;

import com.rinkynooble.shaderscompanion.client.game.ClientCalls;
import com.rinkynooble.shaderscompanion.config.JsonSettings;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;

/**
 * A settings file while the game runs: read again when it changes, what it names compared with the world the player is
 * in, and what there is to say about it told in the chat. Render thread only.
 */
public final class LiveSettings<T> {
    /** Ticks after joining before anything is compared or told: the world's tags have arrived then, and the chat shows. */
    private static final int JOINED = 40;

    private final JsonSettings<T> file;
    private final BiFunction<T, Level, List<String>> notHere;
    private WeakReference<Level> comparedWith = new WeakReference<>(null);
    private int comparedVersion = -1;

    /** @param notHere what the settings name that a world doesn't have */
    public LiveSettings(JsonSettings<T> file, BiFunction<T, Level, List<String>> notHere) {
        this.file = file;
        this.notHere = notHere;
    }

    /** Each client tick. */
    public void tick() {
        this.file.reloadIfChanged();
        Minecraft mc = Minecraft.getInstance();
        if (!joined(mc)) {
            return;
        }
        if (this.comparedWith.get() != mc.level || this.comparedVersion != this.file.version()) {
            this.comparedWith = new WeakReference<>(mc.level);
            this.comparedVersion = this.file.version();
            this.file.notHere(this.notHere.apply(this.file.get(), mc.level));
        }
        tell(this.file::news);
    }

    private static boolean joined(Minecraft mc) {
        return mc.level != null && mc.player != null && mc.player.tickCount >= JOINED;
    }

    /** Tells what there is to say about a settings file in the chat, as soon as the player sees it. */
    public static void tell(Supplier<String> file) {
        String news = joined(Minecraft.getInstance()) ? file.get() : null;
        if (news != null) {
            ClientCalls.chat(Component.literal("Shaders Companion: " + news));
        }
    }

    /** For the status commands: the file, the dimensions that have settings, and everything wrong with it. */
    public List<String> status(DimensionSettings<?> dimensions) {
        List<String> lines = new ArrayList<>();
        lines.add("Config: " + this.file.fileName() + ", dimensions: " + (dimensions.byDimension().isEmpty() ? "none" : String.join(", ", dimensions.byDimension().keySet())));
        this.file.problems().forEach(problem -> lines.add("Problem: " + problem));
        return lines;
    }
}
