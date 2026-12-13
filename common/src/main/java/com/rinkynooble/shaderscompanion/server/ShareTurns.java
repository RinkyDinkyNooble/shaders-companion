package com.rinkynooble.shaderscompanion.server;

import com.rinkynooble.shaderscompanion.far.net.FarNet;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import net.minecraft.world.level.ChunkPos;

/**
 * What the far terrain sharing does in a server tick, session by session: a new hello where the settings changed what is
 * shared, then plans, offers, reads and sends, within the player's window and both rate limits. The sessions take turns
 * at the total limit, a different one first each tick. Server thread only.
 */
final class ShareTurns {
    /** What the turns ask of the game ({@link FarShare}). */
    interface Game {
        /** Takes the player's place into the session; false when the player is gone (dead, or between two levels: a hello follows). */
        boolean locate(ShareSession session);

        /** What the settings share now of the level the session is for. */
        ShareSession.Terms terms(ShareSession session);

        /** Starts the session over with what is shared now, and tells the player. */
        void hello(ShareSession session);

        void send(ShareSession session, FarNet.Message message);

        int viewDistance();
    }

    private final Game game;
    final ShareWorker worker;
    private double totalTokens;
    private long lastTotalRefill;
    /** The sessions in this tick's order, and where the next tick starts in it. */
    private final List<ShareSession> order = new ArrayList<>();
    private int firstInOrder;

    ShareTurns(Game game, ShareWorker worker) {
        this.game = game;
        this.worker = worker;
    }

    /** Has the worker plan what to offer around the player's place. */
    void plan(ShareSession session) {
        session.planning = true;
        session.planCenterX = session.chunkX;
        session.planCenterZ = session.chunkZ;
        worker.plan(session, session.epoch, session.saved, session.planCenterX, session.planCenterZ, session.radius);
    }

    /** One tick; {@code now} in nanoseconds, {@code nowSeconds} since 1970. */
    void tick(Collection<ShareSession> sessions, long now, int nowSeconds) {
        long totalRate = ShareConfig.KBPS_TOTAL.get() * 1024L;
        if (totalRate > 0) {
            totalTokens = Math.min(totalRate, totalTokens + totalRate * ((now - lastTotalRefill) / 1.0e9));
        } else {
            // No total limit: nothing is drawn from it (a limit set later starts from empty, not from a debt)
            totalTokens = 0;
        }
        lastTotalRefill = now;
        // A different session first each tick, so the total rate limit doesn't always serve the same players
        order.clear();
        order.addAll(sessions);
        int count = order.size();
        int first = Math.floorMod(firstInOrder++, Math.max(1, count));
        for (int i = 0; i < count; i++) {
            ShareSession session = order.get((first + i) % count);
            if (!game.locate(session)) {
                continue;
            }
            if (!session.terms.equals(game.terms(session))) {
                game.hello(session);
            }
            if (session.accepted) {
                session.ticked++;
                takePlans(session);
                if (!session.starting(now)) {
                    offer(session, now, nowSeconds);
                    read(session);
                    send(session, now, totalRate);
                }
            }
        }
        order.clear();
    }

    /** Takes the worker's plans, and asks for a new one when the player has moved on. */
    private void takePlans(ShareSession session) {
        // The newest one wins
        ShareSession.Plan plan;
        while ((plan = session.plans.poll()) != null) {
            if (plan.epoch() == session.epoch) {
                session.newPlan(plan);
            }
        }
        if (!session.planning && Math.max(Math.abs(session.chunkX - session.planCenterX), Math.abs(session.chunkZ - session.planCenterZ)) > ShareSession.REPLAN_CHUNKS) {
            plan(session);
        }
    }

    /** The next offer, once the last is answered (or given up: its columns are offered again) and the wanted backlog is small. */
    private void offer(ShareSession session, long now, int nowSeconds) {
        if (session.offerOut() && now - session.offerSentAt > ShareSession.OFFER_TIMEOUT) {
            session.offerTimedOut();
        }
        if (!session.offerOut() && session.wanted.size() < ShareSession.MAX_WANTED - FarNet.MAX_OFFER) {
            FarNet.Offer offer = session.nextOffer(game.viewDistance(), nowSeconds);
            if (offer != null) {
                session.offerSentAt = now;
                game.send(session, offer);
            }
        }
    }

    /** Has the worker read what is wanted: a few columns a player, a few in all, while little waits to be sent. */
    private void read(ShareSession session) {
        boolean hide = ShareConfig.HIDE_ENCLOSED.get();
        while (!session.wanted.isEmpty() && session.reads.get() < ShareSession.MAX_READS && worker.reads.get() < ShareWorker.MAX_READS
                && session.ready.size() < ShareSession.MAX_READY) {
            worker.pack(session, session.epoch, session.saved, session.wanted.dequeueLong(), session.wantedStamps.dequeueInt(), hide);
        }
    }

    /** Sends what is read, within the window and both rate limits (a column may overdraw them once). */
    private void send(ShareSession session, long now, long totalRate) {
        session.tokens = Math.min(session.bytesPerSecond, session.tokens + session.bytesPerSecond * ((now - session.lastRefill) / 1.0e9));
        session.lastRefill = now;
        ShareSession.Ready ready;
        while ((ready = session.ready.peek()) != null) {
            if (ready.epoch() != session.epoch) {
                session.ready.poll();
                continue;
            }
            if (ready.data() == ShareWorker.NOT_READ) {
                session.ready.poll();
                session.notOffered(ready.pos(), ready.stamp());
                session.notRead++;
                continue;
            }
            int size = ready.data().length + 16;
            if (session.inFlight > 0 && session.inFlight + size > session.window || session.tokens <= 0 || totalRate > 0 && totalTokens <= 0) {
                break;
            }
            session.ready.poll();
            game.send(session, new FarNet.Column(session.epoch, ChunkPos.getX(ready.pos()), ChunkPos.getZ(ready.pos()), ready.stamp(), ready.data()));
            session.tokens -= size;
            if (totalRate > 0) {
                totalTokens -= size;
            }
            session.inFlight += size;
            session.bytesSent += size;
            if (ready.data().length == 0) {
                session.notComplete++;
            } else {
                session.columnsSent++;
            }
        }
    }
}
