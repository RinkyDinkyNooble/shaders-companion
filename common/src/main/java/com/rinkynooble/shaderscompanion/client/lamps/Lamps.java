package com.rinkynooble.shaderscompanion.client.lamps;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.api.ShadersCompanionLights;
import com.rinkynooble.shaderscompanion.client.game.ClientCalls;
import com.rinkynooble.shaderscompanion.client.game.Frame;
import com.rinkynooble.shaderscompanion.client.settings.Config;
import com.rinkynooble.shaderscompanion.client.settings.LiveSettings;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4fc;

/**
 * The lamps that shine now (API.md, "Lamps"): those players hold ({@link HeldLamps}) and those other mods hand over
 * ({@link ShadersCompanionLights}), and which of them are drawn ({@link LampChoice}). Render thread only.
 */
public final class Lamps {
    /** A lamp to draw, and how much of its strength it has now. */
    public record Shining(Lamp lamp, float share) {
    }

    private static final LiveSettings<LampConfig> settings = new LiveSettings<>(LampConfig.FILE, LampConfig::notHere);
    private static final LampChoice choice = new LampChoice();
    /** Sources that threw: left out until the next world. */
    private static final Set<String> failed = new HashSet<>();
    private static long lastNanos;
    private static int there;
    private static int points;
    private static List<Shining> shining = List.of();

    private Lamps() {
    }

    /** At the client's start. */
    public static void loadSettings() {
        LampConfig.FILE.load();
    }

    /** Each client tick. */
    public static void clientTick() {
        if (Config.LIGHTS.get()) {
            settings.tick();
        }
    }

    /** The lamps to draw in this frame, the player's own first. {@code view}: the camera's rotation, which the world is drawn with. */
    public static List<Shining> frame(Minecraft mc, Camera camera, float partialTick, Matrix4fc view) {
        List<Lamp> lamps = new ArrayList<>();
        points = 0;
        LampConfig config = LampConfig.FILE.get();
        HeldLamps.collect(mc.level, camera, partialTick, view, config, lamps);
        ShadersCompanionLights.sources().forEach((id, source) -> ask(id, source, partialTick, lamps));
        there = lamps.size();
        long now = System.nanoTime();
        double seconds = Math.min(0.1, (now - lastNanos) / 1.0e9);
        lastNanos = now;
        Vec3 at = ClientCalls.position(camera);
        shining = choice.choose(lamps, at.x, at.y, at.z, seconds).stream().map(one -> new Shining(one.lamp(), one.share())).toList();
        if (!config.attachments().isEmpty()) {
            Lenses.open(camera, partialTick, view, Frame.projection());
        }
        return shining;
    }

    /** The world is drawn. */
    public static void afterWorld() {
        Lenses.close();
    }

    private static void ask(String id, ShadersCompanionLights.Source source, float partialTick, List<Lamp> out) {
        if (failed.contains(id)) {
            return;
        }
        try {
            List<ShadersCompanionLights.Light> lights = source.lights(partialTick);
            if (lights == null) {
                return;
            }
            for (ShadersCompanionLights.Light light : lights) {
                Lamp lamp = lamp(light);
                if (lamp != null) {
                    out.add(lamp);
                }
            }
        } catch (RuntimeException | LinkageError e) {
            failed.add(id);
            ShadersCompanion.LOGGER.error("Shaders Companion: the lights of {} are left out until the next world, as it failed", id, e);
        }
    }

    /** A light of another mod as a lamp; null for one that can't be drawn. */
    private static Lamp lamp(ShadersCompanionLights.Light light) {
        double length = Math.sqrt(light.dirX() * light.dirX() + light.dirY() * light.dirY() + light.dirZ() * light.dirZ());
        if (!Double.isFinite(light.x() + light.y() + light.z() + length)) {
            return null;
        }
        if (length < 1.0e-6) {
            points++;
            return null;
        }
        LampLook look = LampLook.of(true, light.angle(), light.core(), light.reach(), light.color(), light.strength());
        return look == null ? null : new Lamp(String.valueOf(light.id()), false, false, light.x(), light.y(), light.z(), (float) (light.dirX() / length),
                (float) (light.dirY() / length), (float) (light.dirZ() / length), look);
    }

    /** Nothing shines, and nothing of the world is kept. */
    public static void forget() {
        shining = List.of();
        there = 0;
        choice.forget();
        failed.clear();
        Lenses.forget();
    }

    /** For the status line. */
    public static String status() {
        return String.format(Locale.ROOT, "%d drawn of %d%s", shining.size(), there, points == 0 ? "" : ", and " + points + " that shine all round, which aren't drawn yet");
    }

    /** {@code /shaderscompanion lights status}: the file, who hands over lights, and each lamp drawn. */
    public static List<String> statusLines() {
        List<String> lines = new ArrayList<>();
        LampConfig config = LampConfig.FILE.get();
        lines.add("Config: " + LampConfig.FILE.fileName() + ", items: " + names(config.items()) + "; TaCZ attachments: " + names(config.attachments()));
        LampConfig.FILE.problems().forEach(problem -> lines.add("Problem: " + problem));
        if (!ShadersCompanionLights.sources().isEmpty()) {
            lines.add("From other mods: " + String.join(", ", ShadersCompanionLights.sources().keySet()) + (failed.isEmpty() ? "" : "; failed: " + String.join(", ", failed)));
        }
        for (Shining one : shining) {
            Lamp lamp = one.lamp();
            lines.add(String.format(Locale.ROOT, "%s%s: at %.1f %.1f %.1f, %.0f degrees, %.0f blocks, strength %.2f", lamp.id(), lamp.own() ? " (yours)" : "", lamp.x(), lamp.y(),
                    lamp.z(), lamp.look().angle(), lamp.look().reach(), lamp.look().strength() * one.share()));
        }
        return lines;
    }

    private static String names(Map<String, LampLook> shining) {
        return shining.isEmpty() ? "none" : String.join(", ", shining.keySet());
    }

    /** {@code /shaderscompanion lights reload}. */
    public static String reload() {
        return LampConfig.FILE.reload();
    }
}
