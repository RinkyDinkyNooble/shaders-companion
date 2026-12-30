package com.rinkynooble.shaderscompanion.client.lamps;

import com.rinkynooble.shaderscompanion.api.ShadersCompanionLights;
import com.rinkynooble.shaderscompanion.client.game.ClientCalls;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4fc;

/**
 * Lights that are there for a moment: the muzzle flashes of guns, which stay at the gun's muzzle, and what other mods flash
 * ({@link ShadersCompanionLights#flash}). Each is at full strength in the first frame it is drawn in, however late that comes.
 * Render thread only.
 */
public final class Flashes {
    /** How long a shot lights up what is around: TaCZ shows the flash itself for 0.05 seconds. */
    static final double SHOT_SECONDS = 0.08;
    /** One that wasn't drawn this long (seconds) after it was over isn't drawn at all. */
    private static final double LATE = 0.25;

    /** A flash: at a shooter's muzzle, or (no shooter) at a place. {@code first}: when it was drawn first ({@link System#nanoTime}). */
    private static final class Flash {
        final LivingEntity shooter;
        final Vec3 at;
        final LampLook look;
        final double seconds;
        final long began;
        boolean drawn;
        long first;

        Flash(LivingEntity shooter, Vec3 at, LampLook look, double seconds, long began) {
            this.shooter = shooter;
            this.at = at;
            this.look = look;
            this.seconds = seconds;
            this.began = began;
        }

        /** It is drawn from now on, if it wasn't before and doesn't come too late. */
        void begin(long now) {
            if (!this.drawn && (now - this.began) / 1.0e9 <= this.seconds + LATE) {
                this.drawn = true;
                this.first = now;
            }
        }

        /** The share of its strength it has now, 0 when it is over or came too late. */
        double share(long now) {
            return this.drawn ? Flashes.share((now - this.first) / 1.0e9, this.seconds) : 0.0;
        }

        Lamp lamp(String id, boolean own, Vec3 place, long now) {
            return Lamp.flash(id, own, place, this.look.times((float) this.share(now)));
        }
    }

    /** The last shot of each shooter: the next one takes its place. */
    private static final Map<UUID, Flash> shots = new HashMap<>();
    private static final List<Flash> others = new ArrayList<>();

    private Flashes() {
    }

    /**
     * Somebody fires a gun that shows a muzzle flash.
     *
     * @param gun  the gun's id, for its light in the lights file
     * @param size how large the flash is, 1 for a usual one
     */
    public static void shot(LivingEntity shooter, String gun, float size) {
        LampLook look = LampConfig.FILE.get().flash(gun);
        long now = System.nanoTime();
        // (While nothing draws lamps nobody else clears them)
        shots.values().removeIf(flash -> (now - flash.began) / 1.0e9 > 1.0);
        if (look != null) {
            shots.put(shooter.getUUID(), new Flash(shooter, null, look.times(size), SHOT_SECONDS, now));
        }
    }

    /** What is left of a flash's light after this long. */
    static double share(double seconds, double all) {
        double left = Math.max(0.0, 1.0 - seconds / all);
        return left * left;
    }

    /** Adds the flashes there are now. */
    static void collect(ClientLevel level, Camera camera, float partialTick, Matrix4fc view, List<Lamp> out) {
        long now = System.nanoTime();
        for (ShadersCompanionLights.Flash flash : ShadersCompanionLights.takeFlashes()) {
            Lamp lamp = Lamps.lamp(flash.light());
            if (lamp != null) {
                others.add(new Flash(null, new Vec3(lamp.x(), lamp.y(), lamp.z()), lamp.look(), flash.seconds(), flash.nanos()));
            }
        }
        shots.values().forEach(flash -> flash.begin(now));
        others.forEach(flash -> flash.begin(now));
        shots.values().removeIf(flash -> flash.share(now) <= 0.0 || flash.shooter.level() != level);
        others.removeIf(flash -> flash.share(now) <= 0.0);
        for (Flash flash : shots.values()) {
            boolean own = flash.shooter == ClientCalls.entity(camera);
            Lenses.Lens muzzle = Lenses.muzzle(flash.shooter, HandPlace.throughEyes(camera, flash.shooter, partialTick), partialTick);
            Vec3 place = HandPlace.of(level, camera, partialTick, view, flash.shooter, InteractionHand.MAIN_HAND, muzzle).at();
            out.add(flash.lamp(flash.shooter.getUUID() + "/shot", own, place, now));
        }
        others.forEach(flash -> out.add(flash.lamp("flash", false, flash.at, now)));
    }

    static void forget() {
        shots.clear();
        others.clear();
        ShadersCompanionLights.takeFlashes();
    }
}
