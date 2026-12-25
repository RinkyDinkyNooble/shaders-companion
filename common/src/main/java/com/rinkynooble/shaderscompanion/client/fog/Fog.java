package com.rinkynooble.shaderscompanion.client.fog;

import com.rinkynooble.shaderscompanion.client.game.ClientCalls;
import com.rinkynooble.shaderscompanion.client.hud.HudCanvas;
import com.rinkynooble.shaderscompanion.client.lattice.Lattice;
import com.rinkynooble.shaderscompanion.client.pack.Feature;
import com.rinkynooble.shaderscompanion.client.pack.TextureDemand;
import com.rinkynooble.shaderscompanion.client.pack.TextureNames;
import com.rinkynooble.shaderscompanion.client.settings.Config;
import com.rinkynooble.shaderscompanion.client.settings.LiveSettings;
import com.rinkynooble.shaderscompanion.client.world.AirSources;
import com.rinkynooble.shaderscompanion.client.world.WorldClock;
import com.rinkynooble.shaderscompanion.compat.LevelCalls;
import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * World-space fog (API.md, "Fog"): the mod keeps where fog is in the world, the shader pack draws and lights it. Textures
 * written only while the pack binds them: {@code fog_info} (the weather of the fog and the layers of its styles as they are
 * now, every frame, {@link FogInfo}), {@code fog_map} (where the land collects fog, which styles its biomes have and
 * whether it rains or snows there, {@link FogGround}), {@code fog_near} (outside air, sky light and lamp light around the
 * camera, {@link FogNear}) and, for a pack that asks for it, {@code fog_flow} (the air's movement around the camera,
 * {@link FogFlow}). Nothing in them depends on where the camera looks from, so the fog of a cave is the same seen from
 * inside and from outside. The settings are per dimension and biome ({@link FogConfig}); a dimension without a profile is
 * left to the pack (enabled 0). Wind and time of day follow the world, so every player sees the same, but for the flow's
 * eddies.
 */
public final class Fog {
    static final ExecutorService WORKER = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "Shaders Companion fog");
        thread.setDaemon(true);
        thread.setPriority(Thread.NORM_PRIORITY - 1);
        return thread;
    });

    static final TextureDemand demand = new TextureDemand();
    private static final Feature feature = new Feature("World-Space Fog", Config.FOG, demand, Fog::unlink);
    private static ClientLevel level;
    private static FogConfig.Profile profile;
    private static FogPlaces places;
    private static final LiveSettings<FogConfig> settings = new LiveSettings<>(FogConfig.FILE, FogConfig::notHere);
    private static FogWeather weather = new FogWeather();
    private static double millisAverage;

    private Fog() {
    }

    /** At the client's start. */
    public static void loadSettings() {
        FogConfig.FILE.load();
    }

    /** Names the textures for shader packs (no GL work); the near field and its flow need the lattice kept. */
    public static void name(TextureNames names) {
        FogInfo.name(names);
        names.volume("fog_map", demand.counting(FogGround::texture));
        names.volume(FogNear.NAME, demand.counting(Lattice.needing(FogNear::texture)));
        names.volume(FogFlow.NAME, demand.counting(Lattice.needing(FogFlow.demand.counting(FogFlow::texture))));
    }

    /** At startup with the other textures (render thread): each of them a texel or so. */
    public static void allocate() {
        FogInfo.allocate();
        FogGround.placeholder();
        FogNear.placeholder();
        FogFlow.placeholder();
        Lattice.follow(new Lattice.Follower() {
            @Override
            public void startedOver() {
                FogNear.reset();
            }

            @Override
            public void sectionChanged(int x, int y, int z) {
                FogNear.sectionChanged(x, y, z);
            }
        });
    }

    /** Each frame before the world is drawn, after the lattice (render thread). */
    public static void frame(Camera camera, float partialTick) {
        long start = System.nanoTime();
        feature.frame(() -> work(Minecraft.getInstance(), camera, partialTick));
        millisAverage += ((System.nanoTime() - start) / 1.0e6 - millisAverage) * 0.02;
    }

    private static void work(Minecraft mc, Camera camera, float partialTick) {
        FogConfig.Profile p = FogConfig.FILE.get().dimensions().of(LevelCalls.dimension(mc.level));
        if (!feature.linked() || level != mc.level || (p == null) != (profile == null)) {
            start(mc.level, p);
        } else if (p != profile) {
            // Other settings for the same place: shown at once, but for what the ground map holds, which the next maps ease in
            profile = p;
            places = new FogPlaces(p.styles(), places);
            FogGround.change(p, places);
        }
        if (p == null) {
            FogInfo.writeNone();
            return;
        }
        Vec3 at = ClientCalls.position(camera);
        FogGround.frame(at.x, at.z);
        if (FogGround.changed()) {
            places.forgetUnused();
        }
        FogNear.update(Mth.floor(at.x) >> 4, Mth.floor(at.y) >> 4, Mth.floor(at.z) >> 4);
        weather.update(mc.level, at, partialTick);
        FogFlow.frame(mc.level, at, p.wind(1.0, 0.0), WorldClock.seconds(), mc.isPaused(), partialTick);
        FogInfo.write(p, places, weather, camera, partialTick);
    }

    /** Another world, or the first frame the pack reads the fog. */
    private static void start(ClientLevel world, FogConfig.Profile p) {
        if (level != world) {
            weather = new FogWeather();
            FogFlow.reset();
        }
        feature.link();
        level = world;
        profile = p;
        if (p == null) {
            release();
        } else {
            places = new FogPlaces(p.styles(), null);
            FogGround.start(p, places, world);
        }
    }

    /** For the debug overlay and the status command. */
    public static String status() {
        if (feature.off() != null) {
            return feature.off();
        }
        if (profile == null) {
            return "none in " + LevelCalls.dimension(level) + " (" + FogConfig.FILE.fileName() + "): the shader pack's own fog";
        }
        return String.format(Locale.ROOT, "%s: %.0f%% of its fog at this hour, %.0f%% where it rains (rain %.2f, thunder %.2f, ground %.0f%% wet), styles %s; %s; %s; %s; render thread %.3f ms a frame",
                LevelCalls.dimension(level), weather.amountInDry(profile.hours) * 100.0F, weather.amount(profile.hours) * 100.0F, weather.rain(), weather.thunder(), weather.wetness() * 100.0F,
                profile.styles().isEmpty() ? "none" : String.join(", ", profile.styles().stream().map(FogConfig.Style::name).toList()),
                FogGround.status(), FogNear.status(), FogFlow.status(), millisAverage);
    }

    /** The shader pack's uniform {@code scRainHere}: the share of the rain that falls at the camera, plus 1; 0 without a map. */
    public static float rainUniform() {
        return FogGround.filled() && !Float.isNaN(weather.rainHere()) ? 1.0F + weather.rainHere() : 0.0F;
    }

    /** A world's wind by the fog's settings, in blocks a second along x and z; none where they have no fog. */
    public static double[] wind(ClientLevel world) {
        FogConfig.Profile p = FogConfig.FILE.get().dimensions().of(LevelCalls.dimension(world));
        return p == null ? new double[2] : p.wind(1.0, 0.0);
    }

    /** The worker couldn't make the ground map: the fog stops, and is tried again as after any error. */
    static void failed(Throwable t) {
        Minecraft.getInstance().execute(() -> feature.fail(t));
    }

    /** The info says the fog isn't kept; its textures go, and the next frame with work starts over. */
    private static void unlink() {
        level = null;
        FogInfo.writeNone();
        release();
    }

    /** Neither the land nor the video memory of the maps is kept. */
    private static void release() {
        FogGround.stop();
        FogGround.release();
        FogNear.release();
        FogFlow.release();
    }

    /** An explosion the client hears of: it blows the fog apart. Ignored off the main thread. */
    public static void explosion(double x, double y, double z, float power) {
        if (Minecraft.getInstance().isSameThread() && feature.linked()) {
            FogFlow.blast(x, y, z, power);
        }
    }

    /** One of the game's explosion particles, {@code puff} a small one: an explosion of its own where none is known. */
    public static void explosionParticle(double x, double y, double z, boolean puff) {
        if (Minecraft.getInstance().isSameThread() && feature.linked()) {
            FogFlow.blastParticle(x, y, z, puff);
        }
    }

    /** Draws the picture of the air's movement over the HUD, if it was asked for. */
    public static void showFlow(HudCanvas canvas) {
        FogFlow.show(canvas);
    }

    /** {@code /shaderscompanion fog flow}: shows or hides the picture of the air's movement; returns what to say. */
    public static String toggleFlowView() {
        FogFlow.viewShown = !FogFlow.viewShown;
        return !FogFlow.viewShown ? "Air movement hidden" : FogFlow.width() > 0 ? "Air movement shown"
                : "Air movement shown once the shader pack reads it (ABZA Shader: Fluid Fog Dynamics)";
    }

    /** {@code /shaderscompanion fog rotors}: whether helicopters' rotors blow the fog; returns what to say. */
    public static String toggleRotors() {
        return AirSources.toggle();
    }

    /** The end of each client tick: the land read, the config checked for changes. */
    public static void clientTick() {
        feature.run(Fog::tick);
    }

    private static void tick() {
        if (Config.FOG.get()) {
            settings.tick();
        }
        Minecraft mc = Minecraft.getInstance();
        if (feature.linked() && profile != null && mc.level != null && mc.level == level) {
            FogGround.tick();
        }
    }

    /** {@code /shaderscompanion fog status}. */
    public static List<String> statusLines() {
        List<String> lines = new ArrayList<>();
        lines.add("Fog: " + status());
        lines.addAll(settings.status(FogConfig.FILE.get().dimensions()));
        if (feature.linked() && profile != null) {
            lines.add("Here: " + here());
        }
        return lines;
    }

    /** What the fog's textures hold where the camera is, for the status command. */
    private static String here() {
        return at(ClientCalls.position(ClientCalls.camera()))
                + (Float.isNaN(weather.rainHere()) ? "; the rain at the camera not known yet" : String.format(Locale.ROOT, "; the rain at the camera %.3f", weather.rainHere()));
    }

    private static String at(Vec3 at) {
        int x = Mth.floor(at.x);
        int y = Mth.floor(at.y);
        int z = Mth.floor(at.z);
        float[] map = FogGround.valuesAt(x, z);
        int[] near = FogNear.valuesAt(x, y, z);
        float[] flow = FogFlow.valuesAt(x, y, z);
        StringBuilder styles = new StringBuilder();
        for (int s = 0; map != null && profile != null && s < places.count(); s++) {
            if (places.style(s) != null && map[FogMap.STYLES + s] > 0.005F) {
                styles.append(String.format(Locale.ROOT, ", %s %.2f", places.style(s).name(), map[FogMap.STYLES + s]));
            }
        }
        return (map == null ? "map not ready" : String.format(Locale.ROOT, "ground %.1f, mist up to %.1f, collects %.2f, moisture %.2f%s", map[1], map[0], map[2], map[3], styles))
                + (map == null ? "" : String.format(Locale.ROOT, "; %s", falls(map[FogMap.FALLS], map[FogMap.FALLS + 1], map[FogMap.FALLS + 2])))
                + (near == null ? "; no near field" : String.format(Locale.ROOT, "; outside air %.2f, sky light %.2f, lamp light %.2f", near[2] / 255.0, near[0] / 255.0,
                near[1] / 255.0)) + (flow == null ? "" : String.format(Locale.ROOT, "; the air moves %.1f blocks/s apart from the wind and carries %.2f of the fog",
                Math.sqrt(flow[0] * flow[0] + flow[1] * flow[1] + flow[2] * flow[2]), flow[3]));
    }

    /** What the rain map says falls at a place while it rains. */
    private static String falls(float share, float snow, float wide) {
        String what = share < 0.05F ? "stays dry when it rains" : snow > 0.95F * share ? "snow falls here" : snow < 0.05F * share ? "rain falls here" : "rain and snow fall here";
        return String.format(Locale.ROOT, "%s (%.2f, snow %.2f, around %.2f; now %.2f)", what, share, snow, wide, share * weather.rain());
    }

    /** {@code /shaderscompanion fog reload}. */
    public static String reload() {
        return FogConfig.FILE.reload();
    }

    /** {@code /shaderscompanion fog dump}: the ground map around the camera as two PNGs in screenshots, -map and -rain; returns the first's name. */
    public static String dump() throws IOException {
        if (!FogGround.filled()) {
            throw new IOException("there is no ground map yet");
        }
        File folder = new File(Minecraft.getInstance().gameDirectory, "screenshots");
        folder.mkdirs();
        String name = "shaderscompanion-fog-" + new SimpleDateFormat("yyyy-MM-dd_HH.mm.ss").format(new Date()) + "-map.png";
        ClientCalls.savePicture(FogGround.picture(), FogGround.SIZE, new File(folder, name));
        ClientCalls.savePicture(FogGround.rainPicture(), FogGround.SIZE, new File(folder, name.replace("-map.png", "-rain.png")));
        return name;
    }
}
