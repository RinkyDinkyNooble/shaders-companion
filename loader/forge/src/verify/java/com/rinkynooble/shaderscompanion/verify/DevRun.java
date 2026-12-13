package com.rinkynooble.shaderscompanion.verify;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.client.CubeView;
import com.rinkynooble.shaderscompanion.client.DebugOverlay;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.irisshaders.iris.Iris;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.server.IntegratedServer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.ClientCommandHandler;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.opengl.GL11C;

/**
 * The dev client's one check, never shipped: it films places and movements in a copy of a real world, then quits.
 * <p>
 * {@code -PdevWorld=<a folder in run/saves> -PdevViews=<file>}. A line of the file is a view, "name x y z yaw pitch
 * [key=value ...]" with the feet's position:
 * <ul>
 * <li>{@code settle=200}: ticks before its first shot; {@code time=6000}; {@code weather=clear|rain|thunder};
 * {@code clock=T}: the world's age, so clouds and fog banks stand where they stood in another run</li>
 * <li>{@code to=x,y,z,ticks}: then the camera goes there at an even speed; {@code turn=yaw,pitch,ticks}: and turns there,
 * every frame a little; {@code film=N}: a shot every N ticks meanwhile (3). Both at once make a flight with a turn.
 * {@code after=N}: N more shots on the ticks after the movement, where trails and late light show</li>
 * <li>{@code opt=NAME:VALUE,...}: pack options from this view on; {@code cmd=a_command}: a command before the view</li>
 * </ul>
 * A line "+N command" is the command N ticks after the first shot of the view above it. # starts a comment. The shots are
 * "shaderscompanion-&lt;-PdevTag&gt;-&lt;view&gt;-&lt;sNN still, mNNN moving, zNN after&gt;.png". {@code -PdevProfile} logs the
 * passes' times at each first shot. GL errors are counted in every run.
 */
@Mod.EventBusSubscriber(modid = ShadersCompanion.MOD_ID, value = Dist.CLIENT)
public final class DevRun {
    private static final String VIEWS = System.getProperty("shaderscompanion.devViews", "");
    private static final String WORLD = System.getProperty("shaderscompanion.devWorld", "");
    private static final String TAG = System.getProperty("shaderscompanion.devTag", "run");
    private static final int FOV = Integer.getInteger("shaderscompanion.devFov", 0);
    /** Frames the mod has drawn before the first view, and ticks in the world after which a run in which it never draws ends. */
    private static final int START_FRAME = 60;
    private static final int IDLE_TICKS = 600;

    private static final class View {
        String name;
        double x;
        double y;
        double z;
        float yaw;
        float pitch;
        int settle = 200;
        int time = 6000;
        String weather = "clear";
        long clock = -1;
        double[] to;
        double[] turn;
        int film = 3;
        int after;
        String options;
        String command;
        final List<Later> later = new ArrayList<>();

        int moving() {
            return (int) Math.max(to == null ? 0 : to[3], turn == null ? 0 : turn[2]);
        }
    }

    private record Later(int tick, String command) {
    }

    private static final List<View> views = new ArrayList<>();
    private static boolean opened;
    private static boolean running;
    private static boolean done;
    private static int worldTicks;
    private static int view;
    private static int tick;
    private static int fovBefore = -1;
    private static int glErrors;

    private DevRun() {
    }

    @SubscribeEvent
    public static void onScreenOpening(ScreenEvent.Opening event) {
        if (VIEWS.isEmpty() || opened || !(event.getNewScreen() instanceof TitleScreen)) {
            return;
        }
        opened = true;
        Minecraft mc = Minecraft.getInstance();
        if (!read(Path.of(VIEWS)) || !mc.getLevelSource().levelExists(WORLD)) {
            ShadersCompanion.LOGGER.error("Shaders Companion dev run: no views in {} or no world {} in saves, nothing done", VIEWS, WORLD);
            mc.tell(mc::stop);
            return;
        }
        if (FOV > 0) {
            fovBefore = mc.options.fov().get();
            mc.options.fov().set(FOV);
        }
        mc.tell(() -> mc.createWorldOpenFlows().loadLevel(new TitleScreen(), WORLD));
    }

    private static boolean read(Path file) {
        try {
            for (String line : Files.readAllLines(file)) {
                String text = line.strip();
                if (text.matches("\\+\\d+ .*")) {
                    int space = text.indexOf(' ');
                    views.get(views.size() - 1).later.add(new Later(Integer.parseInt(text.substring(1, space)), text.substring(space + 1)));
                } else if (!text.isEmpty() && !text.startsWith("#")) {
                    views.add(read(text.split("\\s+")));
                }
            }
        } catch (IOException e) {
            ShadersCompanion.LOGGER.error("Shaders Companion dev run: {} can't be read", file.toAbsolutePath(), e);
        }
        return !views.isEmpty();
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
                case "settle" -> v.settle = Integer.parseInt(value);
                case "time" -> v.time = Integer.parseInt(value);
                case "weather" -> v.weather = value;
                case "clock" -> v.clock = Long.parseLong(value);
                case "to" -> v.to = numbers(value, 4);
                case "turn" -> v.turn = numbers(value, 3);
                case "film" -> v.film = Integer.parseInt(value);
                case "after" -> v.after = Integer.parseInt(value);
                case "opt" -> v.options = value;
                case "cmd" -> v.command = value.replace('_', ' ');
                default -> throw new IllegalArgumentException(words[i]);
            }
        }
        return v;
    }

    private static double[] numbers(String text, int count) {
        String[] parts = text.split(",");
        if (parts.length != count) {
            throw new IllegalArgumentException(text + ": " + count + " numbers expected");
        }
        double[] values = new double[count];
        for (int i = 0; i < count; i++) {
            values[i] = Double.parseDouble(parts[i]);
        }
        return values;
    }

    @SubscribeEvent
    public static void onRenderTick(TickEvent.RenderTickEvent event) {
        if (!running || done) {
            return;
        }
        if (event.phase == TickEvent.Phase.START) {
            aim(Minecraft.getInstance(), event.renderTickTime);
            PassProfiler.beginFrame();
        } else {
            PassProfiler.endFrame();
            for (int error = GL11C.glGetError(); error != 0; error = GL11C.glGetError()) {
                if (glErrors++ < 20) {
                    ShadersCompanion.LOGGER.error("Shaders Companion dev run: GL error {}", Integer.toHexString(error));
                }
            }
        }
    }

    /** The view's direction at this moment between two ticks. */
    private static void aim(Minecraft mc, float partialTick) {
        if (mc.player == null || view >= views.size()) {
            return;
        }
        View v = views.get(view);
        float yaw = v.yaw;
        float pitch = v.pitch;
        if (v.turn != null) {
            double share = Math.min(1.0, Math.max(0.0, (tick - 1 + partialTick - v.settle) / v.turn[2]));
            yaw += (float) ((v.turn[0] - v.yaw) * share);
            pitch += (float) ((v.turn[1] - v.pitch) * share);
        }
        mc.player.setYRot(yaw);
        mc.player.yRotO = yaw;
        mc.player.setXRot(pitch);
        mc.player.xRotO = pitch;
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        Minecraft mc = Minecraft.getInstance();
        if (VIEWS.isEmpty() || done || event.phase != TickEvent.Phase.END || mc.player == null) {
            return;
        }
        if (!running) {
            if (CubeView.framesDrawn() >= START_FRAME) {
                running = true;
                mc.options.hideGui = true;
                for (String text : new String[]{"gamemode creative", "gamerule doDaylightCycle false", "gamerule doWeatherCycle false", "gamerule doMobSpawning false"}) {
                    command(mc, text);
                }
            } else if (++worldTicks > IDLE_TICKS) {
                ShadersCompanion.LOGGER.error("Shaders Companion dev run: the mod never drew: {}", String.join(" | ", DebugOverlay.statusLines()));
                finish(mc);
            }
            return;
        }
        if (view >= views.size()) {
            if (tick++ > 20) {
                finish(mc);
            }
            return;
        }
        step(mc, views.get(view), tick++);
    }

    private static void step(Minecraft mc, View v, int t) {
        mc.player.getAbilities().flying = true;
        mc.player.setDeltaMovement(0.0, 0.0, 0.0);
        if (t == 0) {
            begin(mc, v);
            return;
        }
        int after = t - v.settle;
        for (Later later : v.later) {
            if (later.tick == after) {
                command(mc, later.command);
            }
        }
        if (after == 0) {
            shot(mc, v, "s00");
            ShadersCompanion.LOGGER.info("Shaders Companion dev run, view {}: {}", v.name, String.join(" | ", DebugOverlay.statusLines()));
            PassProfiler.log(v.name);
        }
        int moving = v.moving();
        if (after > 0 && after <= moving) {
            if (v.to != null) {
                double share = Math.min(1.0, after / v.to[3]);
                mc.player.setPos(v.x + (v.to[0] - v.x) * share, v.y + (v.to[1] - v.y) * share, v.z + (v.to[2] - v.z) * share);
            }
            if (after % v.film == 0) {
                shot(mc, v, String.format(Locale.ROOT, "m%03d", after));
            }
        } else if (after > moving && after <= moving + v.after) {
            shot(mc, v, String.format(Locale.ROOT, "z%02d", after - moving));
        }
        int last = v.later.stream().mapToInt(Later::tick).max().orElse(0);
        if (after > Math.max(moving + v.after, last) + 2) {
            tick = 0;
            view++;
        }
    }

    private static void begin(Minecraft mc, View v) {
        if (v.options != null) {
            try {
                for (String option : v.options.split(",")) {
                    int colon = option.indexOf(':');
                    Iris.getShaderPackOptionQueue().put(option.substring(0, colon), option.substring(colon + 1));
                }
                Iris.reload();
            } catch (Exception e) {
                ShadersCompanion.LOGGER.error("Shaders Companion dev run: setting {} failed", v.options, e);
            }
        }
        IntegratedServer server = mc.getSingleplayerServer();
        if (v.clock >= 0 && server != null) {
            server.execute(() -> server.getWorldData().overworldData().setGameTime(v.clock));
        }
        mc.player.onUpdateAbilities();
        command(mc, "time set " + v.time);
        command(mc, "weather " + v.weather);
        if (v.command != null) {
            command(mc, v.command);
        }
        command(mc, String.format(Locale.ROOT, "tp @s %.2f %.2f %.2f %.1f %.1f", v.x, v.y, v.z, v.yaw, v.pitch));
    }

    /** A command as the player: the server's, or one of the mod's own. */
    private static void command(Minecraft mc, String text) {
        if (!text.startsWith("shaderscompanion ") || !ClientCommandHandler.runCommand(text)) {
            mc.player.connection.sendCommand(text);
        }
    }

    private static void shot(Minecraft mc, View v, String moment) {
        Screenshot.grab(mc.gameDirectory, "shaderscompanion-" + TAG + "-" + v.name + "-" + moment + ".png", mc.getMainRenderTarget(), message -> { });
    }

    private static void finish(Minecraft mc) {
        done = true;
        if (fovBefore >= 0) {
            mc.options.fov().set(fovBefore);
        }
        ShadersCompanion.LOGGER.info("Shaders Companion dev run done: {} of {} views, {} GL errors", Math.min(view, views.size()), views.size(), glErrors);
        mc.stop();
    }
}
