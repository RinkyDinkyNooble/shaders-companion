package com.rinkynooble.shaderscompanion.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.rinkynooble.shaderscompanion.TestGame;
import com.rinkynooble.shaderscompanion.far.net.FarNet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** What a player is offered: every column once, with its own save time, and again when it got lost. */
class ShareSessionTest {
    private static final int VIEW = 10;
    private static final int NOW = 10_000;
    private ShareSession session;

    /** The view distance is asked of Minecraft's ChunkMap, which needs the registries. */
    @BeforeAll
    static void game() {
        TestGame.start();
    }

    @BeforeEach
    void session() {
        session = new ShareSession(new UUID(1, 2));
        session.epoch = 4;
        session.radius = 64;
    }

    /** Up to 2,000 chunks past the view distance and within the radius. */
    private static long chunk(int i) {
        return ChunkPos.asLong(15 + i % 40, i / 40 - 25);
    }

    private static ShareSession.Plan plan(int columns) {
        long[] chunks = new long[columns];
        int[] stamps = new int[columns];
        for (int i = 0; i < columns; i++) {
            chunks[i] = chunk(i);
            stamps[i] = 1000 + i;
        }
        return new ShareSession.Plan(4, 0, 0, chunks, stamps);
    }

    private static FarNet.Want want(FarNet.Offer offer, boolean all) {
        return new FarNet.Want(offer.epoch(), offer.id(), all ? new long[]{-1, -1, -1, -1} : new long[4]);
    }

    /** Every offer until there is none, all of it wanted or turned down; the columns with the times they were offered with. */
    private Map<Long, Integer> offers(boolean wanted) {
        Map<Long, Integer> offered = new HashMap<>();
        FarNet.Offer offer;
        while ((offer = session.nextOffer(VIEW, NOW)) != null) {
            assertTrue(offer.chunks().length <= FarNet.MAX_OFFER);
            for (int i = 0; i < offer.chunks().length; i++) {
                assertNull(offered.put(offer.chunks()[i], offer.stamps()[i]));
            }
            session.want(want(offer, wanted), VIEW);
        }
        return offered;
    }

    @Test
    void aChangedColumnIsOfferedWithItsOwnSaveTime() {
        Map<Long, Integer> saved = new HashMap<>();
        for (int i = 0; i < 2000; i++) {
            session.push(chunk(i), 5000 + i);
            saved.put(chunk(i), 5000 + i);
        }
        assertEquals(saved, offers(true));
        assertEquals(2000, session.wanted.size());
        while (!session.wanted.isEmpty()) {
            assertEquals(saved.get(session.wanted.dequeueLong()), session.wantedStamps.dequeueInt());
        }
    }

    @Test
    void whatWaitsIsBounded() {
        for (int i = 0; i < 3 * ShareSession.MAX_PUSHES; i++) {
            session.push(i, 1);
        }
        assertEquals(ShareSession.MAX_PUSHES, session.pushes.size());
    }

    @Test
    void aPlanIsOfferedOnce() {
        session.newPlan(plan(1500));
        assertEquals(1500, offers(false).size());
        // The next plan around the same place: the player has what they turned down, and saves a moment apart are one
        ShareSession.Plan next = plan(1500);
        next.stamps()[7] += 2;
        next.stamps()[8] += 60;
        session.newPlan(next);
        assertEquals(Set.of(chunk(8)), offers(false).keySet());
    }

    @Test
    void whatThePlayerLeftBehindIsOfferedAgain() {
        session.newPlan(plan(200));
        FarNet.Offer offer = session.nextOffer(VIEW, NOW);
        assertEquals(200, offer.chunks().length);
        // They fly off before their answer, and their game wants none of it any more
        session.chunkX = 5000;
        session.want(want(offer, false), VIEW);
        session.chunkX = 0;
        session.newPlan(plan(200));
        assertEquals(200, offers(false).size());
    }

    @Test
    void anOfferWithoutAnAnswerIsMadeAgain() {
        session.newPlan(plan(250));
        FarNet.Offer first = session.nextOffer(VIEW, NOW);
        session.offerTimedOut();
        // Its answer comes too late
        session.want(want(first, true), VIEW);
        assertTrue(session.wanted.isEmpty());
        assertEquals(250, offers(true).size());
    }

    @Test
    void aColumnThatCouldNotBeReadIsOfferedAgain() {
        session.newPlan(plan(100));
        offers(true);
        session.notOffered(chunk(3), 1003);
        // Offered with another time meanwhile: that offer stands
        session.notOffered(chunk(4), 999);
        session.newPlan(plan(100));
        assertEquals(Map.of(chunk(3), 1003), offers(true));
    }

    @Test
    void onlyTheOfferOutCanBeAnswered() {
        session.newPlan(plan(10));
        FarNet.Offer offer = session.nextOffer(VIEW, NOW);
        assertNotNull(offer);
        session.want(new FarNet.Want(4, offer.id() + 1, new long[]{-1}), VIEW);
        assertTrue(session.offerOut());
        session.want(new FarNet.Want(4, offer.id(), new long[]{-1}), VIEW);
        session.want(new FarNet.Want(4, offer.id(), new long[]{-1}), VIEW);
        assertEquals(10, session.wanted.size());
    }
}
