package com.rinkynooble.shaderscompanion.client.lamps;

import com.rinkynooble.shaderscompanion.client.game.ClientCalls;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;

/**
 * Where the lenses of the lamps on guns are, and the guns' muzzles. Only the gun's own draw knows ({@link #drawn}, from the mixins into the gun mod),
 * and that comes after the lamps are drawn, so both are a frame old when they are used. The one in the player's own hands is kept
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
    record Lens(Vector3f place, Vector3f way, long frame) {
    }

    /** The last ones drawn: before the player's own eyes, and in the hands of players seen from outside. */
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
        LAMPS.others.values().removeIf(lens -> !fresh(lens));
        MUZZLES.others.values().removeIf(lens -> !fresh(lens));
        frame++;
    }

    static void forget() {
        open = false;
        for (Drawn drawn : List.of(LAMPS, MUZZLES)) {
            drawn.own = null;
            drawn.others.clear();
        }
    }

    /** Whether anybody wants to know of lenses now. */
    public static boolean wanted() {
        return open;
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
                drawn.own = new Lens(place, way, frame);
            }
            return;
        }
        toWorld.transformPosition(place);
        toWorld.transformDirection(way).normalize();
        Player holder = holder(place);
        if (holder != null) {
            Vec3 at = holder.getPosition(partialTick);
            place.add((float) (camera.x - at.x), (float) (camera.y - at.y), (float) (camera.z - at.z));
            drawn.others.put(holder.getUUID(), new Lens(place, way, frame));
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

    private static boolean fresh(Lens lens) {
        return lens != null && frame - lens.frame <= KEEP_FRAMES;
    }

    /** The lens of the lamp on the gun somebody holds, or its muzzle where it shows no lamp; null while the gun isn't drawn. */
    static Lens lamp(LivingEntity holder, boolean inEyes) {
        Lens lens = in(LAMPS, holder, inEyes);
        return lens != null ? lens : muzzle(holder, inEyes);
    }

    /** The muzzle of the gun somebody holds; null while it isn't drawn. {@code inEyes}: before the player's own eyes. */
    static Lens muzzle(LivingEntity holder, boolean inEyes) {
        return in(MUZZLES, holder, inEyes);
    }

    private static Lens in(Drawn drawn, LivingEntity holder, boolean inEyes) {
        Lens lens = inEyes ? drawn.own : drawn.others.get(holder.getUUID());
        return fresh(lens) ? lens : null;
    }
}
