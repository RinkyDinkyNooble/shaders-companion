package com.rinkynooble.shaderscompanion.client.fog;

import com.rinkynooble.shaderscompanion.client.game.ClientCalls;
import com.rinkynooble.shaderscompanion.client.lattice.Lattice;
import com.rinkynooble.shaderscompanion.client.pack.CompanionTexture;
import com.rinkynooble.shaderscompanion.client.pack.TextureNames;
import com.rinkynooble.shaderscompanion.client.world.WorldClock;
import java.nio.FloatBuffer;
import java.util.Arrays;
import net.minecraft.client.Camera;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.system.MemoryUtil;

/**
 * The fog's info texture (API.md, "Fog", {@code fog_info}): a head with the weather, the windows of the other textures and
 * the closed vehicle around the camera, then a row per style with its layers as they are now. Render thread only.
 */
final class FogInfo {
    static final int PROTOCOL = 3;
    private static final float MAGIC = 4246.0F;
    /** Values of a texel, and texels of a layer. */
    private static final int TEXEL = 4;
    private static final int LAYER = 4 * TEXEL;
    /** A style's layers side by side; the head, then a row per style. */
    private static final int WIDTH = FogConfig.MAX_LAYERS * LAYER / TEXEL;
    private static final int HEIGHT = 1 + FogConfig.MAX_STYLES;
    /** No layer, where a height is asked for. */
    private static final float NO_HEIGHT = -1.0E30F;
    /** The world clock starts over here for the pack. */
    private static final double CLOCK_PERIOD = 4096.0;
    /** Extinction per block of a layer of density 1, and the least that is drawn. */
    private static final float EXTINCTION = 0.03F;
    private static final float LEAST = 1.0E-5F;
    /**
     * How far from its middle a layer reaches, in its thicknesses, besides its swell: the pack's bodies of fog reach this far
     * (ABZA Shader's WorldFog.glsl: half of ABZA_WF_SPREAD and ABZA_WF_LIFT together).
     */
    private static final float REACH = 2.6F;
    /** A layer's drift starts over after this many of its billows: the pack's noise repeats there (ABZA_WF_REPEAT). */
    private static final double WRAP_BILLOWS = 384.0;
    /** The thickness of a layer in hollows that fills them as deep as the ground map says. */
    private static final float HOLLOWS_THICKNESS = 12.0F;

    private static final CompanionTexture TEXTURE = new CompanionTexture(Fog.demand, GL30C.GL_RGBA32F, GL11C.GL_RGBA, GL11C.GL_FLOAT, GL11C.GL_NEAREST);
    private static final float[] values = new float[WIDTH * HEIGHT * TEXEL];
    private static FloatBuffer buffer;

    private FogInfo() {
    }

    static void name(TextureNames names) {
        names.flat("fog_info", TEXTURE);
    }

    /** At startup (render thread): all zero, so no pack takes it for a fog. */
    static void allocate() {
        TEXTURE.allocate(WIDTH, HEIGHT);
    }

    /** No fog from the mod: not kept now, or none in this dimension. */
    static void writeNone() {
        Arrays.fill(values, 0.0F);
        values[1] = PROTOCOL;
        upload();
    }

    static void write(FogConfig.Profile profile, FogPlaces places, FogWeather weather, Camera camera, float partialTick) {
        float[] t = values;
        Arrays.fill(t, 0.0F);
        double seconds = WorldClock.seconds();
        boolean ready = FogGround.filled();
        t[0] = ready ? MAGIC : 0.0F;
        t[1] = PROTOCOL;
        t[2] = 1.0F;
        t[3] = ready && Lattice.kept() ? FogNear.width() : 0.0F;
        t[4] = places.count();
        t[5] = (float) wrap(seconds, CLOCK_PERIOD);
        t[6] = weather.wetness();
        t[7] = profile.lampGlow;
        System.arraycopy(profile.color, 0, t, 8, 3);
        t[11] = NO_HEIGHT;
        t[12] = FogGround.centreBlockX();
        t[13] = FogGround.centreBlockZ();
        t[14] = FogGround.TEXEL;
        if (FogFlow.width() > 0) {
            t[16] = FogFlow.minX();
            t[17] = FogFlow.minY();
            t[18] = FogFlow.minZ();
            t[19] = FogFlow.width();
            t[20] = FogFlow.windX();
            t[21] = FogFlow.windZ();
            t[22] = FogFlow.HEIGHT;
        }
        t[23] = NO_HEIGHT;
        writeCabin(t, camera, partialTick);
        t[32] = weather.rain();
        t[33] = weather.thunder();
        for (int place = 0; place < places.count(); place++) {
            if (places.style(place) != null) {
                writeStyle(t, (1 + place) * WIDTH * TEXEL, profile, places.style(place), weather, seconds);
            }
        }
        upload();
    }

    private static void upload() {
        if (buffer == null) {
            buffer = MemoryUtil.memAllocFloat(values.length);
        }
        buffer.clear();
        buffer.put(values).flip();
        TEXTURE.writeRows(buffer, WIDTH, HEIGHT);
    }

    /** The box around a closed vehicle's rider that has no fog (texels 6 and 7), while the camera's entity rides one. */
    private static void writeCabin(float[] t, Camera camera, float partialTick) {
        Entity rider = ClientCalls.entity(camera);
        Entity vehicle = rider == null ? null : rider.getVehicle();
        FogConfig.Cabin cabin = vehicle == null ? null : FogConfig.FILE.get().cabin(vehicle);
        if (cabin == null) {
            return;
        }
        Vec3 middle = rider.getEyePosition(partialTick).subtract(ClientCalls.position(camera));
        t[24] = (float) middle.x;
        t[25] = (float) middle.y;
        t[26] = (float) middle.z;
        t[27] = (float) Math.toRadians(vehicle.getViewYRot(partialTick));
        t[28] = cabin.width();
        t[29] = cabin.height();
        t[30] = cabin.length();
        t[31] = 1.0F;
    }

    /**
     * A style's layers that have fog now, side by side from its row's start; what follows them stays 0, which ends them.
     * Raises the head's most layers of any style (texel 3) and how high any layer reaches over the ground (texel 2) and in
     * the world (texel 5).
     */
    private static void writeStyle(float[] t, int at, FogConfig.Profile profile, FogConfig.Style style, FogWeather weather, double seconds) {
        int written = 0;
        for (int number = 0; number < style.layers().size(); number++) {
            FogConfig.Layer layer = style.layers().get(number);
            FogConfig.Hours hours = layer.hours() == null ? profile.hours : layer.hours();
            float amount = weather.amount(hours);
            float most = EXTINCTION * profile.density * layer.density();
            if (most * amount < LEAST) {
                continue;
            }
            boolean hollows = layer.from() == FogConfig.FROM_HOLLOWS;
            boolean altitude = layer.from() == FogConfig.FROM_ALTITUDE;
            float reach = layer.thickness() * REACH + layer.swell();
            float height = hollows ? amount : altitude ? layer.height() : layer.height() * profile.height;
            float thickness = hollows ? layer.thickness() / HOLLOWS_THICKNESS : layer.thickness() * 0.5F;
            t[at] = layer.from() | Math.round(layer.gathers() * 31.0F) << 2 | Mth.ceil(hollows ? layer.swell() : reach) << 7;
            t[at + 1] = height;
            t[at + 2] = thickness;
            t[at + 3] = most * weather.amountInDry(hours);
            System.arraycopy(layer.color(), 0, t, at + 4, 3);
            t[at + 7] = most * amount;
            t[at + 8] = layer.patches();
            t[at + 9] = layer.swell();
            t[at + 10] = layer.size();
            t[at + 11] = layer.soft();
            double[] wind = profile.wind(layer.wind(), layer.turn());
            double period = WRAP_BILLOWS * layer.size();
            t[at + 12] = (float) wrap(wind[0] * seconds, period);
            t[at + 13] = (float) wrap(wind[1] * seconds, period);
            t[at + 14] = number;
            t[at + 15] = layer.wind();
            if (altitude) {
                t[23] = Math.max(t[23], height + reach);
            } else {
                // (The pack adds twice the mist's depth in the map, enough for hollows of ordinary thickness)
                t[11] = Math.max(t[11], !hollows ? height + reach : thickness > 1.2F ? 70.0F * profile.height * thickness : layer.swell() + 6.0F);
            }
            at += LAYER;
            t[15] = Math.max(t[15], ++written);
        }
    }

    private static double wrap(double value, double period) {
        return value - period * Math.floor(value / period);
    }
}
