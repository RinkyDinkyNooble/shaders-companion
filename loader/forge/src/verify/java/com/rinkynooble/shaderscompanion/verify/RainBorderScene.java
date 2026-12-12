package com.rinkynooble.shaderscompanion.verify;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.client.DebugOverlay;
import com.rinkynooble.shaderscompanion.client.Fog;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * -PdevScene=rainborder: where a biome it never rains in (a desert, badlands, savanna) meets one it does, in the rain: the
 * rain must stand over the wet land wherever one looks from, and nothing may change all at once on the way across. The
 * border is the nearest straight one to the start, found in the world generator's biomes, or the one at -PdevBorderX and
 * -PdevBorderZ, crossed the way -PdevBorderYaw says (0 south, 90 west, 180 north, 270 east), from dry to wet.
 * <p>
 * Shots "shaderscompanion-rainborder-&lt;-PdevTag&gt;-&lt;view&gt;.png": "clear-" in dry weather, then in the rain (-PdevThunder:
 * a storm) from the dry side to the wet one and back, from 200 blocks up, then "cross-NN", a shot every 4 blocks from 40
 * blocks before the border to 40 past it, looking along it (dry on one side of the picture, wet on the other). Each logs
 * what the fog's textures hold there. With -PdevToggle all of it in rounds. -PdevRender is the render distance (8).
 */
final class RainBorderScene {
    private record Step(int ticks, Runnable action) {
    }

    private static final int CROSS = 40;
    private static final List<Step> steps = new ArrayList<>();
    private static int next;
    private static int waited;
    /** The border and the way across it, dry to wet (+1 or -1 along one axis); set on the server's thread, then read. */
    private static volatile int[] border;
    private static boolean planned;
    private static double ground;
    private static float yaw;
    private static float pitch;
    private static int crossing = -1;
    private static String crossLabel = "";
    private static int renderBefore;

    private RainBorderScene() {
    }

    private static void command(String text, Object... values) {
        Minecraft.getInstance().player.connection.sendCommand(String.format(Locale.ROOT, text, values));
    }

    private static void then(int wait, Runnable action) {
        steps.add(new Step(wait, action));
    }

    static void start(Minecraft mc) {
        renderBefore = mc.options.renderDistance().get();
        mc.options.renderDistance().set(Integer.getInteger("shaderscompanion.devRender", 8));
        mc.options.hideGui = true;
        for (String text : new String[]{"gamerule doDaylightCycle false", "gamerule doWeatherCycle false", "gamerule doMobSpawning false", "weather clear",
                "time set " + Integer.getInteger("shaderscompanion.devTime", 6000)}) {
            command(text);
        }
        IntegratedServer server = mc.getSingleplayerServer();
        int fromX = mc.player.getBlockX();
        int fromZ = mc.player.getBlockZ();
        server.execute(() -> {
            ServerLevel level = server.overworld();
            int[] found = null;
            if (System.getProperty("shaderscompanion.devBorderX") != null) {
                int way = Math.floorMod(Math.round(Integer.getInteger("shaderscompanion.devBorderYaw", 0) / 90.0F), 4);
                found = new int[]{Integer.getInteger("shaderscompanion.devBorderX"), Integer.getInteger("shaderscompanion.devBorderZ", 0),
                        way == 1 ? -1 : way == 3 ? 1 : 0, way == 0 ? 1 : way == 2 ? -1 : 0, 0};
            } else {
                found = find(level, fromX, fromZ);
            }
            if (found != null) {
                // The land around it made now, so its height is known
                level.getChunk(found[0] >> 4, found[1] >> 4, ChunkStatus.FULL);
                found[4] = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, found[0], found[1]);
                ShadersCompanion.LOGGER.info("Shaders Companion dev run, rainborder at {}, {}, {}: from {} to {} going {}, {}", found[0], found[4], found[1],
                        name(level, found[0] - 48 * found[2], found[1] - 48 * found[3]), name(level, found[0] + 48 * found[2], found[1] + 48 * found[3]), found[2], found[3]);
            } else {
                ShadersCompanion.LOGGER.error("Shaders Companion dev run, rainborder: no border found within 4,000 blocks");
                found = new int[0];
            }
            border = found;
        });
    }

    /** The surface's biome by the world generator, without making the chunk. */
    private static Biome biome(ServerLevel level, int x, int z) {
        return level.getUncachedNoiseBiome(x >> 2, 80 >> 2, z >> 2).value();
    }

    private static String name(ServerLevel level, int x, int z) {
        return level.getUncachedNoiseBiome(x >> 2, 80 >> 2, z >> 2).unwrapKey().map(key -> key.location().toString()).orElse("?");
    }

    /** The nearest place where 160 blocks of dry land meet 240 of wet land along an axis, the same 64 blocks to each side, or null. */
    private static int[] find(ServerLevel level, int fromX, int fromZ) {
        int[][] ways = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int ring = 0; ring <= 125; ring++) {
            for (int dz = -ring; dz <= ring; dz++) {
                for (int dx = -ring; dx <= ring; dx += Math.abs(dz) == ring ? 1 : Math.max(1, 2 * ring)) {
                    int x = fromX + dx * 32;
                    int z = fromZ + dz * 32;
                    if (biome(level, x, z).hasPrecipitation()) {
                        continue;
                    }
                    for (int[] way : ways) {
                        if (!biome(level, x + 32 * way[0], z + 32 * way[1]).hasPrecipitation()) {
                            continue;
                        }
                        boolean good = true;
                        for (int side = -64; side <= 64 && good; side += 64) {
                            for (int along = -160; along <= 272 && good; along += 24) {
                                if (along > -24 && along < 56) {
                                    continue;
                                }
                                good = biome(level, x + along * way[0] + side * way[1], z + along * way[1] + side * way[0]).hasPrecipitation() == along > 0;
                            }
                        }
                        if (!good) {
                            continue;
                        }
                        int at = 0;
                        while (at < 32 && !biome(level, x + at * way[0], z + at * way[1]).hasPrecipitation()) {
                            at += 4;
                        }
                        return new int[]{x + at * way[0], z + at * way[1], way[0], way[1], 0};
                    }
                }
            }
        }
        return null;
    }

    /** {@code along} blocks past the border (less than 0: before it), {@code high} over its ground, looking {@code turn} degrees off the way across. */
    private static void go(double along, double high, float turn, float down) {
        int[] b = border;
        yaw = (b[2] == 0 ? b[3] > 0 ? 0.0F : 180.0F : b[2] > 0 ? 270.0F : 90.0F) + turn;
        pitch = down;
        command("tp @s %.2f %.2f %.2f %.1f %.1f", b[0] + 0.5 + along * b[2], ground + high, b[1] + 0.5 + along * b[3], yaw, pitch);
    }

    private static void shot(String name, String label) {
        Minecraft mc = Minecraft.getInstance();
        Screenshot.grab(mc.gameDirectory, "shaderscompanion-rainborder-" + System.getProperty("shaderscompanion.devTag", "run") + "-" + name + label + ".png",
                mc.getMainRenderTarget(), message -> { });
        ShadersCompanion.LOGGER.info("Shaders Companion dev run, rainborder {}{}: {} | timing {}", name, label, Fog.here(), DevRun.frameTiming());
    }

    private static void view(String name, String label, double along, double high, float turn, float down, int settle) {
        then(5, () -> go(along, high, turn, down));
        then(settle, () -> shot(name, label));
    }

    private static void plan(Minecraft mc, int rounds) {
        ground = border[4];
        for (int r = 0; r < rounds; r++) {
            int round = r;
            String label = rounds > 1 ? "-" + DevRun.roundLabel(round) : "";
            if (rounds > 1) {
                then(1, () -> DevRun.setPackRound(round));
            }
            then(1, () -> command("weather clear"));
            view("clear-from-dry", label, -60, 6, 0, 3, r == 0 ? 500 : 300);
            view("clear-from-wet", label, 60, 6, 180, 3, r == 0 ? 300 : 140);
            then(1, () -> command(Boolean.getBoolean("shaderscompanion.devThunder") ? "weather thunder" : "weather rain"));
            // (The rain takes 5 seconds to come, the pack's wetness follows it)
            view("dry-to-wet", label, -60, 6, 0, 3, 500);
            view("dry-far-to-wet", label, -150, 12, 0, 3, 200);
            view("dry-away", label, -60, 6, 180, 3, 140);
            view("wet-to-dry", label, 60, 6, 180, 3, 200);
            view("wet-far-to-dry", label, 150, 12, 180, 3, 200);
            view("wet-away", label, 60, 6, 0, 3, 140);
            view("above-to-wet", label, -60, 200, 0, 20, 200);
            view("above-to-dry", label, 60, 200, 180, 20, 140);
            view("above-along", label, 0, 200, 90, 20, 140);
            then(5, () -> go(-CROSS, 6, 90, 3));
            then(140, () -> {
                crossLabel = label;
                crossing = 0;
            });
            then(2 * CROSS * 2 + 10, () -> {
                crossing = -1;
                if (round == rounds - 1) {
                    try {
                        ShadersCompanion.LOGGER.info("Shaders Companion dev run, rainborder maps dumped as {} (and -rain)", Fog.dump());
                    } catch (IOException e) {
                        ShadersCompanion.LOGGER.error("Shaders Companion dev run: the fog map's dump failed", e);
                    }
                    ShadersCompanion.LOGGER.info("Shaders Companion dev run, rainborder done: {}", String.join(" | ", DebugOverlay.statusLines()));
                }
            });
        }
    }

    /** A tick of the scene; true when it is done. */
    static boolean tick(Minecraft mc, int rounds) {
        if (mc.player == null || border == null) {
            return false;
        }
        if (border.length == 0) {
            return true;
        }
        if (!planned) {
            planned = true;
            plan(mc, rounds);
        }
        mc.player.getAbilities().flying = true;
        mc.player.setDeltaMovement(0.0, 0.0, 0.0);
        if (crossing >= 0 && crossing <= 2 * CROSS * 2) {
            // Half a block a tick, 10 blocks a second, held on the line
            double along = -CROSS + crossing * 0.5;
            mc.player.setPos(border[0] + 0.5 + along * border[2], ground + 6, border[1] + 0.5 + along * border[3]);
            if (crossing % 8 == 0) {
                shot(String.format("cross-%02d", crossing / 8), crossLabel);
            }
            crossing++;
        }
        mc.player.setYRot(yaw);
        mc.player.yRotO = yaw;
        mc.player.setXRot(pitch);
        mc.player.xRotO = pitch;
        waited++;
        while (next < steps.size() && waited >= steps.get(next).ticks) {
            steps.get(next++).action.run();
            waited = 0;
        }
        boolean done = next >= steps.size() && waited >= 20;
        if (done) {
            mc.options.renderDistance().set(renderBefore);
        }
        return done;
    }
}
