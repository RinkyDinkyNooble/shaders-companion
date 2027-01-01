package com.rinkynooble.shaderscompanion.verify;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.api.ShadersCompanionLights;
import com.rinkynooble.shaderscompanion.client.DebugOverlay;
import com.rinkynooble.shaderscompanion.client.lamps.Lamp;
import com.rinkynooble.shaderscompanion.client.lamps.Lamps;
import com.rinkynooble.shaderscompanion.client.view.CubeView;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.irisshaders.iris.Iris;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.world.phys.Vec3;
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
 * <li>{@code hand=true}: with the hand and the HUD, which are hidden otherwise; {@code camera=back}: from behind the player;
 * {@code camera=x,y,z,yaw,pitch}: from a camera that stands there, outside the player (Forge)</li>
 * <li>{@code opt=NAME:VALUE,...}: pack options from this view on; {@code cmd=a_command}: a command before the view</li>
 * </ul>
 * A line "+N command" is the command N ticks after the first shot of the view above it; "shoot" pulls the trigger of the TaCZ
 * gun in the hand; "lamp x y z dirX dirY dirZ angle reach" puts up a light, as another mod hands it over, in place
 * of the one before, "lamp own" one that follows the player where the lamp of the last view through their own eyes was, and "lamp off" takes it away;
 * "player name x y z yaw pitch" puts another player on the server or moves them, "player name off" lets them leave (Forge 1.20.1). # starts a comment. The shots are
 * "shaderscompanion-&lt;-PdevTag&gt;-&lt;view&gt;-&lt;sNN still, mNNN moving, zNN after&gt;.png". {@code -PdevProfile} logs the
 * passes' times at each first shot. GL errors are counted in every run.
 * {@code -PdevStay}: after the last view the game stays open, and whoever sits there walks around in it.
 * <p>
 * The same for every Minecraft version and loader: what differs between versions is in {@link DevCalls}, and each
 * loader's dev events call {@link #clientTick} and {@link #frame}.
 */
public final class DevRun {
    private static final String VIEWS = System.getProperty("shaderscompanion.devViews", "");
    private static final String WORLD = System.getProperty("shaderscompanion.devWorld", "");
    private static final String TAG = System.getProperty("shaderscompanion.devTag", "run");
    private static final int FOV = Integer.getInteger("shaderscompanion.devFov", 0);
    private static final boolean STAY = Boolean.getBoolean("shaderscompanion.devStay");
    /** Frames the mod has drawn before the first view, and ticks in the world after which a run in which it never draws ends. */
    private static final int START_FRAME = 60;
    private static final int IDLE_TICKS = 600;
    /** Runs one of the mod's own commands; false when the loader leaves that to {@code sendCommand} (set by the loader's dev events). */
    public static Predicate<String> clientCommand = text -> false;
    /** Puts other players on the server, by the words after "player" (set by the loader's dev events). */
    public static Consumer<String[]> otherPlayer = words -> ShadersCompanion.LOGGER.error("Shaders Companion dev run: no other players here");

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
        boolean hand;
        boolean back;
        double[] outside;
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
    private static final List<ShadersCompanionLights.Light> lamps = new ArrayList<>();
    private static boolean opened;
    private static boolean running;
    private static boolean done;
    private static int worldTicks;
    private static int view;
    private static int tick;
    private static int fovBefore = -1;
    private static int glErrors;
    /** The lamp before the player's own eyes in the last view from there: its place and its direction, each to the right, up and ahead. */
    private static double[] ownLamp;

    private DevRun() {
    }

    /** The title screen is there: the world of the views is opened. */
    private static void open(Minecraft mc) {
        opened = true;
        if (!read(Path.of(VIEWS)) || !mc.getLevelSource().levelExists(WORLD)) {
            ShadersCompanion.LOGGER.error("Shaders Companion dev run: no views in {} or no world {} in saves, nothing done", VIEWS, WORLD);
            DevCalls.later(mc::stop);
            return;
        }
        if (FOV > 0) {
            fovBefore = mc.options.fov().get();
            mc.options.fov().set(FOV);
        }
        DevCalls.later(() -> DevCalls.openWorld(WORLD));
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
                case "hand" -> v.hand = Boolean.parseBoolean(value);
                case "camera" -> {
                    v.back = true;
                    v.outside = value.equals("back") ? null : numbers(value, 5);
                }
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

    /** A frame starts, or has ended. */
    public static void frame(boolean starts) {
        if (!running || done) {
            return;
        }
        if (starts) {
            aim(Minecraft.getInstance(), DevCalls.partialTick());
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

    /** Where the camera stands now, and its yaw and pitch, if it is outside the player; else null. */
    public static double[] outside() {
        return running && !done && view < views.size() ? views.get(view).outside : null;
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

    /** The client's tick has ended. */
    public static void clientTick() {
        Minecraft mc = Minecraft.getInstance();
        if (VIEWS.isEmpty() || done) {
            return;
        }
        if (!opened && DevCalls.screen() instanceof TitleScreen) {
            open(mc);
        }
        if (mc.player == null) {
            return;
        }
        if (!running) {
            if (CubeView.framesDrawn() >= START_FRAME) {
                running = true;
                DevCalls.hideGui(true);
                command(mc, "gamemode creative");
                for (String rule : DevCalls.STILL) {
                    command(mc, "gamerule " + rule + " false");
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
        if (after <= 0 || v.to == null) {
            // (a key pressed in the run's window would carry the player away)
            mc.player.setPos(v.x, v.y, v.z);
        }
        for (Later later : v.later) {
            if (later.tick == after) {
                command(mc, later.command);
            }
        }
        if (after == 0) {
            shot(v, "s00");
            ShadersCompanion.LOGGER.info("Shaders Companion dev run, view {}: {}", v.name, String.join(" | ", DebugOverlay.statusLines()));
            PassProfiler.log(v.name);
            logLamps(mc, v);
        }
        int moving = v.moving();
        if (after > 0 && after <= moving) {
            if (v.to != null) {
                double share = Math.min(1.0, after / v.to[3]);
                mc.player.setPos(v.x + (v.to[0] - v.x) * share, v.y + (v.to[1] - v.y) * share, v.z + (v.to[2] - v.z) * share);
            }
            if (after % v.film == 0) {
                shot(v, String.format(Locale.ROOT, "m%03d", after));
            }
        } else if (after > moving && after <= moving + v.after) {
            shot(v, String.format(Locale.ROOT, "z%02d", after - moving));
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
        DevCalls.hideGui(!v.hand);
        Minecraft.getInstance().options.setCameraType(v.back ? CameraType.THIRD_PERSON_BACK : CameraType.FIRST_PERSON);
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
        if (text.equals("shoot")) {
            shoot(mc);
            return;
        }
        if (text.startsWith("player ")) {
            otherPlayer.accept(text.substring(7).split(" "));
            return;
        }
        if (text.startsWith("lamp ")) {
            lamp(text.substring(5));
            return;
        }
        if (!text.startsWith("shaderscompanion ") || !clientCommand.test(text)) {
            mc.player.connection.sendCommand(text);
        }
    }

    /** A light of the run's own, through the way other mods have ({@link ShadersCompanionLights}); its bright middle is half as wide. */
    private static void lamp(String text) {
        lamps.clear();
        if (text.equals("own")) {
            ShadersCompanionLights.register("dev:lamps", DevRun::followingLamp);
            return;
        }
        if (!text.equals("off")) {
            double[] n = numbers(text.replace(' ', ','), 8);
            lamps.add(ShadersCompanionLights.cone("dev:lamp", n[0], n[1], n[2], n[3], n[4], n[5], (float) n[6], (float) n[6] / 2, (float) n[7], 0xFFF2BF, 1));
        }
        ShadersCompanionLights.register("dev:lamps", partialTick -> List.copyOf(lamps));
    }

    /** Where the lamps are, from the player's eyes. */
    private static void logLamps(Minecraft mc, View v) {
        try {
            Field field = Lamps.class.getDeclaredField("shining");
            field.setAccessible(true);
            Vec3[] axes = axes(mc.player, 1.0F);
            Vec3 eye = mc.player.getEyePosition(1.0F);
            for (Object one : (List<?>) field.get(null)) {
                Lamp lamp = ((Lamps.Shining) one).lamp();
                Vec3 place = new Vec3(lamp.x(), lamp.y(), lamp.z()).subtract(eye);
                Vec3 way = new Vec3(lamp.dx(), lamp.dy(), lamp.dz());
                double[] at = new double[6];
                for (int i = 0; i < 3; i++) {
                    at[i] = place.dot(axes[i]);
                    at[i + 3] = way.dot(axes[i]);
                }
                if (lamp.held()) {
                    ownLamp = at;
                }
                ShadersCompanion.LOGGER.info("Shaders Companion dev run, view {}: lamp {} from the eyes: right {} up {} ahead {}, way {} {} {}", v.name, lamp.id(), (float) at[0],
                        (float) at[1], (float) at[2], (float) at[3], (float) at[4], (float) at[5]);
            }
        } catch (ReflectiveOperationException e) {
            ShadersCompanion.LOGGER.error("Shaders Companion dev run: no lamps to log", e);
        }
    }

    /** The player's right, up and ahead. */
    private static Vec3[] axes(LocalPlayer player, float partialTick) {
        Vec3 ahead = player.getViewVector(partialTick);
        Vec3 up = player.getUpVector(partialTick);
        return new Vec3[] {ahead.cross(up), up, ahead};
    }

    private static List<ShadersCompanionLights.Light> followingLamp(float partialTick) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null || ownLamp == null) {
            return List.of();
        }
        Vec3[] axes = axes(player, partialTick);
        Vec3 at = player.getEyePosition(partialTick);
        Vec3 way = Vec3.ZERO;
        for (int i = 0; i < 3; i++) {
            at = at.add(axes[i].scale(ownLamp[i]));
            way = way.add(axes[i].scale(ownLamp[i + 3]));
        }
        return List.of(ShadersCompanionLights.cone("dev:own", at.x, at.y, at.z, way.x, way.y, way.z, 14.0F, 6.0F, 96.0F, 0xFFF2BF, 1));
    }

    /** As TaCZ does it for the mouse; by name, as only one version's runs have TaCZ. */
    private static void shoot(Minecraft mc) {
        try {
            Class<?> guns = Class.forName("com.tacz.guns.api.client.gameplay.IClientPlayerGunOperator");
            Object gun = guns.getMethod("fromLocalPlayer", LocalPlayer.class).invoke(null, mc.player);
            ShadersCompanion.LOGGER.info("Shaders Companion dev run: shoot: {}", guns.getMethod("shoot").invoke(gun));
        } catch (ReflectiveOperationException e) {
            ShadersCompanion.LOGGER.error("Shaders Companion dev run: no shot", e);
        }
    }

    private static void shot(View v, String moment) {
        DevCalls.shot("shaderscompanion-" + TAG + "-" + v.name + "-" + moment + ".png");
    }

    private static void finish(Minecraft mc) {
        done = true;
        if (STAY && mc.player != null) {
            ShadersCompanion.LOGGER.info("Shaders Companion dev run: {} views, {} GL errors; the game stays open", views.size(), glErrors);
            DevCalls.hideGui(false);
            mc.player.getAbilities().flying = false;
            mc.player.onUpdateAbilities();
            return;
        }
        if (fovBefore >= 0) {
            mc.options.fov().set(fovBefore);
        }
        ShadersCompanion.LOGGER.info("Shaders Companion dev run done: {} of {} views, {} GL errors", Math.min(view, views.size()), views.size(), glErrors);
        mc.stop();
    }
}
