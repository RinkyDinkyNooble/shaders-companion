package com.rinkynooble.shaderscompanion.verify;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.client.DebugOverlay;
import com.rinkynooble.shaderscompanion.client.Fog;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * -PdevScene=fog (world-space fog, research/fog/PLAN.md): a lawn at the spawn with a stone hill on it, a tunnel 40 blocks
 * into the hill, a room with a glass roof, an oak door and a lantern on a post before it, the same room with a hole of one
 * block in its wall and with a window of fences (blocks that don't fill their place) instead; then the views of {@link #VIEWS}
 * in turn, each a shot "shaderscompanion-fog-&lt;-PdevTag&gt;-&lt;view&gt;.png" after {@link #SETTLE} ticks. With -PdevToggle (COMPANION_FOG)
 * each view is taken off and on. -PdevFogViews picks views by name. The same place seen from inside the tunnel and from
 * before it must hold the same fog; the closed room must be clear, and fill a little once its door is open; the hole and the
 * fences may let in a wisp, not more.
 */
final class FogScene {
    private static final int SETTLE = 140;

    /** A view: where (from the scene's origin, or with world true in the world), which way, the time of day, the room's door. */
    private record View(String name, double x, double y, double z, float yaw, float pitch, int time, boolean door, boolean world) {
    }

    private static final List<View> VIEWS = List.of(
            new View("lawn", 0, 1, -30, 0, 0, 23700, false, false),
            new View("cave-outside", 0, 1, 12, 0, 0, 23700, false, false),
            new View("cave-mouth", 0, 1, 25, 0, 0, 23700, false, false),
            new View("cave-inside", 0, 1, 38, 180, 0, 23700, false, false),
            new View("cave-deep", 0, 1, 58, 180, 0, 23700, false, false),
            new View("room-closed", -30, 1, 8, 180, 0, 23700, false, false),
            new View("room-open", -30, 1, 8, 180, 0, 23700, true, false),
            new View("room-gap", 30, 1, 11, 180, 0, 23700, false, false),
            new View("room-frames", 30, 1, 28, 180, 0, 23700, false, false),
            new View("lantern", -24, 1, -12, 45, 0, 18000, false, false),
            new View("noon", 0, 1, -30, 0, 0, 6000, false, false),
            // In a boat that faces 45 degrees off the view, then in a chest boat: with a rule for minecraft:boat alone in the
            // config's vehicles, only the first is clear inside (a long clear shape shows which way it lies from outside)
            new View("cabin-in-boat", 0, 1, -30, 0, 0, 6000, false, false),
            new View("cabin-in-chest_boat", 0, 1, -30, 0, 0, 6000, false, false),
            new View("cabin-out-boat", 0, 1, -30, 0, 50, 6000, false, false),
            new View("cabin-out-chest_boat", 0, 1, -30, 0, 50, 6000, false, false),
            new View("land-dawn", -544, 186, -320, 270, 10, 23700, false, true),
            new View("land-night", -544, 186, -320, 270, 10, 18000, false, true),
            new View("land-noon", -544, 186, -320, 270, 10, 6000, false, true));

    private static List<View> views;
    private static int view;
    private static int round;
    private static int tick;
    private static double originX;
    private static double originZ;
    private static int ground;

    private FogScene() {
    }

    private static void command(Minecraft mc, String text, Object... values) {
        mc.player.connection.sendCommand(String.format(Locale.ROOT, text, values));
    }

    static void start(Minecraft mc) {
        String wanted = System.getProperty("shaderscompanion.devFogViews", "");
        views = wanted.isEmpty() ? VIEWS.stream().filter(v -> !v.name.startsWith("cabin-")).toList() : VIEWS.stream().filter(v -> List.of(wanted.split(",")).contains(v.name)).toList();
        mc.options.hideGui = true;
        originX = Math.floor(mc.player.getX()) + 0.5;
        originZ = Math.floor(mc.player.getZ()) + 0.5;
        IntegratedServer server = mc.getSingleplayerServer();
        ground = Math.max(64, server.overworld().getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, (int) Math.floor(originX), (int) Math.floor(originZ)));
        for (String text : new String[]{"gamerule doDaylightCycle false", "gamerule doWeatherCycle false", "gamerule doMobSpawning false", "weather clear"}) {
            command(mc, text);
        }
        // The lawn, its air cleared in layers (a fill takes 32768 blocks at most)
        fill(mc, -45, -4, -40, 45, -2, 70, "dirt");
        fill(mc, -45, -1, -40, 45, -1, 70, "grass_block");
        for (int y = 0; y < 27; y += 3) {
            fill(mc, -45, y, -40, 45, y + 2, 70, "air");
        }
        // The hill, its tunnel (3 wide, 3 high, 40 long), the room
        fill(mc, -15, 0, 27, 15, 18, 69, "stone");
        fill(mc, -1, 0, 27, 1, 2, 66, "air");
        fill(mc, -35, 0, 3, -25, 5, 13, "spruce_planks");
        fill(mc, -34, 0, 4, -26, 4, 12, "air");
        fill(mc, -34, 5, 4, -26, 5, 12, "glass");
        for (int z : new int[]{3, 20}) {
            fill(mc, 25, 0, z, 35, 5, z + 10, "spruce_planks");
            fill(mc, 26, 0, z + 1, 34, 4, z + 9, "air");
            fill(mc, 26, 5, z + 1, 34, 5, z + 9, "glass");
        }
        block(mc, 30, 1, 3, "air");
        fill(mc, 28, 1, 20, 32, 3, 20, "oak_fence[east=true,west=true]");
        door(mc, false);
        block(mc, -27, 0, -8, "oak_fence");
        block(mc, -27, 1, -8, "oak_fence");
        block(mc, -27, 2, -8, "lantern");
        ShadersCompanion.LOGGER.info("Shaders Companion dev run: built the fog scene at {}, {}, {} ({} views)", originX, ground, originZ, views.size());
    }

    private static void fill(Minecraft mc, int x0, int y0, int z0, int x1, int y1, int z1, String what) {
        command(mc, "fill %d %d %d %d %d %d minecraft:%s", at(originX, x0), ground + y0, at(originZ, z0), at(originX, x1), ground + y1, at(originZ, z1), what);
    }

    private static void block(Minecraft mc, int x, int y, int z, String what) {
        command(mc, "setblock %d %d %d minecraft:%s", at(originX, x), ground + y, at(originZ, z), what);
    }

    private static int at(double origin, int offset) {
        return (int) Math.floor(origin) + offset;
    }

    private static void door(Minecraft mc, boolean open) {
        block(mc, -30, 0, 3, "air");
        block(mc, -30, 1, 3, "air");
        block(mc, -30, 0, 3, "oak_door[facing=south,half=lower,open=" + open + "]");
        block(mc, -30, 1, 3, "oak_door[facing=south,half=upper,open=" + open + "]");
    }

    /** A tick of the scene; true when the last view is done. */
    static boolean tick(Minecraft mc, int rounds) {
        if (mc.player == null) {
            return false;
        }
        if (view == views.size()) {
            ShadersCompanion.LOGGER.info("Shaders Companion dev run, fog done: {}", String.join(" | ", DebugOverlay.statusLines()));
            try {
                ShadersCompanion.LOGGER.info("Shaders Companion dev run, fog map dumped as {}", Fog.dump());
            } catch (java.io.IOException e) {
                ShadersCompanion.LOGGER.error("Shaders Companion dev run: the fog map's dump failed", e);
            }
            return true;
        }
        View v = views.get(view);
        int t = tick++;
        if (t == 0) {
            if (rounds > 1) {
                DevRun.setPackRound(round);
            }
            mc.player.getAbilities().flying = true;
            mc.player.onUpdateAbilities();
            command(mc, "time set %d", v.time);
            door(mc, v.door);
            command(mc, "tp @s %.2f %.2f %.2f %.1f %.1f", v.world ? v.x : originX + v.x, v.world ? v.y : ground - 1 + v.y, v.world ? v.z : originZ + v.z, v.yaw, v.pitch);
            return false;
        }
        if (v.name.startsWith("cabin-") && t == 20) {
            command(mc, "execute at @s run summon minecraft:%s ~ ~ ~ {Tags:[\"cabin\"],Rotation:[45f,0f]}", v.name.substring(v.name.lastIndexOf('-') + 1));
            command(mc, "ride @s mount @e[tag=cabin,limit=1]");
            mc.options.setCameraType(v.name.startsWith("cabin-out") ? CameraType.THIRD_PERSON_BACK : CameraType.FIRST_PERSON);
        }
        mc.player.setYRot(v.yaw);
        mc.player.yRotO = v.yaw;
        mc.player.setXRot(v.pitch);
        mc.player.xRotO = v.pitch;
        mc.player.setDeltaMovement(0.0, 0.0, 0.0);
        if (t == (v.world ? 3 * SETTLE : SETTLE)) {
            String label = rounds > 1 ? "-" + DevRun.roundLabel(round) : "";
            Screenshot.grab(mc.gameDirectory, "shaderscompanion-fog-" + System.getProperty("shaderscompanion.devTag", "run") + "-" + v.name + label + ".png",
                    mc.getMainRenderTarget(), message -> { });
            ShadersCompanion.LOGGER.info("Shaders Companion dev run, fog {}{}: {} | {} | timing {}", v.name, label, Fog.here(), Fog.status(), DevRun.frameTiming());
            if (v.name.startsWith("cabin-")) {
                command(mc, "ride @s dismount");
                command(mc, "kill @e[tag=cabin]");
                mc.options.setCameraType(CameraType.FIRST_PERSON);
            }
            tick = 0;
            if (++round >= rounds) {
                round = 0;
                view++;
            }
        }
        return false;
    }
}
