package com.rinkynooble.shaderscompanion.client.lamps;

import com.rinkynooble.shaderscompanion.client.game.ClientCalls;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/**
 * The lamps players hold, by the lights file ({@link LampConfig}): an item in either hand, or a gun with a lamp on it. Nothing
 * is asked of the server, as the game tells every player what the others hold.
 */
public final class HeldLamps {
    /** The id of the attachment in a gun's laser slot, or null; set where the gun mod is there. */
    public static Function<ItemStack, String> gunLamp = stack -> null;

    /** From the eyes to a lamp in the player's own hand: to its side, down, and ahead. */
    private static final float SIDE = 0.34F;
    private static final float DOWN = 0.30F;
    private static final float AHEAD = 0.45F;
    /** The same for a player seen from outside, whose arm hangs lower and mustn't stand in the beam. */
    private static final float BODY_DOWN = 0.55F;
    private static final float BODY_AHEAD = 0.65F;
    /** Where a lamp in a hand crosses the line of sight (blocks). */
    private static final double MEETS = 12.0;
    /** How far before a wall a lamp is held that would stick into it. */
    private static final double OFF_WALL = 0.06;
    /** Nobody farther from the camera is looked at: farther than any lamp is drawn. */
    private static final double RANGE = LampLook.MOST_REACH + 128.0;

    private static final Map<Item, String> ids = new IdentityHashMap<>();

    private HeldLamps() {
    }

    /** Adds the lamps held now. {@code view}: the camera's rotation, which the world is drawn with. */
    static void collect(ClientLevel level, Camera camera, float partialTick, Matrix4fc view, LampConfig config, List<Lamp> out) {
        if (config.isEmpty()) {
            return;
        }
        Vec3 eye = ClientCalls.position(camera);
        for (Player player : level.players()) {
            if (player.isSpectator() || player.distanceToSqr(eye) > RANGE * RANGE) {
                continue;
            }
            for (InteractionHand hand : InteractionHand.values()) {
                ItemStack stack = player.getItemInHand(hand);
                if (stack.isEmpty()) {
                    continue;
                }
                LampLook look = config.items().get(ids.computeIfAbsent(stack.getItem(), item -> String.valueOf(BuiltInRegistries.ITEM.getKey(item))));
                boolean gun = false;
                if (look == null && hand == InteractionHand.MAIN_HAND && !config.attachments().isEmpty()) {
                    String attachment = gunLamp.apply(stack);
                    look = attachment == null ? null : config.attachments().get(attachment);
                    gun = look != null;
                }
                if (look != null) {
                    boolean own = player == ClientCalls.entity(camera);
                    boolean inEyes = own && !camera.isDetached();
                    Place at = place(level, camera, partialTick, view, player, hand, gun ? Lenses.lamp(player, inEyes) : null);
                    boolean cone = look.cone();
                    out.add(new Lamp(player.getUUID() + (hand == InteractionHand.MAIN_HAND ? "/main" : "/off"), inEyes, own, at.at.x, at.at.y, at.at.z,
                            cone ? (float) at.way.x : 0.0F, cone ? (float) at.way.y : 0.0F, cone ? (float) at.way.z : 0.0F, look, false));
                }
            }
        }
    }

    /** Where a light in somebody's hand is in the world, and the way it points, one long. */
    record Place(Vec3 at, Vec3 way) {
    }

    /**
     * Where the light in a hand is now: at the lens or the muzzle of the gun there, as {@link Lenses} has it, else (null) beside
     * the hand, pointing where its holder looks. Before a wall it would stick into.
     */
    static Place place(ClientLevel level, Camera camera, float partialTick, Matrix4fc view, LivingEntity holder, InteractionHand hand, Lenses.Lens lens) {
        // 1 on the holder's right
        float side = (holder.getMainArm() == HumanoidArm.RIGHT) == (hand == InteractionHand.MAIN_HAND) ? 1.0F : -1.0F;
        Vec3 eye = ClientCalls.position(camera);
        Vec3 from;
        Vec3 place;
        Vec3 way;
        if (holder == ClientCalls.entity(camera) && !camera.isDetached()) {
            from = eye;
            if (lens != null) {
                Matrix4f toWorld = new Matrix4f(view).invert();
                Vector3f at = toWorld.transformPosition(new Vector3f(lens.place()));
                Vector3f to = toWorld.transformDirection(new Vector3f(lens.way()));
                place = eye.add(at.x, at.y, at.z);
                way = new Vec3(to.x, to.y, to.z);
            } else {
                Vector3fc ahead = ClientCalls.look(camera);
                Vector3f at = new Vector3f(ClientCalls.left(camera)).mul(-side * SIDE).add(new Vector3f(ClientCalls.up(camera)).mul(-DOWN)).add(new Vector3f(ahead).mul(AHEAD));
                place = eye.add(at.x, at.y, at.z);
                way = eye.add(ahead.x() * MEETS, ahead.y() * MEETS, ahead.z() * MEETS).subtract(place);
            }
        } else {
            from = holder.getEyePosition(partialTick);
            if (lens != null) {
                Vec3 at = holder.getPosition(partialTick);
                place = at.add(lens.place().x, lens.place().y, lens.place().z);
                way = new Vec3(lens.way().x, lens.way().y, lens.way().z);
            } else {
                Vec3 ahead = holder.getViewVector(partialTick);
                double yaw = Math.toRadians(Mth.rotLerp(partialTick, holder.yBodyRotO, holder.yBodyRot));
                double down = BODY_DOWN * holder.getEyeHeight() / 1.62;
                place = from.add(-Math.cos(yaw) * side * SIDE, -down, -Math.sin(yaw) * side * SIDE).add(ahead.scale(BODY_AHEAD));
                way = from.add(ahead.scale(MEETS)).subtract(place);
            }
        }
        return new Place(beforeWall(level, holder, from, place), way.normalize());
    }

    /** A lamp's place, or one before the wall that stands between it and its holder's eyes: behind that, its light would start inside or past it. */
    private static Vec3 beforeWall(ClientLevel level, Entity holder, Vec3 eye, Vec3 place) {
        Vec3 out = place.subtract(eye);
        double length = out.length();
        if (length < 1.0e-3) {
            return place;
        }
        Vec3 past = place.add(out.scale(OFF_WALL / length));
        BlockHitResult hit = level.clip(new ClipContext(eye, past, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, holder));
        if (hit.getType() == HitResult.Type.MISS) {
            return place;
        }
        return eye.add(out.scale(Math.max(0.0, hit.getLocation().distanceTo(eye) - OFF_WALL) / length));
    }
}
