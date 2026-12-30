package com.rinkynooble.shaderscompanion.client.lamps;

import com.rinkynooble.shaderscompanion.client.game.ClientCalls;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Camera;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;

/**
 * Where the lenses of the lamps on guns are, and the guns' muzzles. Only the gun's own draw knows ({@link #drawn}, from the mixins into the gun mod),
 * and that comes after the lamps are drawn, so both are a frame old when they are used. The one in the player's own hands is kept
 * as it lies before their eyes and turned with this frame's camera, or the beam would trail behind every turn. Another
 * holder's is kept by its place beside them, also while they are out of sight and their gun isn't drawn: it turns with them
 * then, so their light doesn't jump as they leave the screen. Render thread only.
 */
public final class Lenses {
    /** Frames a lens stays good for as it is without being drawn again. */
    private static final int KEEP_FRAMES = 2;
    /** Frames the lens of somebody out of sight is kept for: about a minute. */
    private static final int FORGET_FRAMES = 3600;

    /**
     * A lens.
     *
     * @param place in the player's own hands: before their eyes, as the world is seen; else its place beside its holder
     * @param way   which way it shines, one long, in the same axes
     * @param frame when it was drawn
     * @param yaw   which way its holder's body faced then (degrees); of no use for one before the player's own eyes
     */
    record Lens(Vector3f place, Vector3f way, long frame, float yaw) {
        /** The same on a holder whose body faces this way now. */
        Lens turnedTo(float now) {
            float turn = (float) Math.toRadians(this.yaw - now);
            return new Lens(new Vector3f(this.place).rotateY(turn), new Vector3f(this.way).rotateY(turn), this.frame, this.yaw);
        }
    }

    /** The last ones drawn: before the player's own eyes, and in the hands of those seen from outside. */
    private static final class Drawn {
        private Lens own;
        private final Map<UUID, Lens> others = new HashMap<>();
    }

    private static final Drawn LAMPS = new Drawn();
    private static final Drawn MUZZLES = new Drawn();
    private static long frame;
    /** While the world is drawn, and lamps or muzzle flashes are wanted: a gun in a menu has no place in the world. */
    private static boolean open;
    private static Matrix4f projection = new Matrix4f();
    private static Matrix4f toWorld = new Matrix4f();
    private static Vec3 camera = Vec3.ZERO;
    private static float partialTick;
    /** Whether the camera looks through the player's own eyes. */
    private static boolean firstPerson;
    /** Whom the game draws now. */
    private static Entity drawing;

    private Lenses() {
    }

    /** Before the world is drawn, once the lamps have been asked for: from here to {@link #close} a gun's draw says where its lens is. */
    static void open(Camera from, float framePartialTick, Matrix4fc view, Matrix4f worldProjection) {
        open = true;
        projection = worldProjection;
        toWorld = new Matrix4f(view).invert();
        camera = ClientCalls.position(from);
        partialTick = framePartialTick;
        firstPerson = !from.isDetached();
    }

    /** The world is drawn. */
    static void close() {
        open = false;
        drawing = null;
        LAMPS.others.values().removeIf(lens -> frame - lens.frame > FORGET_FRAMES);
        MUZZLES.others.values().removeIf(lens -> frame - lens.frame > FORGET_FRAMES);
        frame++;
    }

    static void forget() {
        open = false;
        drawing = null;
        for (Drawn drawn : List.of(LAMPS, MUZZLES)) {
            drawn.own = null;
            drawn.others.clear();
        }
    }

    /** Whether anybody wants to know of lenses now. */
    public static boolean wanted() {
        return open;
    }

    /** The game starts to draw this entity: a gun drawn from now on, but for the one before the player's own eyes, is in its hands. */
    public static void drawing(Entity entity) {
        drawing = entity;
    }

    /**
     * A gun is drawn into the world.
     *
     * @param pose           the lens or the muzzle as it is drawn, in the space before the camera; it shines along its -Z
     * @param inHand         whether this is the gun before the player's own eyes
     * @param handProjection what that gun is drawn with
     * @param muzzle         whether this is the gun's muzzle, not its lamp's lens
     */
    public static void drawn(Matrix4fc pose, boolean inHand, Matrix4fc handProjection, boolean muzzle) {
        if (!open) {
            return;
        }
        Vector3f place = pose.transformPosition(new Vector3f());
        Vector3f way = pose.transformDirection(new Vector3f(0.0F, 0.0F, -1.0F));
        if (!(way.lengthSquared() > 1.0e-12F) || !place.isFinite()) {
            return;
        }
        way.normalize();
        Drawn drawn = muzzle ? MUZZLES : LAMPS;
        if (inHand) {
            if (firstPerson) {
                seenAs(place, way, handProjection, projection);
                drawn.own = new Lens(place, way, frame, 0.0F);
            }
            return;
        }
        if (drawing instanceof LivingEntity holder) {
            toWorld.transformPosition(place);
            toWorld.transformDirection(way).normalize();
            Vec3 at = holder.getPosition(partialTick);
            place.add((float) (camera.x - at.x), (float) (camera.y - at.y), (float) (camera.z - at.z));
            drawn.others.put(holder.getUUID(), new Lens(place, way, frame, bodyYaw(holder, partialTick)));
        }
    }

    /**
     * Moves a place and a direction from the hand's field of view to the world's: to where they look the same on screen, at
     * the same distance.
     */
    static void seenAs(Vector3f place, Vector3f way, Matrix4fc hand, Matrix4fc world) {
        float x = hand.m00() / world.m00();
        float y = hand.m11() / world.m11();
        if (Float.isFinite(x) && Float.isFinite(y) && x > 0.0F && y > 0.0F) {
            place.mul(x, y, 1.0F);
            way.mul(x, y, 1.0F).normalize();
        }
    }

    private static float bodyYaw(LivingEntity holder, float partialTick) {
        return Mth.rotLerp(partialTick, holder.yBodyRotO, holder.yBodyRot);
    }

    private static boolean fresh(Lens lens) {
        return lens != null && frame - lens.frame <= KEEP_FRAMES;
    }

    /** The lens of the lamp on the gun somebody holds, or its muzzle where it shows no lamp; null if it wasn't drawn. */
    static Lens lamp(LivingEntity holder, boolean inEyes, float partialTick) {
        return ofGun(in(LAMPS, holder, inEyes, partialTick), muzzle(holder, inEyes, partialTick));
    }

    /** The lens, unless the muzzle was drawn since: that is of another gun then, which shows no lens. */
    static Lens ofGun(Lens lens, Lens muzzle) {
        return lens == null || muzzle != null && muzzle.frame - lens.frame > KEEP_FRAMES ? muzzle : lens;
    }

    /** The muzzle of the gun somebody holds; null if it wasn't drawn. {@code inEyes}: before the player's own eyes. */
    static Lens muzzle(LivingEntity holder, boolean inEyes, float partialTick) {
        return in(MUZZLES, holder, inEyes, partialTick);
    }

    private static Lens in(Drawn drawn, LivingEntity holder, boolean inEyes, float partialTick) {
        if (inEyes) {
            return fresh(drawn.own) ? drawn.own : null;
        }
        Lens lens = drawn.others.get(holder.getUUID());
        return lens == null || fresh(lens) ? lens : lens.turnedTo(bodyYaw(holder, partialTick));
    }
}
