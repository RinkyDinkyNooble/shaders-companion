package com.rinkynooble.shaderscompanion.client.lamps;

import com.rinkynooble.shaderscompanion.client.game.ClientCalls;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;

/**
 * Where the lenses of the lamps on guns are. Only the gun's own draw knows ({@link #drawn}, from the mixins into the gun mod),
 * and that comes after the lamps are drawn, so a lens is a frame old when it is used. The one in the player's own hands is kept
 * as it lies before their eyes and turned with this frame's camera, or the beam would trail behind every turn; another
 * player's is kept by its place beside them. Render thread only.
 */
public final class Lenses {
    /** Frames a lens stays good for without being drawn again. */
    private static final int KEEP_FRAMES = 2;
    /** Farther from a player's place than this, squared, a gun isn't theirs. */
    private static final double HOLDER_REACH_SQ = 9.0;

    /**
     * A lens.
     *
     * @param place in the player's own hands: before their eyes, as the world is seen; else its place beside its holder
     * @param way   which way it shines, one long, in the same axes
     */
    record Lens(Vector3f place, Vector3f way, boolean muzzle, long frame) {
    }

    private static Lens own;
    private static final Map<UUID, Lens> others = new HashMap<>();
    private static long frame;
    /** While the world is drawn, and a lamp on a gun is asked for: a gun in a menu has no place in the world. */
    private static boolean open;
    private static Matrix4f projection = new Matrix4f();
    private static Matrix4f toWorld = new Matrix4f();
    private static Vec3 camera = Vec3.ZERO;
    private static float partialTick;
    /** Whether the camera looks through the player's own eyes. */
    private static boolean firstPerson;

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
        others.values().removeIf(lens -> frame - lens.frame > KEEP_FRAMES);
        frame++;
    }

    static void forget() {
        open = false;
        own = null;
        others.clear();
    }

    /** Whether anybody wants to know of lenses now. */
    public static boolean wanted() {
        return open;
    }

    /**
     * A gun with a lamp is drawn into the world.
     *
     * @param pose           the lens as it is drawn, in the space before the camera; it shines along its -Z
     * @param inHand         whether this is the gun before the player's own eyes
     * @param handProjection what that gun is drawn with
     * @param muzzle         whether this is the gun's muzzle, for a lamp that isn't drawn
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
        if (inHand) {
            if (firstPerson && better(own, muzzle)) {
                seenAs(place, way, handProjection, projection);
                own = new Lens(place, way, muzzle, frame);
            }
            return;
        }
        toWorld.transformPosition(place);
        toWorld.transformDirection(way).normalize();
        Player holder = holder(place);
        if (holder != null && better(others.get(holder.getUUID()), muzzle)) {
            Vec3 at = holder.getPosition(partialTick);
            place.add((float) (camera.x - at.x), (float) (camera.y - at.y), (float) (camera.z - at.z));
            others.put(holder.getUUID(), new Lens(place, way, muzzle, frame));
        }
    }

    /** Whether this frame's lens stands in place of what there is: a muzzle never in that of a real lens of the same frame. */
    private static boolean better(Lens there, boolean muzzle) {
        return there == null || there.frame != frame || there.muzzle || !muzzle;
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

    /** Whose gun is drawn at this place beside the camera: the nearest player's. */
    private static Player holder(Vector3f place) {
        double x = camera.x + place.x;
        double y = camera.y + place.y;
        double z = camera.z + place.z;
        Player nearest = null;
        double least = HOLDER_REACH_SQ;
        List<? extends Player> players = Minecraft.getInstance().level == null ? List.of() : Minecraft.getInstance().level.players();
        for (Player player : players) {
            Vec3 at = player.getPosition(partialTick);
            double distance = at.distanceToSqr(x, Math.min(Math.max(y, at.y), at.y + player.getBbHeight()), z);
            if (distance < least) {
                least = distance;
                nearest = player;
            }
        }
        return nearest;
    }

    /** The lens before the player's own eyes, or null. */
    static Lens own() {
        return own != null && frame - own.frame <= KEEP_FRAMES ? own : null;
    }

    /** The lens of the gun a player is seen to hold, or null. */
    static Lens of(Player player) {
        Lens lens = others.get(player.getUUID());
        return lens != null && frame - lens.frame <= KEEP_FRAMES ? lens : null;
    }
}
