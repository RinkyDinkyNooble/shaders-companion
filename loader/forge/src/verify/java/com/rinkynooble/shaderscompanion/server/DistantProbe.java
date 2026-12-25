package com.rinkynooble.shaderscompanion.server;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.far.entity.DistantNet;
import com.rinkynooble.shaderscompanion.far.entity.EntityParts;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * Dev runs only (never shipped): distant entities on a real server with a mod's real vehicles, without a player
 * ({@code gradlew :mc1_20_1:forge:runServer -PdevDistant -PdevSbw}). Spawns one of every vehicle the mod's readers know and
 * a few of Minecraft's, shows them to a pretended player far away while some of them move, writes and reads every message as
 * the network would, and logs what each took. Then the server stops.
 */
@Mod.EventBusSubscriber(modid = ShadersCompanion.MOD_ID)
public final class DistantProbe {
    private static final boolean ON = Boolean.getBoolean("shaderscompanion.devDistant");
    private static final int START = 60;
    private static final int STILL = 200;
    private static final int MOVING = 400;

    private static final Map<Integer, Entity> spawned = new HashMap<>();
    private static final Map<Integer, Integer> firstBytes = new HashMap<>();
    private static final Map<Integer, Integer> laterBytes = new HashMap<>();
    private static final List<String> problems = new ArrayList<>();
    private static final DistantTurns.Session session = new DistantTurns.Session(new UUID(0, 0));
    private static final Map<Entity, DistantSource> sources = new HashMap<>();
    private static DistantTurns turns;
    private static int ticks;
    private static long stillBytes;
    private static long movingBytes;
    private static long nanos;
    private static long most;

    private DistantProbe() {
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (!ON || event.phase != TickEvent.Phase.END) {
            return;
        }
        MinecraftServer server = event.getServer();
        ServerLevel level = server.overworld();
        ticks++;
        if (ticks == START) {
            spawn(level);
        }
        if (ticks <= START) {
            return;
        }
        boolean moving = ticks > START + STILL;
        if (moving) {
            for (Entity entity : spawned.values()) {
                entity.setPos(entity.getX() + 0.4, entity.getY(), entity.getZ());
                entity.setYRot(entity.getYRot() + 2.0F);
            }
        }
        long before = session.bytesSent;
        long start = System.nanoTime();
        turns.tick(List.of(session), ticks, new DistantTurns.Limits(512, 1 << 16));
        long took = System.nanoTime() - start;
        if (ticks > START + 25) {
            nanos += took;
            most = Math.max(most, took);
            if (moving) {
                movingBytes += session.bytesSent - before;
            } else {
                stillBytes += session.bytesSent - before;
            }
        }
        if (ticks == START + STILL + MOVING) {
            report();
            server.halt(false);
        }
    }

    private static void spawn(ServerLevel level) {
        List<EntityType<?>> types = new ArrayList<>(List.of(EntityType.BOAT, EntityType.MINECART, EntityType.HORSE, EntityType.ZOMBIE, EntityType.ARMOR_STAND));
        for (EntityType<?> type : BuiltInRegistries.ENTITY_TYPE) {
            if (!EntityType.getKey(type).getNamespace().equals("minecraft") && type != EntityType.PLAYER) {
                types.add(type);
            }
        }
        int at = 0;
        for (EntityType<?> type : types) {
            Entity entity;
            try {
                entity = type.create(level);
            } catch (RuntimeException | LinkageError e) {
                continue;
            }
            if (entity == null || !EntityType.getKey(type).getNamespace().equals("minecraft") && EntityParts.of(entity) == null) {
                continue;
            }
            int x = (at % 8) * 14 - 56;
            int z = (at / 8) * 14 - 40;
            at++;
            level.setChunkForced(x >> 4, z >> 4, true);
            level.getChunk(x >> 4, z >> 4);
            entity.moveTo(x, level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z) + 1, z, 30.0F, 0.0F);
            if (level.addFreshEntity(entity)) {
                spawned.put(entity.getId(), entity);
            } else {
                problems.add(EntityType.getKey(type) + " wasn't spawned");
            }
        }
        session.level = level;
        session.accepted = true;
        session.range = 4096;
        session.near = 176;
        session.x = 900.0;
        session.y = 100.0;
        turns = new DistantTurns(new DistantTurns.Game() {
            @Override
            public Collection<DistantTurns.Source> entities(Object in) {
                List<DistantTurns.Source> found = new ArrayList<>();
                for (Entity entity : spawned.values()) {
                    if (!entity.isRemoved()) {
                        found.add(sources.computeIfAbsent(entity, DistantSource::new));
                    }
                }
                return found;
            }

            @Override
            public boolean missing(Object in, UUID uuid, double x, double z) {
                return false;
            }

            @Override
            public Set<Integer> own(DistantTurns.Session to) {
                return Set.of();
            }

            @Override
            public void send(DistantTurns.Session to, DistantNet.Message message) {
                arrived((DistantNet.Step) message);
            }
        });
    }

    /** As the network does it: to bytes and back, and the synced data and item stacks in it read as the client reads them. */
    @SuppressWarnings("unchecked")
    private static void arrived(DistantNet.Step step) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        step.write(buf);
        int written = buf.readableBytes();
        DistantNet.Kind<DistantNet.Step> kind = (DistantNet.Kind<DistantNet.Step>) DistantNet.KINDS.get(2);
        DistantNet.Step read = kind.read().apply(buf);
        if (buf.readableBytes() != 0) {
            problems.add("a step of " + written + " bytes left " + buf.readableBytes() + " unread");
        }
        for (DistantNet.Entry entry : read.entries()) {
            String name = String.valueOf(EntityType.getKey(spawned.get(entry.id()).getType()));
            (entry.who() != null ? firstBytes : laterBytes).merge(entry.id(), entry.size(), Integer::sum);
            for (DistantNet.Item item : entry.items()) {
                try {
                    FriendlyByteBuf value = new FriendlyByteBuf(Unpooled.wrappedBuffer(item.value()));
                    SynchedEntityData.DataValue.read(value, item.id());
                    if (value.readableBytes() != 0) {
                        problems.add(name + ": synced data " + item.id() + " left " + value.readableBytes() + " bytes unread");
                    }
                } catch (RuntimeException e) {
                    problems.add(name + ": synced data " + item.id() + ": " + e);
                }
            }
        }
    }

    private static void report() {
        StringBuilder text = new StringBuilder("Distant entities probe\n");
        double measuredStill = (STILL - 25) / 20.0;
        double measuredMoving = MOVING / 20.0;
        text.append(String.format("%d spawned, %d shown; %.2f KB a second standing, %.2f KB a second moving (%.0f bytes an entity); server %.3f ms a tick in the mean, %.2f at most%n",
                spawned.size(), firstBytes.size(), stillBytes / 1024.0 / measuredStill, movingBytes / 1024.0 / measuredMoving,
                movingBytes / measuredMoving / Math.max(1, firstBytes.size()), nanos / 1.0e6 / (STILL - 25 + MOVING), most / 1.0e6));
        spawned.forEach((id, entity) -> {
            EntityParts reader = EntityParts.of(entity);
            float[] parts = reader == null || entity.isRemoved() ? new float[0] : reader.read(entity);
            int turned = 0;
            for (float part : parts) {
                turned += part != 0.0F ? 1 : 0;
            }
            text.append(String.format("  %-45s first %5d bytes, later %6d%s%s%n", EntityType.getKey(entity.getType()), firstBytes.getOrDefault(id, 0), laterBytes.getOrDefault(id, 0),
                    parts.length == 0 ? "" : ", " + turned + " of " + parts.length + " parts turned", entity.isRemoved() ? ", gone: " + entity.getRemovalReason() : ""));
        });
        text.append("types that failed: ").append(DistantSource.failed.stream().map(type -> EntityType.getKey(type).toString()).toList()).append("\nproblems: ").append(problems);
        ShadersCompanion.LOGGER.info(text.toString());
    }
}
