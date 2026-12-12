package com.rinkynooble.shaderscompanion.verify;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.client.Config;
import com.rinkynooble.shaderscompanion.client.DebugOverlay;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;

/**
 * -PdevScene=lodcave (the dev client's render distance set to 5, the far store on for the run): a cave 30 blocks under the
 * ground, 180 blocks long with two halls and side passages, dug from both ends so the far store has all of it, then seen
 * from inside where it runs on past the chunk terrain. The first shots ("rock-") must show dark rock all round, no land or
 * sky, also after the game has saved the far end and the far store read it back. Then ways out, which must show what lies
 * outside ("open-"): a shaft of daylight 120 blocks ahead, a tunnel in the air whose mouth is past the chunk terrain, the
 * floor of a ravine. Last the land from above ("land-").
 */
final class LodCaveScene {
    private record Step(int ticks, Runnable action) {
    }

    private static final List<Step> steps = new ArrayList<>();
    private static int next;
    private static int waited;
    private static int ox;
    private static int oz;
    private static final int FLOOR = 20;
    private static final int TUNNEL = 170;

    private LodCaveScene() {
    }

    private static void command(String text, Object... values) {
        Minecraft.getInstance().player.connection.sendCommand(String.format(Locale.ROOT, text, values));
    }

    private static void dig(int x0, int y0, int z0, int x1, int y1, int z1, String what) {
        command("fill %d %d %d %d %d %d minecraft:%s", ox + x0, y0, oz + z0, ox + x1, y1, oz + z1, what);
    }

    private static void go(double x, double y, double z, float yaw, float pitch) {
        command("tp @s %.2f %.2f %.2f %.1f %.1f", ox + x + 0.5, y, oz + z + 0.5, yaw, pitch);
    }

    private static void shot(String name) {
        Minecraft mc = Minecraft.getInstance();
        Screenshot.grab(mc.gameDirectory, "shaderscompanion-lodcave-" + System.getProperty("shaderscompanion.devTag", "run") + "-" + name + ".png", mc.getMainRenderTarget(), message -> { });
        ShadersCompanion.LOGGER.info("Shaders Companion dev run, lodcave {}: {}", name, String.join(" | ", DebugOverlay.statusLines()));
    }

    /** After this many ticks since the step before. */
    private static void then(int wait, Runnable action) {
        steps.add(new Step(wait, action));
    }

    private static void view(String name, double x, double y, double z, float yaw, float pitch, int settle) {
        then(5, () -> go(x, y, z, yaw, pitch));
        then(settle, () -> shot(name));
    }

    static void start(Minecraft mc) {
        Config.FAR_STORE.set(true);
        mc.options.renderDistance().set(5);
        mc.options.hideGui = true;
        mc.player.getAbilities().flying = true;
        mc.player.onUpdateAbilities();
        ox = (int) Math.floor(mc.player.getX());
        oz = (int) Math.floor(mc.player.getZ());
        double ground = mc.player.getY();
        for (String text : new String[]{"gamerule doDaylightCycle false", "gamerule doWeatherCycle false", "gamerule doMobSpawning false", "weather clear", "time set 6000"}) {
            command(text);
        }
        double eye = FLOOR + 1;
        // Solid rock around the cave first: no other cave may open into it
        then(0, () -> go(0, eye, 10, 0, 0));
        then(60, () -> {
            for (int z = -20; z < 70; z += 30) {
                dig(-14, FLOOR - 4, z, 14, FLOOR + 14, z + 29, "stone");
            }
            dig(-1, FLOOR, -10, 1, FLOOR + 2, 69, "air");
            dig(-9, FLOOR, 30, 9, FLOOR + 8, 50, "air");
        });
        then(20, () -> go(0, eye, 120, 0, 0));
        then(120, () -> {
            for (int z = 70; z < 190; z += 30) {
                dig(-14, FLOOR - 4, z, 14, FLOOR + 14, z + 29, "stone");
            }
            dig(-2, FLOOR, 70, 2, FLOOR + 3, 170, "air");
            dig(-9, FLOOR, 100, 9, FLOOR + 8, 125, "air");
            dig(-12, FLOOR, 85, 12, FLOOR + 2, 87, "air");
            dig(0, FLOOR, 140, 12, FLOOR + 2, 142, "air");
        });
        then(200, () -> go(0, eye, 0, 0, 0));
        then(400, () -> shot("rock-z0"));
        view("rock-z40", 0, eye, 40, 20, -5, 300);
        view("rock-z40-ahead", 0, eye, 40, 0, 0, 60);
        then(1, () -> command("effect give @s night_vision 100 0 true"));
        then(60, () -> shot("rock-z40-nightvision"));
        then(1, () -> command("effect clear @s"));
        for (int z : new int[]{12, 24, 52, 64, 80}) {
            view("rock-z" + z, 0, eye, z, 0, 0, 160);
        }
        view("rock-z165-back", 0, eye, 165, 180, 0, 400);
        view("rock-z112-back", 0, eye, 112, 180, 0, 160);
        // The ways out
        then(5, () -> go(0, eye, 120, 0, 0));
        then(95, () -> {
            dig(-2, FLOOR, 160, 2, 200, 170, "air");
            // A tunnel in the air, open at its far end
            dig(-5, TUNNEL - 4, 0, 5, TUNNEL + 7, 99, "stone");
        });
        view("open-shaft", 0, eye, 40, 0, 0, 400);
        then(5, () -> go(0, TUNNEL + 1, 50, 0, 0));
        then(80, () -> {
            for (int z = 0; z < 100; z += 50) {
                dig(-5, TUNNEL - 4, z, 5, TUNNEL + 7, z + 49, "stone");
            }
            dig(-2, TUNNEL, 2, 2, TUNNEL + 3, 99, "air");
        });
        then(200, () -> go(0, TUNNEL + 1, 5, 0, 0));
        then(300, () -> shot("open-tunnel-z5"));
        view("open-tunnel-z25-down", 0, TUNNEL + 1, 25, 0, 2, 200);
        view("open-tunnel-z80", 0, TUNNEL + 1, 80, 0, 10, 200);
        // A ravine from the surface down to the cave's depth, a cave leading on from its end
        then(5, () -> go(50, eye, 30, 0, 0));
        then(100, () -> {
            for (int z = -10; z < 110; z += 30) {
                dig(40, FLOOR - 4, z, 60, FLOOR + 14, z + 29, "stone");
            }
            dig(48, FLOOR, 0, 52, FLOOR + 110, 45, "air");
            dig(49, FLOOR, 46, 51, FLOOR + 2, 109, "air");
        });
        then(300, () -> go(50, eye, 2, 0, -20));
        then(300, () -> shot("open-ravine"));
        view("rock-ravine-cave", 50, eye, 20, 0, 0, 160);
        // The land from above, with and without the caves
        double high = ground + 25;
        for (int yaw = 0; yaw < 360; yaw += 90) {
            view("land-" + yaw, 20, high, 20, yaw + 45, 12, 200);
        }
        view("land-low", 20, ground + 3, 20, 45, 5, 200);
    }

    /** A tick of the scene; true when it is done. */
    static boolean tick(Minecraft mc) {
        if (mc.player == null) {
            return false;
        }
        mc.player.setDeltaMovement(0.0, 0.0, 0.0);
        waited++;
        while (next < steps.size() && waited >= steps.get(next).ticks) {
            steps.get(next++).action.run();
            waited = 0;
        }
        return next >= steps.size() && waited >= 20;
    }
}
