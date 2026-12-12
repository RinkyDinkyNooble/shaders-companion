package com.rinkynooble.shaderscompanion.verify;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.client.DebugOverlay;
import com.rinkynooble.shaderscompanion.client.Fog;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;

/**
 * -PdevScene=views -PdevWorld=&lt;a folder in run/saves&gt; -PdevViews=&lt;file&gt;: shots of places in a copy of a real world. A
 * line of the file is a view, "name x y z yaw pitch [key=value ...]" with the feet's position: time=6000, weather=clear, rain
 * or thunder, settle=200 (ticks before the shot), burst=N (N more shots on consecutive ticks), to=x,y,z,ticks (the camera
 * glides there, a shot every 5 ticks), cmd=... (a command with underscores for spaces, before the view), opt=NAME:VALUE,... (pack
 * options from this view on). # starts a comment.
 * With -PdevToggle each view is taken in each of its rounds. Shots: "shaderscompanion-views-&lt;-PdevTag&gt;-&lt;name&gt;.png".
 */
final class ViewsScene {
    private static final class View {
        String name;
        double x;
        double y;
        double z;
        float yaw;
        float pitch;
        int time = 6000;
        String weather = "clear";
        int settle = 200;
        int burst;
        double[] to;
        String command;
        String options;
    }

    private static final List<View> views = new ArrayList<>();
    private static int view;
    private static int round;
    private static int tick;

    private ViewsScene() {
    }

    private static void command(Minecraft mc, String text, Object... values) {
        mc.player.connection.sendCommand(String.format(Locale.ROOT, text, values));
    }

    static void start(Minecraft mc) {
        mc.options.hideGui = true;
        Path file = Path.of(System.getProperty("shaderscompanion.devViews", "views.txt"));
        try {
            for (String line : Files.readAllLines(file)) {
                String text = line.strip();
                if (!text.isEmpty() && !text.startsWith("#")) {
                    views.add(read(text.split("\\s+")));
                }
            }
        } catch (IOException e) {
            ShadersCompanion.LOGGER.error("Shaders Companion dev run: no views file {}", file.toAbsolutePath(), e);
        }
        for (String text : new String[]{"gamemode creative", "gamerule doDaylightCycle false", "gamerule doWeatherCycle false", "gamerule doMobSpawning false"}) {
            command(mc, text);
        }
        ShadersCompanion.LOGGER.info("Shaders Companion dev run: {} views from {}", views.size(), file.toAbsolutePath());
    }

    private static View read(String[] words) {
        View v = new View();
        v.name = words[0];
        v.x = Double.parseDouble(words[1]);
        v.y = Double.parseDouble(words[2]);
        v.z = Double.parseDouble(words[3]);
        v.yaw = Float.parseFloat(words[4]);
        v.pitch = Float.parseFloat(words[5]);
        for (int i = 6; i < words.length; i++) {
            int at = words[i].indexOf('=');
            String value = words[i].substring(at + 1);
            switch (words[i].substring(0, at)) {
                case "time" -> v.time = Integer.parseInt(value);
                case "weather" -> v.weather = value;
                case "settle" -> v.settle = Integer.parseInt(value);
                case "burst" -> v.burst = Integer.parseInt(value);
                case "cmd" -> v.command = value.replace('_', ' ');
                case "opt" -> v.options = value;
                case "to" -> {
                    String[] parts = value.split(",");
                    v.to = new double[]{Double.parseDouble(parts[0]), Double.parseDouble(parts[1]), Double.parseDouble(parts[2]), Double.parseDouble(parts[3])};
                }
                default -> throw new IllegalArgumentException(words[i]);
            }
        }
        return v;
    }

    private static void shot(Minecraft mc, View v, String label) {
        Screenshot.grab(mc.gameDirectory, "shaderscompanion-views-" + System.getProperty("shaderscompanion.devTag", "run") + "-" + v.name + label + ".png",
                mc.getMainRenderTarget(), message -> { });
    }

    /** A tick of the scene; true when the last view is done. */
    static boolean tick(Minecraft mc, int rounds) {
        if (mc.player == null) {
            return false;
        }
        if (view >= views.size()) {
            return tick++ > 20;
        }
        View v = views.get(view);
        int t = tick++;
        mc.player.getAbilities().flying = true;
        mc.player.setDeltaMovement(0.0, 0.0, 0.0);
        if (t == 0) {
            if (rounds > 1) {
                DevRun.setPackRound(round);
            }
            if (v.options != null && round == 0) {
                DevRun.setPackOptions(v.options);
            }
            mc.player.onUpdateAbilities();
            command(mc, "time set %d", v.time);
            command(mc, "weather %s", v.weather);
            if (v.command != null) {
                command(mc, v.command);
            }
            command(mc, "tp @s %.2f %.2f %.2f %.1f %.1f", v.x, v.y, v.z, v.yaw, v.pitch);
            return false;
        }
        mc.player.setYRot(v.yaw);
        mc.player.yRotO = v.yaw;
        mc.player.setXRot(v.pitch);
        mc.player.xRotO = v.pitch;
        String label = rounds > 1 ? "-" + DevRun.roundLabel(round) : "";
        if (t == v.settle) {
            shot(mc, v, label);
            ShadersCompanion.LOGGER.info("Shaders Companion dev run, view {}{}: {} | {} | timing {}", v.name, label, Fog.here(), String.join(" | ", DebugOverlay.statusLines()), DevRun.frameTiming());
        }
        int after = t - v.settle;
        if (after > 0 && after <= v.burst) {
            shot(mc, v, String.format(Locale.ROOT, "%s-b%03d", label, after));
        }
        int end = v.burst;
        if (v.to != null) {
            int ticks = (int) v.to[3];
            end = v.burst + ticks;
            int moved = after - v.burst;
            if (moved > 0 && moved <= ticks) {
                double share = moved / (double) ticks;
                mc.player.setPos(v.x + (v.to[0] - v.x) * share, v.y + (v.to[1] - v.y) * share, v.z + (v.to[2] - v.z) * share);
                if (moved % 5 == 0) {
                    shot(mc, v, String.format(Locale.ROOT, "%s-m%03d", label, moved));
                    ShadersCompanion.LOGGER.info("Shaders Companion dev run, view {}{} moved {}: {}", v.name, label, moved, Fog.here());
                }
            }
        }
        if (after > end + 2) {
            tick = 0;
            if (++round >= rounds) {
                round = 0;
                view++;
            }
        }
        return false;
    }
}
