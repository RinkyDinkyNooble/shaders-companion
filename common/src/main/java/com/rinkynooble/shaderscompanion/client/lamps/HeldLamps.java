package com.rinkynooble.shaderscompanion.client.lamps;

import com.rinkynooble.shaderscompanion.client.game.ClientCalls;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4fc;

/**
 * The lamps players hold, by the lights file ({@link LampConfig}): an item in either hand, or a gun with a lamp on it. Nothing
 * is asked of the server, as the game tells every player what the others hold.
 */
public final class HeldLamps {
    /** The id of the attachment in a gun's laser slot, or null; set where the gun mod is there. */
    public static Function<ItemStack, String> gunLamp = stack -> null;
    /** Whether the gun mod has an attachment of this id; set where it is there. */
    public static Predicate<String> knownAttachment = id -> true;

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
                    boolean inEyes = HandPlace.throughEyes(camera, player, partialTick);
                    HandPlace at = HandPlace.of(level, camera, partialTick, view, player, hand, gun ? Lenses.lamp(player, inEyes, partialTick) : null);
                    out.add(Lamp.at(player.getUUID() + (hand == InteractionHand.MAIN_HAND ? "/main" : "/off"), inEyes, own, at.at(), at.way(), look));
                }
            }
        }
    }
}
