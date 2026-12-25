package com.rinkynooble.shaderscompanion.server;

import com.mojang.brigadier.CommandDispatcher;
import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.compat.ChunkCoords;
import com.rinkynooble.shaderscompanion.compat.LevelCalls;
import com.rinkynooble.shaderscompanion.compat.ServerCalls;
import com.rinkynooble.shaderscompanion.far.SavedChunks;
import com.rinkynooble.shaderscompanion.far.WorldIds;
import com.rinkynooble.shaderscompanion.far.net.FarNet;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.storage.LevelResource;

/**
 * Far terrain sharing, the server's side (README "Servers", the protocol in {@link FarNet}'s class comment; settings
 * {@link ShareConfig}): a dedicated server, or a singleplayer world opened to LAN, sends the players who have the mod the
 * world's saved chunks around them for their far terrain, over {@link FarNet}. Every player who enters a level gets a
 * hello (with the world's id, whether the level is shared and the limits), and another whenever the settings that decide
 * those change ({@link #terms}), which ends what was being sent; a client that takes it replies, and from then
 * on its {@link ShareSession} offers it the saved columns within its radius nearest first, then what the server saves
 * new or changed, and sends the ones it wants within its window and both rate limits ({@link ShareTurns}). The heavy part (region tables, reading, packing) runs on
 * {@link ShareWorker}; the server thread only keeps the books. The host of a LAN world is never sent anything (its own
 * game reads the save itself).
 */
public final class FarShare implements FarNet.ServerSide {
    private static MinecraftServer server;
    private static String worldId;
    private static ShareTurns turns;
    private static final Map<UUID, ShareSession> sessions = new HashMap<>();
    private static final Map<ResourceKey<Level>, SavedChunks> saved = new HashMap<>();
    private static boolean warnedProtocol;
    /** The dimensions never shared, and the setting's value they were read from. */
    private static Set<String> excluded = Set.of();
    private static List<? extends String> excludedFrom;
    /** More lines for the {@code /farshare} command: the distant entities', on the lines that have them. */
    public static Supplier<List<String>> more = List::of;

    private FarShare() {
    }

    /**
     * The server side's handlers (at mod construction, on both sides: an integrated server shares on LAN). The loader
     * calls the event methods below: server started and stopping, a level unloaded, a player logged in, out, changed
     * dimension or respawned, a chunk saved, the end of each server tick, the commands.
     */
    public static void init() {
        FarNet.server = new FarShare();
    }

    public static void serverStarted(MinecraftServer started) {
        server = started;
        worldId = null;
        turns = new ShareTurns(new Game(), new ShareWorker());
        excludedFrom = null;
        sessions.clear();
        saved.clear();
    }

    public static void serverStopping() {
        if (turns != null) {
            turns.worker.stop();
        }
        turns = null;
        sessions.clear();
        saved.clear();
        server = null;
    }

    /** A level closed (some mods close dimensions while the server runs): its storage can't be read any more. */
    public static void levelUnloaded(ServerLevel level) {
        saved.values().removeIf(chunks -> chunks.level == level);
    }

    /** A player logged in, changed dimension or respawned: they entered a level. */
    public static void playerEnteredLevel(ServerPlayer player) {
        hello(player);
    }

    public static void playerLoggedOut(ServerPlayer player) {
        sessions.remove(player.getUUID());
    }

    /** Whether this server shares at all: a dedicated server, or an integrated one opened to LAN (with farShare.lan). */
    private static boolean sharing() {
        return server != null && ShareConfig.shares() && (server.isDedicatedServer() || server.isPublished() && ShareConfig.LAN.get());
    }

    /** What this server shares of a level now, by the settings. */
    private static ShareSession.Terms terms(ResourceKey<Level> dimension) {
        return new ShareSession.Terms(sharing() && !excluded(dimension), ShareConfig.RADIUS.get(), ShareConfig.KBPS_PER_PLAYER.get());
    }

    private static boolean excluded(ResourceKey<Level> dimension) {
        List<? extends String> entries = ShareConfig.EXCLUDED_DIMENSIONS.get();
        if (entries != excludedFrom) {
            excludedFrom = entries;
            excluded = new HashSet<>();
            for (String entry : entries) {
                // Without a namespace it is one of Minecraft's: the_nether
                String id = LevelCalls.fullId(entry.trim());
                if (id != null) {
                    excluded.add(id);
                }
                if (id == null || server.levelKeys().stream().noneMatch(key -> LevelCalls.id(key).equals(id))) {
                    ShadersCompanion.LOGGER.warn("Shaders Companion far share: excludedDimensions names {}, but this server has no such dimension now (it has {})", entry,
                            server.levelKeys().stream().map(LevelCalls::id).sorted().toList());
                }
            }
        }
        return excluded.contains(LevelCalls.id(dimension));
    }

    /** A player entered a level, or what is shared there changed: a new session epoch, and the hello (to games with the mod; never the LAN host). */
    private static void hello(ServerPlayer player) {
        if (server == null || turns == null || ServerCalls.isHost(server, player) || !FarNet.present(player)) {
            return;
        }
        ServerLevel level = ServerCalls.level(player);
        ShareSession.Terms terms = terms(level.dimension());
        SavedChunks levelChunks = terms.shares() ? saved.computeIfAbsent(level.dimension(), key -> new SavedChunks(level)) : null;
        if (worldId == null) {
            // Made the first time a player with the mod joins (a singleplayer world gets one only once opened to LAN)
            try {
                worldId = WorldIds.readOrCreate(server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize());
            } catch (java.io.IOException e) {
                // Without an id the hello still goes out (players key the world by the address alone)
                worldId = "";
                ShadersCompanion.LOGGER.warn("Shaders Companion far share: couldn't read or write the world's id: {}", e.toString());
            }
        }
        ShareSession session = sessions.computeIfAbsent(player.getUUID(), ShareSession::new);
        session.reset(player, levelChunks, terms);
        FarNet.send(player, new FarNet.Hello(FarNet.PROTOCOL, session.epoch, worldId, terms.shares(), terms.radius(), terms.kbps()));
    }

    private static ShareSession session(ServerPlayer player, int epoch) {
        ShareSession session = sessions.get(player.getUUID());
        return session != null && session.epoch == epoch && session.player == player ? session : null;
    }

    @Override
    public void reply(ServerPlayer player, FarNet.Reply message) {
        ShareSession session = session(player, message.epoch());
        long now = System.nanoTime();
        // The first reply of a hello always counts; another in the same one (the player turned it off and on) at most every 5 s
        if (session == null || session.accepted || !session.terms.shares() || !message.accept()
                || session.lastReplyEpoch == session.epoch && now - session.lastReplyAt < ShareSession.REPLY_INTERVAL) {
            return;
        }
        if (message.protocol() != FarNet.PROTOCOL) {
            if (!warnedProtocol) {
                warnedProtocol = true;
                ShadersCompanion.LOGGER.info("Shaders Companion far share: {} speaks far terrain protocol {}, this server {}: nothing is shared with such players",
                        ServerCalls.name(player), message.protocol(), FarNet.PROTOCOL);
            }
            return;
        }
        session.accepted = true;
        session.lastReplyAt = now;
        session.lastReplyEpoch = session.epoch;
        session.radius = Math.max(1, Math.min(message.radius(), session.terms.radius()));
        session.bytesPerSecond = Math.max(16, Math.min(message.kbps(), session.terms.kbps())) * 1024L;
        session.window = Math.max(64, Math.min(message.windowKb(), 8192)) * 1024L;
        session.acceptedAt = System.nanoTime();
        session.lastRefill = session.acceptedAt;
        turns.plan(session);
        if (!session.logged) {
            session.logged = true;
            ShadersCompanion.LOGGER.info("Shaders Companion far share: sharing far terrain with {} (radius {} chunks, {} KB a second)", ServerCalls.name(player),
                    session.radius, session.bytesPerSecond / 1024);
        }
    }

    @Override
    public void want(ServerPlayer player, FarNet.Want message) {
        ShareSession session = session(player, message.epoch());
        if (session != null && session.accepted) {
            session.want(message, server.getPlayerList().getViewDistance());
        }
    }

    @Override
    public void ack(ServerPlayer player, FarNet.Ack message) {
        ShareSession session = session(player, message.epoch());
        if (session != null) {
            session.inFlight = Math.max(0, session.inFlight - message.bytes());
        }
    }

    @Override
    public void stop(ServerPlayer player, FarNet.Stop message) {
        ShareSession session = session(player, message.epoch());
        if (session != null && session.accepted) {
            ShadersCompanion.LOGGER.debug("Shaders Companion far share: {} stopped taking far terrain ({})", ServerCalls.name(player), message.reason());
            session.stopSending();
        }
    }

    /** A chunk was saved (the server thread): a complete chunk is offered to the players for whom it is far terrain. */
    public static void chunkSaved(ServerLevel level, ChunkAccess chunk) {
        if (server == null || sessions.isEmpty() || !ShareConfig.UPDATES.get() || !LevelCalls.isFull(chunk) || !server.isSameThread()) {
            return;
        }
        long pos = ChunkCoords.pack(chunk.getPos());
        int now = (int) (System.currentTimeMillis() / 1000L);
        int viewDistance = server.getPlayerList().getViewDistance();
        for (ShareSession session : sessions.values()) {
            if (session.accepted && session.dimension == level.dimension() && session.farFor(pos, viewDistance)) {
                session.push(pos, now);
            }
        }
    }

    /** Each server tick. */
    public static void serverTick() {
        if (server != null && turns != null && !sessions.isEmpty()) {
            turns.tick(sessions.values(), System.nanoTime(), (int) (System.currentTimeMillis() / 1000L));
        }
    }

    /** The game as the server tick sees it. */
    private static final class Game implements ShareTurns.Game {
        @Override
        public boolean locate(ShareSession session) {
            if (session.player.isRemoved()) {
                return false;
            }
            session.moved();
            return true;
        }

        @Override
        public ShareSession.Terms terms(ShareSession session) {
            return FarShare.terms(session.dimension);
        }

        @Override
        public void hello(ShareSession session) {
            FarShare.hello(session.player);
        }

        @Override
        public void send(ShareSession session, FarNet.Message message) {
            FarNet.send(session.player, message);
        }

        @Override
        public int viewDistance() {
            return server.getPlayerList().getViewDistance();
        }
    }

    // The admin command

    public static void registerCommands(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("farshare").requires(ServerCalls.gamemasters())
                .executes(context -> {
                    for (String line : status()) {
                        context.getSource().sendSuccess(() -> Component.literal(line), false);
                    }
                    return 1;
                }));
    }

    /** The {@code /farshare} lines: the settings, the worker and each player's session. */
    static String[] status() {
        List<String> lines = new ArrayList<>();
        if (server == null || turns == null) {
            return new String[]{"Far terrain sharing: no server running"};
        }
        ShareWorker worker = turns.worker;
        lines.add(String.format("Far terrain sharing: %s; radius %d chunks, %d KB/s a player, %s in all; updates %s; enclosed blocks %s",
                sharing() ? "on" : "off" + (server.isDedicatedServer() ? "" : " (a singleplayer world shares only while open to LAN)"), ShareConfig.RADIUS.get(),
                ShareConfig.KBPS_PER_PLAYER.get(), ShareConfig.KBPS_TOTAL.get() == 0 ? "no limit" : ShareConfig.KBPS_TOTAL.get() + " KB/s",
                ShareConfig.UPDATES.get() ? "on" : "off", ShareConfig.HIDE_ENCLOSED.get() ? "hidden" : "sent"));
        if (ShareConfig.SPEC.broken() != null) {
            lines.add("Problem: " + ShareConfig.SPEC.broken());
        }
        lines.add(String.format("Worker: %d columns packed (%.2f ms each), %d from its cache (%d MB), %d tasks waiting, %d reads in flight, %d failures",
                worker.packed, worker.packed == 0 ? 0.0 : worker.packNanos / 1.0e6 / worker.packed, worker.cacheHits, worker.cacheBytes() >> 20, worker.queued(),
                worker.reads.get(), worker.failures));
        for (ShareSession s : sessions.values()) {
            lines.add(String.format("%s in %s: %s; %d columns sent (%.1f MB), %d not complete, %d reads given up; last plan %d columns around %d, %d%s; %d offered (%d new or changed; "
                            + "%d left out as the game's own chunks, %d as offered before), %d wanted, %d to offer, %d waiting to be read; epoch %d, %d plans queued (epochs %s), removed %s, ticked %d",
                    ServerCalls.name(s.player), LevelCalls.id(s.dimension), !s.terms.shares() ? "not shared here" : s.accepted ? "taking it" : "not taking it",
                    s.columnsSent, s.bytesSent / 1048576.0, s.notComplete, s.notRead, s.lastPlan, s.planCenterX, s.planCenterZ, s.planning ? " (planning)" : "", s.offeredTotal,
                    s.pushesOffered, s.skippedNotFar, s.skippedOffered, s.wantedTotal, s.toOffer(), s.wanted.size(), s.epoch, s.plans.size(),
                    s.plans.stream().map(pl -> Integer.toString(pl.epoch())).toList(), s.player.isRemoved(), s.ticked));
        }
        lines.addAll(more.get());
        return lines.toArray(new String[0]);
    }
}
