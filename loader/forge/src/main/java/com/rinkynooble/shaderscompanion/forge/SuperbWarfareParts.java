package com.rinkynooble.shaderscompanion.forge;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.far.entity.EntityParts;
import com.rinkynooble.shaderscompanion.platform.Platform;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.List;
import net.minecraft.world.entity.Entity;

/**
 * The turrets, guns, wheels, tracks, rudders, flaps and propellers of Superb Warfare's vehicles, and of those its addons
 * build on them, and who sits where in them. The mod is optional and its methods are looked up by name; a part whose
 * methods it doesn't have stays still.
 */
final class SuperbWarfareParts implements EntityParts {
    private static final String MOD = "superbwarfare";
    private static final String VEHICLE = "com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity";
    /** Mods that show these vehicles from afar themselves (Superb Horizons, whose id its page doesn't say). */
    private static final String[] ELSEWHERE = {"superbhorizons", "superb_horizons"};
    /**
     * The parts, in the order they are sent in: what follows get and set in the vehicle's methods, and in the one that sets
     * what the part was a tick ago. Both sides must agree on this list: a change needs another {@code DistantNet.PROTOCOL}.
     */
    private static final String[][] PARTS = {{"Roll", "PrevRoll"}, {"TurretYRot", "TurretYRotO"}, {"TurretXRot", "TurretXRotO"}, {"GunYRot", "GunYRotO"},
            {"GunXRot", "GunXRotO"}, {"LeftWheelRot", "LeftWheelRotO"}, {"RightWheelRot", "RightWheelRotO"}, {"LeftTrack", "LeftTrackO"}, {"RightTrack", "RightTrackO"},
            {"RudderRot", "RudderRotO"}, {"PropellerRot", "PropellerRotO"}, {"Flap1LRot", "Flap1LRotO"}, {"Flap1RRot", "Flap1RRotO"}, {"Flap1L2Rot", "Flap1L2RotO"},
            {"Flap1R2Rot", "Flap1R2RotO"}, {"Flap2LRot", "Flap2LRotO"}, {"Flap2RRot", "Flap2RRotO"}, {"Flap3Rot", "Flap3RotO"}};

    private record Part(MethodHandle get, MethodHandle set, MethodHandle setBefore) {
    }

    private final Class<?> vehicle;
    private final Part[] parts = new Part[PARTS.length];
    private final MethodHandle hides;
    private final MethodHandle seatOf;
    private final MethodHandle seats;
    private final boolean elsewhere;

    SuperbWarfareParts(ClassLoader loader) throws ReflectiveOperationException {
        this.vehicle = Class.forName(VEHICLE, false, loader);
        for (int i = 0; i < PARTS.length; i++) {
            try {
                this.parts[i] = new Part(this.method("get" + PARTS[i][0], float.class), this.method("set" + PARTS[i][0], void.class, float.class),
                        this.method("set" + PARTS[i][1], void.class, float.class));
            } catch (ReflectiveOperationException e) {
                ShadersCompanion.LOGGER.info("Shaders Companion distant entities: vehicles' {} stays still with Superb Warfare {}", PARTS[i][0],
                        Platform.INSTANCE.modVersion(MOD));
            }
        }
        this.hides = this.method("hidePassenger", boolean.class, Entity.class);
        this.seatOf = this.method("getSeatIndex", int.class, Entity.class);
        this.seats = this.method("getOrderedPassengers", List.class);
        boolean other = false;
        for (String mod : ELSEWHERE) {
            other |= Platform.INSTANCE.isModLoaded(mod);
        }
        this.elsewhere = other;
    }

    private MethodHandle method(String name, Class<?> returns, Class<?>... takes) throws ReflectiveOperationException {
        return MethodHandles.publicLookup().findVirtual(this.vehicle, name, MethodType.methodType(returns, takes));
    }

    /** Once, at mod construction, on both sides. */
    static void add() {
        if (!Platform.INSTANCE.isModLoaded(MOD)) {
            return;
        }
        try {
            EntityParts.ALL.add(new SuperbWarfareParts(SuperbWarfareParts.class.getClassLoader()));
        } catch (ReflectiveOperationException | LinkageError e) {
            ShadersCompanion.LOGGER.info("Shaders Companion: vehicles aren't shown from afar with Superb Warfare {}: {}", Platform.INSTANCE.modVersion(MOD), e.toString());
        }
    }

    /** Throws unless the vehicles have every part (for the test). */
    void all() {
        for (int i = 0; i < PARTS.length; i++) {
            if (this.parts[i] == null) {
                throw new IllegalStateException("no " + PARTS[i][0]);
            }
        }
    }

    /** Work on a vehicle of the mod's, whose methods declare no exceptions. */
    private interface Call<T> {
        T run() throws Throwable;
    }

    private static <T> T call(Call<T> call) {
        try {
            return call.run();
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public String group() {
        return "superbwarfare_vehicles";
    }

    @Override
    public boolean has(Entity entity) {
        return this.vehicle.isInstance(entity);
    }

    @Override
    public boolean shownElsewhere() {
        return this.elsewhere;
    }

    @Override
    public float[] read(Entity entity) {
        float[] values = new float[this.parts.length];
        for (int i = 0; i < values.length; i++) {
            Part part = this.parts[i];
            values[i] = part == null ? 0.0F : call(() -> (float) part.get.invoke(entity));
        }
        return values;
    }

    @Override
    public void write(Entity entity, float[] before, float[] now) {
        for (int i = 0; i < Math.min(this.parts.length, now.length); i++) {
            Part part = this.parts[i];
            float was = before[i];
            float is = now[i];
            if (part != null) {
                call(() -> {
                    part.set.invoke(entity, is);
                    part.setBefore.invoke(entity, was);
                    return null;
                });
            }
        }
    }

    @Override
    public boolean hides(Entity vehicle, Entity passenger) {
        return this.has(vehicle) && call(() -> (boolean) this.hides.invoke(vehicle, passenger));
    }

    @Override
    public int seat(Entity vehicle, Entity passenger) {
        return this.has(vehicle) ? Math.max(0, Math.min(255, call(() -> (int) this.seatOf.invoke(vehicle, passenger)))) : 0;
    }

    @Override
    @SuppressWarnings("unchecked")
    public void sit(Entity vehicle, Entity passenger, int seat) {
        if (this.has(vehicle)) {
            List<Entity> sitting = (List<Entity>) call(() -> (List<?>) this.seats.invoke(vehicle));
            if (seat < sitting.size()) {
                sitting.replaceAll(entity -> entity == passenger ? null : entity);
                sitting.set(seat, passenger);
            }
        }
    }
}
