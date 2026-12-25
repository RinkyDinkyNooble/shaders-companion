package com.rinkynooble.shaderscompanion.server;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.compat.LevelCalls;
import com.rinkynooble.shaderscompanion.compat.ServerCalls;
import com.rinkynooble.shaderscompanion.far.entity.Choice;
import com.rinkynooble.shaderscompanion.far.entity.DistantNet;
import com.rinkynooble.shaderscompanion.far.entity.EntityParts;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.ChunkPos;

/**
 * Distant entities, the server's side (README "Servers", the protocol in {@link DistantNet}'s class comment; settings
 * {@link ShareConfig}): a dedicated server or a singleplayer world, open to LAN or not, tells the players who have the mod
 * where chosen entities are beyond what the game shows them. Which and when is {@link DistantTurns}' part; this is the
 * server's: its events, players and entities. Server thread only.
 */
public final class DistantShare {
    /** The loader's channel. */
    public interface Transport {
        void send(ServerPlayer player, DistantNet.Message message);

        /** Whether a player's game has the channel. */
        boolean present(ServerPlayer player);
    }

    /** A client's replies are taken at most this often (nanoseconds); it asks again with what holds by then. */
    private static final long REPLY_INTERVAL = 200_000_000L;

    private static Transport transport;
    private static MinecraftServer server;
    private static DistantTurns turns;
    private static final Map<UUID, DistantTurns.Session> sessions = new LinkedHashMap<>();
    /** The entity of each known one, by its object, so that it stays the same while the entity is loaded. */
    private static final Map<Entity, DistantSource> sources = new IdentityHashMap<>();
    // The settings as last read, and what follows from them
    private static List<? extends String> choiceFrom;
    private static Choice choice;
    private static final Map<EntityType<?>, Boolean> chosenTypes = new HashMap<>();
    private static List<? extends String> excludedFrom;
    private static final Set<String> excluded = new HashSet<>();
    private static List<Object> told;

    private DistantShare() {
    }

    /** Once, at mod construction, on both sides. */
    public static void init(Transport channel) {
        transport = channel;
    }

    // The server's events

    public static void serverStarted(MinecraftServer started) {
        serverStopping();
        server = started;
        turns = new DistantTurns(new Game());
        told = null;
        choiceFrom = null;
    }

    public static void serverStopping() {
        server = null;
        turns = null;
        sessions.clear();
        sources.clear();
        chosenTypes.clear();
        DistantSource.failed.clear();
    }

    public static void levelUnloaded(ServerLevel level) {
        if (turns != null) {
            turns.forget(level);
            sources.keySet().removeIf(entity -> entity.level() == level);
        }
    }

    /** A player logged in, changed dimension or respawned. */
    public static void playerEnteredLevel(ServerPlayer player) {
        if (server == null || turns == null || player.connection == null || !ServerCalls.isHost(server, player) && !transport.present(player)) {
            return;
        }
        DistantTurns.Session session = sessions.computeIfAbsent(player.getUUID(), DistantTurns.Session::new);
        session.stop();
        session.epoch++;
        session.level = ServerCalls.level(player);
        transport.send(player, new DistantNet.Hello(DistantNet.PROTOCOL, session.epoch, shows(ServerCalls.level(player)), ShareConfig.DISTANT_RANGE.get()));
    }

    public static void playerLoggedOut(ServerPlayer player) {
        sessions.remove(player.getUUID());
    }

    /** A client's answer to the hello, or a new one because its settings changed. */
    public static void reply(ServerPlayer player, DistantNet.Message message) {
        if (!(message instanceof DistantNet.Reply reply) || player == null) {
            return;
        }
        DistantTurns.Session session = sessions.get(player.getUUID());
        long now = System.nanoTime();
        if (session == null || session.epoch != reply.epoch() || session.lastReplyAt != 0 && now - session.lastReplyAt < REPLY_INTERVAL) {
            return;
        }
        session.lastReplyAt = now;
        if (!reply.accept() || reply.protocol() != DistantNet.PROTOCOL || !shows(ServerCalls.level(player))) {
            session.stop();
            return;
        }
        session.range = Math.min(reply.range(), ShareConfig.DISTANT_RANGE.get());
        session.near = reply.near();
        session.accepted = true;
        if (!session.logged) {
            session.logged = true;
            ShadersCompanion.LOGGER.info("Shaders Companion distant entities: {} sees them out to {} blocks", ServerCalls.name(player), session.range);
        }
    }

    /** The end of each server tick. A failure ends this for the server's run, never the server. */
    public static void serverTick() {
        if (server == null || turns == null) {
            return;
        }
        try {
            turn();
        } catch (RuntimeException e) {
            ShadersCompanion.LOGGER.error("Shaders Companion distant entities: stopped after an error, until the server starts again", e);
            turns = null;
            sessions.clear();
            sources.clear();
        }
    }

    private static void turn() {
        // The settings changed: every player hears of it anew
        List<Object> settings = List.of(ShareConfig.showsEntities(), ShareConfig.DISTANT_RANGE.get(), ShareConfig.DISTANT_EXCLUDED_DIMENSIONS.get(),
                ShareConfig.DISTANT_CHOICE.get());
        if (!settings.equals(told)) {
            boolean first = told == null;
            told = settings;
            if (!first) {
                for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                    playerEnteredLevel(player);
                }
            }
        }
        if (sessions.isEmpty()) {
            return;
        }
        for (DistantTurns.Session session : sessions.values()) {
            ServerPlayer player = server.getPlayerList().getPlayer(session.player);
            if (player == null || ServerCalls.level(player) != session.level) {
                session.stop();
                continue;
            }
            session.x = player.getX();
            session.y = player.getEyeY();
            session.z = player.getZ();
        }
        turns.tick(sessions.values(), server.getTickCount(), new DistantTurns.Limits(ShareConfig.DISTANT_MOST.get(), ShareConfig.DISTANT_KBPS.get()));
        if (server.getTickCount() % DistantTurns.SCAN == 0) {
            sources.values().removeIf(source -> source.state() != DistantTurns.State.PRESENT);
        }
    }

    // The settings

    private static boolean shows(ServerLevel level) {
        if (!ShareConfig.showsEntities()) {
            return false;
        }
        List<? extends String> entries = ShareConfig.DISTANT_EXCLUDED_DIMENSIONS.get();
        if (entries != excludedFrom) {
            excludedFrom = entries;
            excluded.clear();
            entries.forEach(entry -> excluded.add(String.valueOf(LevelCalls.fullId(entry.trim()))));
        }
        return !excluded.contains(LevelCalls.dimension(level));
    }

    private static boolean chosen(Entity entity) {
        List<? extends String> entries = ShareConfig.DISTANT_CHOICE.get();
        if (entries != choiceFrom) {
            choiceFrom = entries;
            choice = new Choice(entries);
            chosenTypes.clear();
            if (!choice.unknown.isEmpty()) {
                ShadersCompanion.LOGGER.warn("Shaders Companion distant entities: not an entity, a mod, a tag or a group: {}", choice.unknown);
            }
        }
        return chosenTypes.computeIfAbsent(entity.getType(), type -> {
            EntityParts parts = EntityParts.of(entity);
            return choice.has(EntityType.getKey(type).toString(), parts == null ? null : parts.group(), tag -> type.is(LevelCalls.tag(Registries.ENTITY_TYPE, tag)));
        });
    }

    /** The server's tags were loaded again: what a tag chooses may be others. */
    public static void tagsChanged() {
        choiceFrom = null;
    }

    /** The game as the turns see it. */
    private static final class Game implements DistantTurns.Game {
        @Override
        public Collection<DistantTurns.Source> entities(Object level) {
            Set<DistantTurns.Source> found = new java.util.LinkedHashSet<>();
            for (Entity entity : ((ServerLevel) level).getAllEntities()) {
                if (entity == null || entity.isRemoved() || DistantSource.failed.contains(entity.getType()) || !chosen(entity)) {
                    continue;
                }
                // What it rides comes with it, down to what stands on the ground
                for (Entity shown = entity; shown != null; shown = shown.getVehicle()) {
                    EntityParts parts = EntityParts.of(shown);
                    if (parts == null || !parts.shownElsewhere()) {
                        found.add(sources.computeIfAbsent(shown, DistantSource::new));
                    }
                }
            }
            return found;
        }

        @Override
        public boolean missing(Object level, UUID uuid, double x, double z) {
            ServerLevel in = (ServerLevel) level;
            return in.areEntitiesLoaded(ChunkPos.asLong((int) Math.floor(x) >> 4, (int) Math.floor(z) >> 4)) && in.getEntity(uuid) == null;
        }

        @Override
        public Set<Integer> own(DistantTurns.Session session) {
            Set<Integer> ids = new HashSet<>();
            for (Entity entity = server.getPlayerList().getPlayer(session.player); entity != null; entity = entity.getVehicle()) {
                ids.add(entity.getId());
            }
            return ids;
        }

        @Override
        public void send(DistantTurns.Session session, DistantNet.Message message) {
            ServerPlayer player = server.getPlayerList().getPlayer(session.player);
            if (player != null) {
                transport.send(player, message);
            }
        }
    }

    /** The {@code /farshare} command's lines about distant entities. */
    public static List<String> status() {
        List<String> lines = new ArrayList<>();
        if (turns == null) {
            return lines;
        }
        lines.add(String.format("Distant entities: %s; out to %d blocks, at most %d a player, %d KB/s a player; %s", ShareConfig.showsEntities() ? "on" : "off",
                ShareConfig.DISTANT_RANGE.get(), ShareConfig.DISTANT_MOST.get(), ShareConfig.DISTANT_KBPS.get(), String.join(", ", ShareConfig.DISTANT_CHOICE.get())));
        for (DistantTurns.Session session : sessions.values()) {
            ServerPlayer player = server.getPlayerList().getPlayer(session.player);
            int[] known = turns.known(session.level);
            lines.add(String.format("%s: %s; shown %d of %d known here (%d of those in unloaded chunks), %d steps sent (%.1f KB)",
                    player == null ? session.player : ServerCalls.name(player), session.accepted ? "sees them out to " + session.range + " blocks" : "doesn't take them",
                    session.count(), known[0], known[1], session.steps, session.bytesSent / 1024.0));
        }
        return lines;
    }
}
