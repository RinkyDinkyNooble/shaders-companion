package com.rinkynooble.shaderscompanion.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.rinkynooble.shaderscompanion.client.far.TestWorld;
import com.rinkynooble.shaderscompanion.compat.ChunkCoords;
import com.rinkynooble.shaderscompanion.far.net.FarNet;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The server's ticks, from the settings to what players are sent, with a game that is only pretended. */
class ShareTurnsTest {
    private static final long SECOND = 1_000_000_000L;
    private static final int SAVED = 1000;

    @TempDir
    Path folder;
    private final TestWorld world = new TestWorld();
    private final List<ShareSession> sessions = new ArrayList<>();
    private final List<FarNet.Message> sent = new ArrayList<>();
    private int hellos;
    private ShareTurns turns;
    private long now = System.nanoTime();

    private final ShareTurns.Game game = new ShareTurns.Game() {
        @Override
        public boolean locate(ShareSession session) {
            return true;
        }

        @Override
        public ShareSession.Terms terms(ShareSession session) {
            return new ShareSession.Terms(ShareConfig.shares(), ShareConfig.RADIUS.get(), ShareConfig.KBPS_PER_PLAYER.get());
        }

        @Override
        public void hello(ShareSession session) {
            hellos++;
            session.terms = terms(session);
            session.epoch++;
            session.stopSending();
        }

        @Override
        public void send(ShareSession session, FarNet.Message message) {
            sent.add(message);
        }

        @Override
        public int viewDistance() {
            return 4;
        }
    };

    @BeforeEach
    void start() {
        ShareConfig.SPEC.load(folder.resolve("common.toml"), null);
        turns = new ShareTurns(game, new ShareWorker(50));
    }

    @AfterEach
    void stop() {
        turns.worker.stop();
        ShareConfig.SPEC.load(folder.resolve("other.toml"), null);
    }

    /** A player at chunk 0, 0 who takes far terrain. */
    private ShareSession joined(TestWorld from) {
        ShareSession session = new ShareSession(new UUID(0, sessions.size()));
        session.saved = from;
        session.terms = game.terms(session);
        session.accepted = true;
        session.acceptedAt = now - 10 * SECOND;
        session.lastRefill = now - 10 * SECOND;
        session.radius = 20;
        session.bytesPerSecond = 1 << 20;
        session.window = 1 << 20;
        sessions.add(session);
        turns.plan(session);
        return session;
    }

    private void tick() {
        now += SECOND / 20;
        turns.tick(sessions, now, SAVED + 100);
    }

    /** Ticks until something is so; the worker runs beside the test. */
    private void await(String what, BooleanSupplier so) throws InterruptedException {
        for (int i = 0; !so.getAsBoolean(); i++) {
            assertTrue(i < 2000, what);
            tick();
            Thread.sleep(5);
        }
    }

    private static void wantAll(ShareSession session) {
        session.want(new FarNet.Want(session.epoch, session.offerId, new long[]{-1, -1, -1, -1}), 4);
    }

    private long columns() {
        return sent.stream().filter(message -> message instanceof FarNet.Column).count();
    }

    @Test
    void savedChunksAreOfferedAndSent() throws InterruptedException {
        world.save(10, 0, Blocks.STONE, SAVED);
        world.save(12, 3, Blocks.DIRT, SAVED);
        // In the player's own view, and past the radius
        world.save(1, 0, Blocks.STONE, SAVED);
        world.save(30, 0, Blocks.STONE, SAVED);
        ShareSession session = joined(world);
        await("an offer", session::offerOut);
        assertEquals(2, session.offerChunks.length);
        wantAll(session);
        await("the columns", () -> columns() == 2);
        assertEquals(2, session.columnsSent, "and none of them empty");
        assertEquals(0, hellos);
    }

    @Test
    void aChangedSettingAppliesToThePlayersOnline() throws InterruptedException {
        world.save(10, 0, Blocks.STONE, SAVED);
        ShareSession session = joined(world);
        await("an offer", session::offerOut);
        wantAll(session);
        ShareConfig.SHARE.set(false);
        sent.clear();
        tick();
        assertEquals(1, hellos);
        assertEquals(false, session.terms.shares());
        for (int i = 0; i < 20; i++) {
            tick();
        }
        assertEquals(1, hellos, "told once");
        assertEquals(List.of(), sent, "and nothing more is sent");
        ShareConfig.SHARE.set(true);
        ShareConfig.RADIUS.set(32);
        tick();
        assertEquals(2, hellos);
        assertEquals(32, session.terms.radius());
    }

    /** A level that closed while the server runs never answers. */
    @Test
    void aReadWithoutAnAnswerIsGivenUpAndOfferedAgain() throws InterruptedException {
        TestWorld closed = new TestWorld() {
            @Override
            public CompletableFuture<Optional<CompoundTag>> read(long chunk) {
                return new CompletableFuture<>();
            }
        };
        closed.save(10, 0, Blocks.STONE, SAVED);
        ShareSession session = joined(closed);
        await("an offer", session::offerOut);
        wantAll(session);
        await("the read is given up", () -> session.notRead == 1);
        assertEquals(0, session.reads.get());
        assertEquals(0, turns.worker.reads.get());
        assertEquals(0, columns());
        turns.plan(session);
        await("offered again", session::offerOut);
        assertEquals(ChunkCoords.pack(10, 0), session.offerChunks[0]);
    }

    @Test
    void aFullWindowAndTheTotalRateHoldColumnsBack() throws InterruptedException {
        for (int i = 0; i < 30; i++) {
            world.save(10 + i % 10, i / 10, Blocks.STONE, SAVED);
        }
        ShareSession session = joined(world);
        session.window = 1;
        await("an offer", session::offerOut);
        wantAll(session);
        await("all are read", () -> session.ready.size() == 29);
        assertEquals(1, columns(), "one may be larger than the window");
        session.inFlight = 0;
        tick();
        assertEquals(2, columns());
        // No window to speak of: the total rate of all players is left
        session.window = 1 << 30;
        ShareConfig.KBPS_TOTAL.set(1);
        tick();
        long after = columns();
        for (int i = 0; i < 3; i++) {
            tick();
        }
        assertTrue(after < 29 && columns() <= after + 3, after + ", then " + columns() + " columns at 1 KB a second, " + session.bytesSent + " bytes");
    }
}
