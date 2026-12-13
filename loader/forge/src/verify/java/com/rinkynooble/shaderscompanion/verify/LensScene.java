package com.rinkynooble.shaderscompanion.verify;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.client.LensProbe;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;

/**
 * -PdevScene=lensride: drops on the screen while riding (the user: in a speed boat they don't fly outward from the middle).
 * A track of blue ice in the air with walls, a boat on it (-PdevBoat, minecraft:oak_boat by default), the forward key held:
 * every second a log line with how the camera moved from frame to frame and what that is to the drops, and every half
 * second a shot "shaderscompanion-lens-&lt;-PdevTag&gt;-&lt;what&gt;-NN.png", with fresh drops at the start of each part: at rest, on
 * the ice (it gets faster all the way), then in water (a boat's 8 blocks a second), then flying, after a teleport, and moved
 * at 100 blocks a second from one tick to the next, the camera once a tick.
 */
final class LensScene {
    private record Step(int ticks, Runnable action) {
    }

    private static final int Y = 150;
    private static final int LENGTH = 400;
    private static final List<Step> steps = new ArrayList<>();
    private static int next;
    private static int waited;
    private static int ox;
    private static int oz;
    private static boolean drive;

    private LensScene() {
    }

    private static void command(String text, Object... values) {
        Minecraft.getInstance().player.connection.sendCommand(String.format(Locale.ROOT, text, values));
    }

    private static void then(int wait, Runnable action) {
        steps.add(new Step(wait, action));
    }

    /** Fresh drops, then for some half seconds a shot each and a log line each second. */
    private static void part(String name, int halves) {
        then(1, () -> {
            LensProbe.since();
            LensProbe.drops();
        });
        for (int i = 0; i < halves; i++) {
            int number = i;
            then(10, () -> {
                Minecraft mc = Minecraft.getInstance();
                Screenshot.grab(mc.gameDirectory, String.format("shaderscompanion-lens-%s-%s-%02d.png", System.getProperty("shaderscompanion.devTag", "run"), name, number),
                        mc.getMainRenderTarget(), message -> { });
                if (number % 2 == 1) {
                    ShadersCompanion.LOGGER.info("Shaders Companion dev run, lens {}: {}", name, LensProbe.since());
                }
            });
        }
    }

    private static void lane(int x, String floor) {
        // (A fill only reaches loaded chunks: laid from where the player stands, so this is done from two places)
        for (int z = 0; z < LENGTH; z += 100) {
            command("fill %d %d %d %d %d %d minecraft:stone", ox + x - 3, Y - 2, oz + z, ox + x + 3, Y, oz + z + 99);
            command("fill %d %d %d %d %d %d minecraft:%s", ox + x - 2, Y - 1, oz + z, ox + x + 2, Y - 1, oz + z + 99, floor);
            command("fill %d %d %d %d %d %d minecraft:air", ox + x - 2, Y, oz + z, ox + x + 2, Y, oz + z + 99);
        }
    }

    private static void ride(int x, String boat) {
        then(5, () -> command("tp @s %d %d %d 0 0", ox + x, Y + 1, oz + 4));
        then(60, () -> command("summon %s %d %d %d {Tags:[\"lens\"],Rotation:[0f,0f],Energy:100000}", boat, ox + x, Y, oz + 6));
        then(10, () -> command("ride @s mount @e[tag=lens,limit=1,sort=nearest]"));
        then(20, () -> drive = true);
    }

    static void start(Minecraft mc) {
        mc.options.hideGui = true;
        mc.player.getAbilities().flying = true;
        mc.player.onUpdateAbilities();
        ox = (int) Math.floor(mc.player.getX());
        oz = (int) Math.floor(mc.player.getZ());
        String boat = System.getProperty("shaderscompanion.devBoat", "minecraft:oak_boat");
        for (String text : new String[]{"gamerule doDaylightCycle false", "gamerule doWeatherCycle false", "gamerule doMobSpawning false", "weather clear", "time set 6000"}) {
            command(text);
        }
        for (int at = 0; at <= LENGTH; at += 80) {
            int z = at;
            then(at == 0 ? 0 : 60, () -> command("tp @s %d %d %d 0 0", ox, Y + 20, oz + z));
            then(60, () -> {
                lane(0, "blue_ice");
                lane(12, "water");
            });
        }
        then(1, LensProbe::start);
        then(5, () -> command("tp @s %d %d %d 0 0", ox, Y + 1, oz + 4));
        then(60, () -> {
        });
        part("rest", 4);
        ride(0, boat);
        part("ice", 16);
        then(1, () -> {
            drive = false;
            command("ride @s dismount");
            command("kill @e[tag=lens]");
        });
        ride(12, boat);
        part("water", 12);
        then(1, () -> {
            drive = false;
            command("ride @s dismount");
            command("kill @e[tag=lens]");
        });
        then(20, () -> command("tp @s %d %d %d 0 0", ox, Y + 30, oz));
        then(40, () -> LensProbe.drops());
        then(10, () -> command("tp @s ~60 ~ ~60"));
        then(5, () -> ShadersCompanion.LOGGER.info("Shaders Companion dev run, lens teleport (60 blocks each way; the drops must stay): {}", LensProbe.since()));
        then(20, LensProbe::since);
        for (int i = 0; i < 20; i++) {
            then(1, () -> {
                mc.player.setPos(mc.player.getX(), mc.player.getY(), mc.player.getZ() + 5.0);
                mc.player.setOldPosAndRot();
            });
        }
        then(0, () -> ShadersCompanion.LOGGER.info("Shaders Companion dev run, lens sudden start (100 blocks a second): {}", LensProbe.since()));
    }

    /** A tick of the scene; true when it is done. */
    static boolean tick(Minecraft mc) {
        if (mc.player == null) {
            return false;
        }
        mc.options.keyUp.setDown(drive);
        if (!drive) {
            mc.player.setDeltaMovement(0.0, 0.0, 0.0);
        }
        mc.player.setYRot(0.0F);
        mc.player.yRotO = 0.0F;
        mc.player.setXRot(0.0F);
        mc.player.xRotO = 0.0F;
        waited++;
        while (next < steps.size() && waited >= steps.get(next).ticks) {
            steps.get(next++).action.run();
            waited = 0;
        }
        return next >= steps.size() && waited >= 20;
    }
}
