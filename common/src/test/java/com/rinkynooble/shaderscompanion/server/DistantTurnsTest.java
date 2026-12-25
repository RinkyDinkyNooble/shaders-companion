package com.rinkynooble.shaderscompanion.server;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.rinkynooble.shaderscompanion.far.entity.DistantNet;
import com.rinkynooble.shaderscompanion.far.entity.DistantNet.Entry;
import com.rinkynooble.shaderscompanion.far.entity.DistantNet.Place;
import com.rinkynooble.shaderscompanion.far.entity.DistantNet.Step;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The server's turns with entities that are only pretended, seen as a client sees them: what it holds after each step. */
class DistantTurnsTest {
    private static final double TRACKED = 160.0;

    /** An entity of the pretended level. */
    private static final class Thing implements DistantTurns.Source {
        int id;
        UUID uuid;
        boolean player;
        double x;
        boolean hidden;
        int vehicle = DistantNet.NONE;
        float[] parts;
        final byte[][] gear = new byte[DistantNet.SLOTS][0];
        final Map<Integer, byte[]> items = new HashMap<>();
        DistantTurns.State state = DistantTurns.State.PRESENT;

        Thing(int id, double x) {
            this.id = id;
            this.uuid = new UUID(1, id);
            this.x = x;
        }

        @Override
        public int id() {
            return this.id;
        }

        @Override
        public UUID uuid() {
            return this.uuid;
        }

        @Override
        public int type() {
            return 5;
        }

        @Override
        public boolean player() {
            return this.player;
        }

        @Override
        public double x() {
            return this.x;
        }

        @Override
        public double y() {
            return 64.0;
        }

        @Override
        public double z() {
            return 0.0;
        }

        @Override
        public Place place() {
            return Place.of(this.x, 64.0, 0.0, 0.0F, 0.0F, 0.0F, 0, 15, true);
        }

        @Override
        public int vehicle() {
            return this.vehicle;
        }

        @Override
        public int seat() {
            return 1;
        }

        @Override
        public float[] parts() {
            return this.parts;
        }

        @Override
        public byte[][] gear() {
            return this.gear.clone();
        }

        @Override
        public Map<Integer, byte[]> items(Set<Integer> known) {
            return new HashMap<>(this.items);
        }

        @Override
        public double tracked() {
            return TRACKED;
        }

        @Override
        public boolean hidden() {
            return this.hidden;
        }

        @Override
        public DistantTurns.State state() {
            return this.state;
        }
    }

    private final Map<UUID, Thing> level = new LinkedHashMap<>();
    /** Places whose chunks are loaded though the entity isn't there. */
    private final Set<UUID> emptied = new HashSet<>();
    private final Map<Integer, List<Entry>> held = new LinkedHashMap<>();
    private final List<Step> steps = new ArrayList<>();
    private final DistantTurns.Session session = new DistantTurns.Session(new UUID(0, 0));
    private DistantTurns.Limits limits = new DistantTurns.Limits(64, 64);
    private int tick;

    private final DistantTurns turns = new DistantTurns(new DistantTurns.Game() {
        @Override
        public Collection<DistantTurns.Source> entities(Object in) {
            return new ArrayList<>(level.values());
        }

        @Override
        public boolean missing(Object in, UUID uuid, double x, double z) {
            return emptied.contains(uuid);
        }

        @Override
        public Set<Integer> own(DistantTurns.Session to) {
            return Set.of(1);
        }

        @Override
        public void send(DistantTurns.Session to, DistantNet.Message message) {
            Step step = (Step) message;
            steps.add(step);
            for (int id : step.gone()) {
                assertNotNull(held.remove(id), "gone but never shown: " + id);
            }
            for (Entry entry : step.entries()) {
                if (entry.who() != null) {
                    held.put(entry.id(), new ArrayList<>());
                }
                assertTrue(held.containsKey(entry.id()), "a change of one that isn't shown");
                held.get(entry.id()).add(entry);
            }
        }
    });

    @BeforeEach
    void start() {
        this.session.level = "level";
        this.session.accepted = true;
        this.session.range = 4096;
        this.session.near = 176;
    }

    private Thing add(int id, double x) {
        Thing thing = new Thing(id, x);
        this.level.put(thing.uuid, thing);
        return thing;
    }

    private void run(int ticks) {
        for (int i = 0; i < ticks; i++) {
            this.turns.tick(List.of(this.session), this.tick++, this.limits);
        }
    }

    private Entry last(int id) {
        List<Entry> entries = this.held.get(id);
        return entries.get(entries.size() - 1);
    }

    @Test
    void onlyWhatTheGameDoesntShowIsSent() {
        add(1, 0.0);
        add(2, 50.0);
        add(3, 120.0);
        add(4, 1000.0);
        add(5, 5000.0);
        add(6, 800.0).hidden = true;
        run(DistantTurns.SCAN + 1);
        assertEquals(Set.of(3, 4), this.held.keySet(), "not the player, one near, one too far or a hidden one");
        assertNotNull(this.held.get(4).get(0).who());
        assertEquals(32_000, this.held.get(4).get(0).place().x());
    }

    @Test
    void bothKnowAnEntityWhileItPassesFromOneToTheOther() {
        Thing jet = add(2, 0.0);
        run(DistantTurns.SCAN);
        for (int i = 0; i < 400; i++) {
            jet.x += 4.0;
            run(1);
            assertTrue(jet.x < TRACKED || jet.x > 4096 || this.held.containsKey(2), "nobody shows it at " + jet.x);
        }
        for (int i = 0; i < 400; i++) {
            jet.x -= 4.0;
            run(1);
            assertTrue(jet.x < TRACKED || this.held.containsKey(2), "nobody shows it at " + jet.x);
        }
        assertFalse(this.held.containsKey(2), "home again");
    }

    @Test
    void anEntityAtTheEdgeDoesntComeAndGo() {
        Thing boat = add(2, TRACKED - DistantTurns.MARGIN + 1.0);
        run(100);
        int shown = this.steps.size();
        for (int i = 0; i < 200; i++) {
            boat.x = TRACKED - DistantTurns.MARGIN + (i % 2 == 0 ? 5.0 : -5.0);
            run(1);
        }
        assertEquals(1, this.held.get(2).stream().filter(entry -> entry.who() != null).count());
        assertTrue(this.steps.size() > shown);
    }

    @Test
    void onlyChangesAreSentAndRarelyFromAfar() {
        Thing near = add(2, 200.0);
        Thing far = add(3, 3000.0);
        run(DistantTurns.SCAN + 1);
        int sent = this.steps.size();
        run(100);
        assertEquals(sent, this.steps.size(), "nothing moved");
        this.held.values().forEach(List::clear);
        for (int i = 0; i < 200; i++) {
            near.x += 0.2;
            far.x += 0.2;
            run(1);
        }
        assertEquals(100, this.held.get(2).size(), 5);
        assertEquals(10, this.held.get(3).size(), 1);
        assertNull(last(2).who());
        assertTrue(last(2).items().isEmpty());
        assertNull(last(2).gear());
        assertEquals(DistantNet.SAME, last(2).vehicle());
        assertEquals(DistantTurns.interval(3000.0), last(3).interval());
    }

    @Test
    void detailsFollowAndNothingIsLostBetween() {
        Thing tank = add(2, 400.0);
        tank.parts = new float[]{0.0F, 10.0F, 0.0F};
        tank.items.put(8, new byte[]{1});
        run(DistantTurns.SCAN + 1);
        assertEquals(1, last(2).items().size());
        tank.gear[2] = new byte[]{9};
        tank.items.put(8, new byte[]{2});
        tank.items.put(9, new byte[]{3});
        tank.parts = new float[]{0.0F, 20.0F, 0.0F};
        tank.vehicle = 7;
        this.held.get(2).clear();
        run(DistantTurns.DETAILS + 5);
        List<Entry> after = this.held.get(2);
        assertTrue(after.stream().anyMatch(entry -> entry.partMask() == 0b010 && entry.parts()[0] == 20.0F));
        assertTrue(after.stream().anyMatch(entry -> entry.vehicle() == 7 && entry.seat() == 1));
        assertTrue(after.stream().anyMatch(entry -> entry.gear() != null && entry.gear()[2].length == 1 && entry.gear()[0] == null));
        assertEquals(2, after.stream().mapToInt(entry -> entry.items().size()).sum(), "each change once");
    }

    @Test
    void anItemPastTheLimitIsLeftOutAndTheRestIsSent() {
        Thing tank = add(2, 400.0);
        tank.items.put(1, new byte[DistantNet.MAX_ITEM_BYTES + 1]);
        tank.items.put(2, new byte[]{1});
        run(DistantTurns.SCAN + 1);
        assertEquals(List.of(2), this.held.get(2).get(0).items().stream().map(DistantNet.Item::id).toList());
    }

    @Test
    void aVehicleLeftBehindStaysWhereItWas() {
        Thing tank = add(2, 400.0);
        run(DistantTurns.SCAN + 1);
        tank.state = DistantTurns.State.UNLOADED;
        this.level.clear();
        run(200);
        assertTrue(this.held.containsKey(2));
        assertArrayEquals(new int[]{1, 1}, this.turns.known("level"));
        // Another player who comes later sees it too
        DistantTurns.Session late = new DistantTurns.Session(new UUID(0, 1));
        late.level = "level";
        late.accepted = true;
        late.range = 4096;
        this.held.clear();
        this.turns.tick(List.of(late), this.tick = (this.tick / 5 + 1) * 5, this.limits);
        assertEquals(12_800, this.held.get(2).get(0).place().x());
    }

    @Test
    void itsChunkLoadsAgainWithItOrWithout() {
        Thing tank = add(2, 400.0);
        run(DistantTurns.SCAN + 1);
        tank.state = DistantTurns.State.UNLOADED;
        this.level.clear();
        run(20);
        Thing again = add(9, 400.0);
        again.uuid = tank.uuid;
        this.level.clear();
        this.level.put(tank.uuid, again);
        run(DistantTurns.SCAN + DistantTurns.DECIDE);
        assertEquals(Set.of(9), this.held.keySet(), "the same vehicle under its new id");
        again.state = DistantTurns.State.UNLOADED;
        this.level.clear();
        run(20);
        assertEquals(Set.of(9), this.held.keySet());
        this.emptied.add(tank.uuid);
        run(DistantTurns.SCAN + DistantTurns.DECIDE);
        assertEquals(Set.of(), this.held.keySet(), "somebody took it away");
    }

    @Test
    void whoDiesLogsOutOrHidesIsGone() {
        Thing dead = add(2, 400.0);
        Thing away = add(3, 400.0);
        away.player = true;
        Thing cave = add(4, 400.0);
        run(DistantTurns.SCAN + 1);
        assertEquals(3, this.held.size());
        dead.state = DistantTurns.State.GONE;
        away.state = DistantTurns.State.UNLOADED;
        cave.hidden = true;
        this.level.remove(dead.uuid);
        this.level.remove(away.uuid);
        run(DistantTurns.DECIDE + 1);
        assertEquals(Set.of(), this.held.keySet());
        cave.hidden = false;
        run(DistantTurns.DECIDE + 1);
        assertEquals(Set.of(4), this.held.keySet());
    }

    @Test
    void playersComeFirstThenTheNearest() {
        for (int id = 2; id < 12; id++) {
            add(id, 300.0 + id * 10.0);
        }
        add(50, 3500.0).player = true;
        this.limits = new DistantTurns.Limits(3, 64);
        run(DistantTurns.SCAN + 1);
        assertEquals(Set.of(50, 2, 3), this.held.keySet());
    }

    @Test
    void theRateHoldsAndEverybodyGetsATurn() {
        List<Thing> crowd = new ArrayList<>();
        for (int id = 2; id < 62; id++) {
            crowd.add(add(id, 200.0 + id));
        }
        this.limits = new DistantTurns.Limits(64, 4);
        run(DistantTurns.SCAN * 5);
        assertEquals(60, this.held.size());
        long before = this.session.bytesSent;
        this.held.values().forEach(List::clear);
        for (int i = 0; i < 400; i++) {
            crowd.forEach(thing -> thing.x += 0.1);
            run(1);
        }
        double kbps = (this.session.bytesSent - before) / 1024.0 / 20.0;
        assertTrue(kbps < 5.5, kbps + " KB a second");
        int least = this.held.values().stream().mapToInt(List::size).min().orElse(0);
        int most = this.held.values().stream().mapToInt(List::size).max().orElse(0);
        assertTrue(least > 20 && most <= least * 1.25, "between " + least + " and " + most + " turns each");
    }

    @Test
    void aLevelNobodyLooksAtHoldsNoEntity() {
        add(2, 400.0);
        add(3, 400.0).player = true;
        run(DistantTurns.SCAN + 1);
        this.session.stop();
        run(1);
        assertArrayEquals(new int[]{1, 1}, this.turns.known("level"), "only where the vehicle was");
    }

    @Test
    void aFlierOverheadIsShownPastTheChunkTerrain() {
        assertTrue(DistantTurns.wanted(0.0, 400.0, 0.0, TRACKED, 176, 4096, false));
        assertFalse(DistantTurns.wanted(0.0, 60.0, 0.0, TRACKED, 176, 4096, false));
        // A client that draws fewer chunks than the server sends needs it from where its own end
        assertTrue(DistantTurns.wanted(100.0, 0.0, 0.0, 320.0, 112, 4096, false));
    }
}
