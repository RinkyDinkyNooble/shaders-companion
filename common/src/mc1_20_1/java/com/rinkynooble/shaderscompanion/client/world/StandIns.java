package com.rinkynooble.shaderscompanion.client.world;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.client.far.FarTerrain;
import com.rinkynooble.shaderscompanion.client.settings.Config;
import com.rinkynooble.shaderscompanion.far.entity.DistantNet;
import com.rinkynooble.shaderscompanion.far.entity.EntityParts;
import com.rinkynooble.shaderscompanion.mixin.EntityRidingAccessor;
import com.rinkynooble.shaderscompanion.mixin.LivingEntityPoseAccessor;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

/**
 * Distant entities, the client's side, in the words of Minecraft 1.20.1: for each entity the server shows from afar
 * ({@link DistantNet}) an entity object that is in no level and never ticks. Each client tick it gets the place it had a
 * moment ago on the server ({@link Playback}, {@link ServerClock}), and what its renderer needs besides: how far it walked
 * and turned, its seat, its moving parts. Where the level has the entity itself, that one is drawn instead
 * ({@link #stands}). Main thread only.
 */
public final class StandIns implements DistantNet.ClientSide {
    private static final EquipmentSlot[] SLOTS = EquipmentSlot.values();
    /** Ticks played behind the server besides the entity's interval. */
    private static final int BEHIND = 2;
    /** Between two answers to the server, and between two tries to make an entity whose player isn't in the tab list yet. */
    private static final int ASK_TICKS = 20;
    /** The game's own entities are drawn into the far terrain's picture from this many blocks before the chunk terrain ends. */
    private static final double OVERLAP = 48.0;

    /** One shown entity. */
    private static final class StandIn {
        final int id;
        final DistantNet.Who who;
        final Playback playback = new Playback();
        /** What arrived before the entity could be made. */
        final List<DistantNet.Entry> waiting = new ArrayList<>();
        Entity entity;
        EntityParts reader;
        DistantNet.Place place;
        float[] parts = new float[0];
        float[] partsBefore = new float[0];
        int interval = 1;
        int vehicle = DistantNet.NONE;
        int seat;
        boolean seated;
        int glide;
        boolean moved;
        int triedAt = Integer.MIN_VALUE;

        StandIn(int id, DistantNet.Who who) {
            this.id = id;
            this.who = who;
        }
    }

    /** What the client last told the server, or would. */
    private record Asked(boolean accept, int range, int near) {
    }

    private static Consumer<DistantNet.Message> toServer;
    private static final Map<Integer, StandIn> standIns = new LinkedHashMap<>();
    private static final ServerClock clock = new ServerClock();
    /** Types that failed: left out until the next world. */
    private static final Set<EntityType<?>> broken = new HashSet<>();
    private static ClientLevel level;
    private static DistantNet.Hello hello;
    private static Asked asked;
    private static int askedAt;
    private static int ticks;
    private static long bytes;

    private StandIns() {
    }

    /** At the client's start, with the loader's way to send a message to the server. */
    public static void init(Consumer<DistantNet.Message> send) {
        toServer = send;
        DistantNet.client = new StandIns();
        Distant.stands = StandIns::stands;
        Distant.status = StandIns::status;
    }

    // The server's messages

    @Override
    public void hello(DistantNet.Hello message) {
        forget();
        level = Minecraft.getInstance().level;
        hello = message;
    }

    @Override
    public void step(DistantNet.Step message) {
        if (hello == null || message.epoch() != hello.epoch() || level != Minecraft.getInstance().level) {
            return;
        }
        clock.heard(message.tick());
        for (int id : message.gone()) {
            standIns.remove(id);
        }
        for (DistantNet.Entry entry : message.entries()) {
            bytes += entry.size();
            StandIn standIn = entry.who() == null ? standIns.get(entry.id()) : new StandIn(entry.id(), entry.who());
            if (standIn == null) {
                continue;
            }
            if (entry.who() != null) {
                standIns.put(entry.id(), standIn);
            }
            take(standIn, entry, message.tick());
        }
    }

    private static void take(StandIn standIn, DistantNet.Entry entry, int tick) {
        standIn.interval = entry.interval();
        if (entry.vehicle() != DistantNet.SAME) {
            standIn.vehicle = entry.vehicle();
            standIn.seat = entry.seat();
            standIn.seated = false;
        }
        if (entry.partMask() != 0) {
            int most = 32 - Integer.numberOfLeadingZeros(entry.partMask());
            standIn.parts = java.util.Arrays.copyOf(standIn.parts, Math.max(standIn.parts.length, most));
            int at = 0;
            for (int i = 0; i < most; i++) {
                if ((entry.partMask() >>> i & 1) != 0) {
                    standIn.parts[i] = entry.parts()[at++];
                }
            }
        }
        if (entry.place() != null) {
            standIn.place = entry.place();
        }
        if (standIn.place != null && (entry.place() != null || entry.partMask() != 0)) {
            DistantNet.Place place = standIn.place;
            standIn.playback.add(tick, entry.interval(), place.x() / (double) DistantNet.SCALE, place.y() / (double) DistantNet.SCALE, place.z() / (double) DistantNet.SCALE,
                    DistantNet.Place.degrees(place.yaw()), DistantNet.Place.degrees(place.pitch()), DistantNet.Place.degrees(place.head()), standIn.parts);
        }
        if (entry.gear() != null || !entry.items().isEmpty()) {
            if (standIn.entity == null) {
                standIn.waiting.add(entry);
            } else {
                guarded(standIn, () -> dress(standIn.entity, entry));
            }
        }
    }

    /** What it wears and holds, and its synced data. */
    private static void dress(Entity entity, DistantNet.Entry entry) {
        List<SynchedEntityData.DataValue<?>> values = new ArrayList<>();
        for (DistantNet.Item item : entry.items()) {
            values.add(SynchedEntityData.DataValue.read(new FriendlyByteBuf(Unpooled.wrappedBuffer(item.value())), item.id()));
        }
        if (!values.isEmpty()) {
            entity.getEntityData().assignValues(values);
        }
        for (int slot = 0; entry.gear() != null && slot < DistantNet.SLOTS; slot++) {
            byte[] stack = entry.gear()[slot];
            if (stack != null) {
                entity.setItemSlot(SLOTS[slot], stack.length == 0 ? net.minecraft.world.item.ItemStack.EMPTY : new FriendlyByteBuf(Unpooled.wrappedBuffer(stack)).readItem());
            }
        }
    }

    /** Work on an entity, most of it other mods' code: one that fails is left out, with its type, until the next world. */
    private static void guarded(StandIn standIn, Runnable work) {
        try {
            work.run();
        } catch (RuntimeException | LinkageError e) {
            EntityType<?> type = BuiltInRegistries.ENTITY_TYPE.byId(standIn.who.type());
            standIn.entity = null;
            standIn.waiting.clear();
            if (broken.add(type)) {
                ShadersCompanion.LOGGER.warn("Shaders Companion distant entities: {} can't be shown from afar and is left out", EntityType.getKey(type), e);
            }
        }
    }

    // The client's ticks

    /** The end of each client tick. */
    public static void tick(Minecraft mc) {
        if (mc.level != level) {
            forget();
        }
        if (hello == null || mc.level == null || mc.getConnection() == null || mc.isPaused()) {
            return;
        }
        ticks++;
        ask(mc);
        clock.tick();
        for (StandIn standIn : standIns.values()) {
            if (standIn.entity == null) {
                make(mc, standIn);
            }
            if (standIn.entity != null && !standIn.playback.empty()) {
                guarded(standIn, () -> move(standIn));
            }
        }
        for (StandIn standIn : standIns.values()) {
            if (standIn.entity != null) {
                guarded(standIn, () -> seat(standIn));
            }
        }
    }

    private static void ask(Minecraft mc) {
        if (!hello.shows() || hello.protocol() != DistantNet.PROTOCOL) {
            return;
        }
        boolean want = Config.ENABLED.get() && Config.DISTANT_ENTITIES.get() && FarTerrain.drawMode() != FarTerrain.MODE_NONE;
        Asked now = new Asked(want, Math.min(FarTerrain.farRange(), DistantNet.MAX_RANGE), nearRadius(mc));
        if (now.equals(asked) || asked == null && !want || asked != null && ticks - askedAt < ASK_TICKS) {
            return;
        }
        if (!want) {
            standIns.clear();
        }
        asked = now;
        askedAt = ticks;
        toServer.accept(new DistantNet.Reply(DistantNet.PROTOCOL, hello.epoch(), want, now.range(), now.near()));
    }

    /** The chunk terrain's radius, inside which the far terrain leaves the picture to it (FarCamera.chunkRadius). */
    private static int nearRadius(Minecraft mc) {
        return Math.max(0, mc.options.getEffectiveRenderDistance() - 1) * 16;
    }

    /** Makes the entity, once its type can be: a player's needs their entry in the tab list, for the skin. */
    private static void make(Minecraft mc, StandIn standIn) {
        EntityType<?> type = BuiltInRegistries.ENTITY_TYPE.byId(standIn.who.type());
        if (broken.contains(type) || standIn.triedAt != Integer.MIN_VALUE && ticks - standIn.triedAt < ASK_TICKS) {
            return;
        }
        standIn.triedAt = ticks;
        guarded(standIn, () -> {
            Entity entity;
            if (type == EntityType.PLAYER) {
                PlayerInfo info = mc.getConnection().getPlayerInfo(standIn.who.uuid());
                entity = info == null ? null : new RemotePlayer(mc.level, info.getProfile());
            } else {
                entity = type.create(mc.level);
            }
            if (entity == null) {
                return;
            }
            entity.setId(standIn.id);
            entity.setUUID(standIn.who.uuid());
            standIn.entity = entity;
            standIn.reader = EntityParts.of(entity);
            List<DistantNet.Entry> waiting = List.copyOf(standIn.waiting);
            standIn.waiting.clear();
            waiting.forEach(entry -> dress(entity, entry));
        });
    }

    /** A tick of the entity: where it is now, and what follows from how it got there. */
    private static void move(StandIn standIn) {
        Entity entity = standIn.entity;
        Playback at = standIn.playback;
        at.sample(clock.now() - standIn.interval - BEHIND);
        boolean first = !standIn.moved;
        standIn.moved = true;
        Vec3 before = first ? new Vec3(at.x, at.y, at.z) : entity.position();
        float yaw = first ? at.angle[0] : follow(entity.getYRot(), at.angle[0]);
        float pitch = at.angle[1];
        entity.xo = entity.xOld = before.x;
        entity.yo = entity.yOld = before.y;
        entity.zo = entity.zOld = before.z;
        entity.yRotO = first ? yaw : entity.getYRot();
        entity.xRotO = first ? pitch : entity.getXRot();
        entity.setPos(at.x, at.y, at.z);
        entity.setYRot(yaw);
        entity.setXRot(pitch);
        entity.setDeltaMovement(entity.position().subtract(before));
        entity.setOnGround(standIn.place.grounded());
        entity.tickCount++;
        if (entity instanceof LivingEntity living) {
            live(standIn, living, at.angle[2], first);
        }
        if (standIn.reader != null && at.part.length > 0) {
            float[] now = at.part.clone();
            standIn.reader.write(entity, first || standIn.partsBefore.length != now.length ? now : standIn.partsBefore, now);
            standIn.partsBefore = now;
        }
    }

    /** The same angle, a turn or more away where that is nearer to the last one: renderers go straight from one to the other. */
    private static float follow(float last, float angle) {
        return last + Mth.wrapDegrees(angle - last);
    }

    /** What a mob's or player's own tick would work out: its head and body, its steps, swimming, gliding, dying. */
    private static void live(StandIn standIn, LivingEntity living, float head, boolean first) {
        living.yHeadRotO = first ? head : living.yHeadRot;
        living.yHeadRot = first ? head : follow(living.yHeadRot, head);
        living.yBodyRotO = first ? living.getYRot() : living.yBodyRot;
        if (first) {
            living.yBodyRot = living.getYRot();
        } else {
            // As LivingEntity.tick turns the body: toward where it walks, and no more than 50 degrees from where it looks
            double dx = living.getX() - living.xo;
            double dz = living.getZ() - living.zo;
            float target = living.yBodyRot;
            if (living.isPassenger()) {
                target = living.getYRot();
            } else if (dx * dx + dz * dz > 0.0025) {
                target = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0F;
                float off = Math.abs(Mth.wrapDegrees(living.getYRot()) - Mth.wrapDegrees(target));
                target = off > 95.0F && off < 265.0F ? target - 180.0F : target;
            }
            living.yBodyRot += Mth.wrapDegrees(target - living.yBodyRot) * 0.3F;
            float look = Mth.wrapDegrees(living.getYRot() - living.yBodyRot);
            if (Math.abs(look) > 50.0F) {
                living.yBodyRot += look - Math.signum(look) * 50.0F;
            }
        }
        living.calculateEntityAnimation(false);
        LivingEntityPoseAccessor pose = (LivingEntityPoseAccessor) living;
        pose.shaderscompanion$updateSwimAmount();
        standIn.glide = living.isFallFlying() ? standIn.glide + 1 : 0;
        pose.shaderscompanion$setFallFlyTicks(standIn.glide);
        living.deathTime = living.isDeadOrDying() ? Math.min(20, living.deathTime + 1) : 0;
        if (living instanceof Player player) {
            // The cape hangs
            player.xCloakO = player.xCloak = player.getX();
            player.yCloakO = player.yCloak = player.getY();
            player.zCloakO = player.zCloak = player.getZ();
        }
    }

    /** What it rides, among the other stand-ins or the level's own: set without mounting, which would tell both. */
    private static void seat(StandIn standIn) {
        Entity vehicle = standIn.vehicle == DistantNet.NONE ? null : other(standIn.vehicle);
        if (vehicle == standIn.entity.getVehicle() && standIn.seated) {
            return;
        }
        ((EntityRidingAccessor) standIn.entity).shaderscompanion$setVehicle(vehicle);
        standIn.seated = vehicle != null || standIn.vehicle == DistantNet.NONE;
        StandIn carrier = standIns.get(standIn.vehicle);
        // Only a stand-in is told: the level's own vehicle knows who sits in it
        if (vehicle != null && carrier != null && carrier.entity == vehicle && carrier.reader != null) {
            carrier.reader.sit(vehicle, standIn.entity, standIn.seat);
        }
    }

    private static Entity other(int id) {
        StandIn standIn = standIns.get(id);
        return standIn == null ? null : standIn.entity;
    }

    // What is drawn

    /** The entities to draw into the far terrain's picture. */
    private static List<Distant.Stand> stands() {
        Minecraft mc = Minecraft.getInstance();
        if (standIns.isEmpty() || mc.level != level || level == null || !Config.DISTANT_ENTITIES.get()) {
            return List.of();
        }
        Vec3 camera = mc.gameRenderer.getMainCamera().getPosition();
        double near = nearRadius(mc) - OVERLAP;
        List<Distant.Stand> stands = new ArrayList<>(standIns.size());
        for (StandIn standIn : standIns.values()) {
            Entity shown = standIn.entity;
            Entity real = level.getEntity(standIn.id);
            if (real != null && !real.isRemoved() && real.getUUID().equals(standIn.who.uuid())) {
                // The game draws it itself while its chunk is; past that it takes part here, with its own animation
                if (real.isInvisible() || Math.hypot(real.getX() - camera.x, real.getZ() - camera.z) < near && Math.abs(real.getY() - camera.y) < near) {
                    continue;
                }
                shown = real;
            } else if (shown == null || !standIn.moved || shown.isInvisible()) {
                continue;
            }
            byte light = standIn.place.light();
            stands.add(new Distant.Stand(shown, LightTexture.pack(light & 15, light >> 4 & 15), standIn.place.grounded() ? shown.getRootVehicle().getY() : Double.NaN));
        }
        return stands;
    }

    private static void forget() {
        standIns.clear();
        broken.clear();
        clock.stop();
        hello = null;
        level = null;
        asked = null;
        ticks = 0;
        bytes = 0;
    }

    private static String status() {
        if (hello == null) {
            return "the server doesn't show any (it needs Shaders Companion 4.2 or later)";
        }
        if (hello.protocol() != DistantNet.PROTOCOL) {
            return "this server speaks distant entities protocol " + hello.protocol() + ", this game " + DistantNet.PROTOCOL + " (update the mod on one side)";
        }
        if (!hello.shows()) {
            return "the server shows none here";
        }
        if (asked == null || !asked.accept()) {
            return Config.DISTANT_ENTITIES.get() ? "waiting for the far terrain" : "turned off (distantEntities)";
        }
        long made = standIns.values().stream().filter(standIn -> standIn.entity != null).count();
        return String.format("out to %d blocks; %d shown by the server (%d ready), %.1f KB received%s", Math.min(asked.range(), hello.maxRange()), standIns.size(), made,
                bytes / 1024.0, broken.isEmpty() ? "" : "; left out after errors: " + broken.stream().map(type -> EntityType.getKey(type).toString()).toList());
    }
}
