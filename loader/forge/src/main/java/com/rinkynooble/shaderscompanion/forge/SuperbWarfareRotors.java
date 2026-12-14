package com.rinkynooble.shaderscompanion.forge;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.client.world.AirSources;
import com.rinkynooble.shaderscompanion.platform.Platform;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.List;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4d;
import org.joml.Vector3d;

/**
 * The main rotors of Superb Warfare's helicopters, and of those its addons make with its data. The mod is optional and its
 * methods are looked up by name: without one of them there are no rotors, and the log says so once.
 */
final class SuperbWarfareRotors implements AirSources.Reader {
    private static final String MOD = "superbwarfare";
    private static final String PACKAGE = "com.atsuishio.superbwarfare.";
    /** How fast a rotor turns that carries its helicopter (getSynchedPropellerRot: 0.045 idling on the ground, 0.12 at most). */
    private static final float HOVERING = 0.09F;
    /** The share of that from which on a rotor blows. */
    private static final float LEAST = 0.1F;
    /** How fast the air leaves a rotor that carries its helicopter (blocks a second; the flow goes no faster), and the fog it parts in a step. */
    private static final double SPEED = 8.0;
    private static final double PARTS = 0.25;
    /** A rotor's radius over the width of its helicopter's box (the AH-6's is 2.0, the Mi-28's 2.3: the data doesn't say), and its limits in blocks. */
    private static final double RADIUS = 2.0;
    private static final double SMALLEST = 1.0;
    private static final double LARGEST = 10.0;

    private final Class<?> vehicle;
    private final MethodHandle type;
    private final MethodHandle wreck;
    private final MethodHandle turning;
    private final MethodHandle transform;
    private final MethodHandle boxes;
    private final MethodHandle boxPart;
    private final MethodHandle boxMiddle;

    SuperbWarfareRotors(ClassLoader loader) throws ReflectiveOperationException {
        this.vehicle = find("entity.vehicle.base.VehicleEntity", loader);
        Class<?> box = find("data.vehicle.subdata.OBBInfo", loader);
        this.type = method(this.vehicle, "getVehicleType", find("data.vehicle.subdata.VehicleType", loader));
        this.wreck = method(this.vehicle, "isWreck", boolean.class);
        this.turning = method(this.vehicle, "getSynchedPropellerRot", float.class);
        this.transform = method(this.vehicle, "getVehicleTransform", Matrix4d.class, float.class);
        this.boxes = method(this.vehicle, "getObb", List.class);
        this.boxPart = method(box, "getPart", find("tools.OBB$Part", loader));
        this.boxMiddle = method(box, "getPosition", Vec3.class);
    }

    private static Class<?> find(String name, ClassLoader loader) throws ClassNotFoundException {
        return Class.forName(PACKAGE + name, false, loader);
    }

    private static MethodHandle method(Class<?> owner, String name, Class<?> returns, Class<?>... takes) throws ReflectiveOperationException {
        return MethodHandles.publicLookup().findVirtual(owner, name, MethodType.methodType(returns, takes));
    }

    /** At the client's start. */
    static void add() {
        if (!Platform.INSTANCE.isModLoaded(MOD)) {
            return;
        }
        try {
            AirSources.add(new SuperbWarfareRotors(SuperbWarfareRotors.class.getClassLoader()));
        } catch (ReflectiveOperationException | LinkageError e) {
            ShadersCompanion.LOGGER.info("Shaders Companion: helicopters' rotors don't blow the fog with Superb Warfare {}: {}", Platform.INSTANCE.modVersion(MOD), e.toString());
        }
    }

    @Override
    public @Nullable AirSources.Source read(Entity entity, float partialTick) {
        if (!this.vehicle.isInstance(entity)) {
            return null;
        }
        try {
            float power = power((float) this.turning.invoke(entity));
            if (power == 0.0F || !"HELICOPTER".equals(name(this.type.invoke(entity))) || (boolean) this.wreck.invoke(entity)) {
                return null;
            }
            Vec3 hub = new Vec3(0.0, entity.getBbHeight(), 0.0);
            for (Object box : (List<?>) this.boxes.invoke(entity)) {
                if ("MAIN_ENGINE".equals(name(this.boxPart.invoke(box)))) {
                    hub = (Vec3) this.boxMiddle.invoke(box);
                    break;
                }
            }
            return source((Matrix4d) this.transform.invoke(entity, partialTick), hub, entity.getBbWidth(), power);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
    }

    private static @Nullable String name(@Nullable Object value) {
        return value instanceof Enum<?> one ? one.name() : null;
    }

    /** How hard a rotor blows, 0 to 1, by how fast it turns. */
    static float power(float turning) {
        float power = Math.min(1.0F, turning / HOVERING);
        return power >= LEAST ? power : 0.0F;
    }

    /** The air under a rotor: its hub in the helicopter's own space, which {@code transform} places in the world. */
    static AirSources.Source source(Matrix4d transform, Vec3 hub, double width, float power) {
        Vector3d at = transform.transformPosition(new Vector3d(hub.x, hub.y, hub.z));
        Vector3d down = transform.transformDirection(new Vector3d(0.0, -1.0, 0.0)).normalize();
        return new AirSources.Source(new Vec3(at.x, at.y, at.z), new Vec3(down.x, down.y, down.z), SPEED * power,
                Mth.clamp(width * RADIUS, SMALLEST, LARGEST), PARTS * power);
    }
}
