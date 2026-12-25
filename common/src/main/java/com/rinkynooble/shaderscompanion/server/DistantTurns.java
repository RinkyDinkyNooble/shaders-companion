package com.rinkynooble.shaderscompanion.server;

import com.rinkynooble.shaderscompanion.far.entity.DistantNet;
import com.rinkynooble.shaderscompanion.far.entity.DistantNet.Entry;
import com.rinkynooble.shaderscompanion.far.entity.DistantNet.Item;
import com.rinkynooble.shaderscompanion.far.entity.DistantNet.Place;
import com.rinkynooble.shaderscompanion.far.entity.DistantNet.Who;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Distant entities, the server's turns: which chosen entities each player is shown beyond what the game shows them, and
 * what is sent of them each tick. The game is behind {@link Game} and {@link Source}. Server thread only.
 * <p>
 * Each entity is known once per level ({@link Known}) with a count that goes up with every change and, for each thing
 * known of it, the count at its last change. A player's {@link Shown} remembers the count they were last sent, so what is
 * new to them is what changed since, without a copy per player.
 */
public final class DistantTurns {
    /** Ticks between two looks through a level's entities, and between two decisions on what a player is shown. */
    static final int SCAN = 20;
    static final int DECIDE = 5;
    /** Ticks between two reads of what an entity wears and of its synced data. */
    static final int DETAILS = 10;
    /** Entities are sent from this many blocks before the game stops showing them, and until this much nearer. */
    static final double MARGIN = 64.0;
    static final double SLACK = 32.0;
    /** An entity is sent every tick per this many blocks away, within these limits. */
    static final double BLOCKS_PER_TICK = 128.0;
    static final int SHORTEST = 2;
    static final int LONGEST = 20;
    /** Most bytes of one entity's synced data that are sent, and of one step. */
    static final int MOST_ITEM_BYTES = 64 << 10;
    private static final int STEP_BYTES = 256 << 10;
    /** Most vehicles remembered per level whose chunks are unloaded. */
    static final int MOST_PARKED = 256;

    /** What the server knows of an entity it has loaded. */
    public interface Source {
        int id();

        UUID uuid();

        /** Its type's number in the registry. */
        int type();

        boolean player();

        double x();

        double y();

        double z();

        Place place();

        /** The id of what it rides, or {@link DistantNet#NONE}, and its seat there. */
        int vehicle();

        int seat();

        /** Its parts, or null when it has none. */
        float[] parts();

        /** What it wears and holds, a slot each ({@link DistantNet#SLOTS}); empty for nothing there. */
        byte[][] gear();

        /** Its synced data, except what is as its type starts out and isn't in {@code known}. */
        Map<Integer, byte[]> items(Set<Integer> known);

        /** How far from a player the game itself shows it, horizontally (blocks). */
        double tracked();

        /** Nobody may see it from afar: invisible, a spectator, underground, hidden in its vehicle. */
        boolean hidden();

        State state();
    }

    /** Whether an entity is still there, or its chunk was unloaded with it, or it is gone. */
    public enum State {
        PRESENT, UNLOADED, GONE
    }

    /** What the game answers about a level (an object of its own). */
    public interface Game {
        /** The level's chosen entities and what they ride. */
        Collection<Source> entities(Object level);

        /** Whether the place is loaded and the entity isn't in the level. */
        boolean missing(Object level, UUID uuid, double x, double z);

        /** The ids of the player and of what they ride: never shown to them. */
        Set<Integer> own(Session session);

        void send(Session session, DistantNet.Message message);
    }

    /** One player's part. */
    public static final class Session {
        public final UUID player;
        public Object level;
        public double x;
        public double y;
        public double z;
        int epoch;
        boolean accepted;
        int range;
        int near;
        long lastReplyAt;
        private final Map<UUID, Shown> shown = new LinkedHashMap<>();
        private double room;
        long bytesSent;
        long steps;
        boolean logged;

        Session(UUID player) {
            this.player = player;
        }

        /** Nothing is shown any more, and the client isn't told (it has left the level or doesn't want any). */
        void stop() {
            this.accepted = false;
            this.shown.clear();
        }

        int count() {
            return this.shown.size();
        }

        double distance(double ox, double oy, double oz) {
            double dx = ox - this.x;
            double dy = oy - this.y;
            double dz = oz - this.z;
            return Math.sqrt(dx * dx + dy * dy + dz * dz);
        }
    }

    /** The limits for every player ({@link ShareConfig}). */
    public record Limits(int entities, int kbps) {
    }

    /** An entity a player is shown. */
    private static final class Shown {
        final Known known;
        final int id;
        /** The count they were last sent, -1 before the first time. */
        int seen = -1;
        int dueAt;
        int interval = SHORTEST;

        Shown(Known known, int now) {
            this.known = known;
            this.id = known.id;
            this.dueAt = now;
        }

        double lateness(int now) {
            return this.seen < 0 ? Double.MAX_VALUE : (now - this.dueAt) / (double) this.interval;
        }
    }

    /** A value and the count of its last change. */
    private static final class Part<T> {
        T value;
        int changed;
    }

    /** What is known of an entity, loaded or not. */
    static final class Known {
        final UUID uuid;
        Source source;
        int id;
        int type;
        boolean player;
        double x;
        double y;
        double z;
        double tracked;
        boolean hidden;
        private int count;
        private int placeReadAt = Integer.MIN_VALUE;
        private int detailsReadAt = Integer.MIN_VALUE;
        private Place place;
        private int placeChanged;
        private int vehicle = DistantNet.NONE;
        private int seat;
        private int vehicleChanged;
        private float[] parts = new float[0];
        private int[] partsChanged = new int[0];
        private final byte[][] gear = new byte[DistantNet.SLOTS][];
        private final int[] gearChanged = new int[DistantNet.SLOTS];
        private final Map<Integer, Part<byte[]>> items = new TreeMap<>();

        Known(UUID uuid) {
            this.uuid = uuid;
            Arrays.fill(this.gear, new byte[0]);
        }

        boolean parked() {
            return this.source == null;
        }

        void look() {
            this.x = this.source.x();
            this.y = this.source.y();
            this.z = this.source.z();
            this.tracked = this.source.tracked();
            this.hidden = this.source.hidden();
        }

        /** Takes over a newly loaded entity, which may have another id than before. */
        void take(Source loaded) {
            this.source = loaded;
            this.id = loaded.id();
            this.type = loaded.type();
            this.player = loaded.player();
            this.placeReadAt = this.detailsReadAt = Integer.MIN_VALUE;
        }

        /** Reads the entity again, each thing at most as often as it is worth it. */
        void read(int now) {
            if (this.source == null || this.placeReadAt == now) {
                return;
            }
            this.placeReadAt = now;
            int next = this.count + 1;
            Place at = this.source.place();
            if (!at.equals(this.place)) {
                this.place = at;
                this.placeChanged = this.count = next;
            }
            int rides = this.source.vehicle();
            int sits = rides == DistantNet.NONE ? 0 : this.source.seat();
            if (rides != this.vehicle || sits != this.seat) {
                this.vehicle = rides;
                this.seat = sits;
                this.vehicleChanged = this.count = next;
            }
            float[] turned = this.source.parts();
            if (turned != null) {
                if (turned.length != this.parts.length) {
                    this.parts = new float[turned.length];
                    this.partsChanged = new int[turned.length];
                }
                for (int i = 0; i < turned.length; i++) {
                    if (Float.compare(turned[i], this.parts[i]) != 0) {
                        this.parts[i] = turned[i];
                        this.partsChanged[i] = this.count = next;
                    }
                }
            }
            if (this.detailsReadAt == Integer.MIN_VALUE || now - this.detailsReadAt >= DETAILS) {
                this.detailsReadAt = now;
                this.readDetails(next);
            }
        }

        private void readDetails(int next) {
            byte[][] worn = this.source.gear();
            for (int slot = 0; slot < DistantNet.SLOTS; slot++) {
                if (!Arrays.equals(worn[slot], this.gear[slot])) {
                    this.gear[slot] = worn[slot];
                    this.gearChanged[slot] = this.count = next;
                }
            }
            int bytes = 0;
            for (Map.Entry<Integer, byte[]> item : this.source.items(this.items.keySet()).entrySet()) {
                byte[] value = item.getValue();
                bytes += value.length;
                if (value.length > DistantNet.MAX_ITEM_BYTES || bytes > MOST_ITEM_BYTES) {
                    bytes -= value.length;
                    continue;
                }
                Part<byte[]> part = this.items.computeIfAbsent(item.getKey(), id -> new Part<>());
                if (!Arrays.equals(value, part.value)) {
                    part.value = value;
                    part.changed = this.count = next;
                }
            }
        }

        /** What is new to a player who was last sent the count {@code seen}; everything for -1. */
        Entry since(int seen, int interval) {
            boolean all = seen < 0;
            int mask = 0;
            float[] turned = new float[this.parts.length];
            int count = 0;
            for (int i = 0; i < this.parts.length; i++) {
                if (all || this.partsChanged[i] > seen) {
                    mask |= 1 << i;
                    turned[count++] = this.parts[i];
                }
            }
            byte[][] worn = null;
            for (int slot = 0; slot < DistantNet.SLOTS; slot++) {
                if (all ? this.gear[slot].length > 0 : this.gearChanged[slot] > seen) {
                    worn = worn == null ? new byte[DistantNet.SLOTS][] : worn;
                    worn[slot] = this.gear[slot];
                }
            }
            List<Item> changed = new ArrayList<>();
            for (Map.Entry<Integer, Part<byte[]>> item : this.items.entrySet()) {
                if (all || item.getValue().changed > seen) {
                    changed.add(new Item(item.getKey(), item.getValue().value));
                }
            }
            return new Entry(this.id, all ? new Who(this.uuid, this.type) : null, interval, all || this.placeChanged > seen ? this.place : null,
                    all || this.vehicleChanged > seen ? this.vehicle : DistantNet.SAME, this.seat, mask, Arrays.copyOf(turned, count), worn, changed);
        }
    }

    private final Game game;
    private final Map<Object, Map<UUID, Known>> levels = new HashMap<>();
    private int now;

    DistantTurns(Game game) {
        this.game = game;
    }

    /** How often an entity this far away is sent, in ticks. */
    static int interval(double distance) {
        return (int) Math.max(SHORTEST, Math.min(LONGEST, distance / BLOCKS_PER_TICK));
    }

    /**
     * Whether a player is shown an entity from afar: within their range, and past where the game shows it (less a margin, so
     * that both know it while it passes from one to the other).
     *
     * @param tracked  how far the game shows it, 0 for an entity that isn't loaded
     * @param shownNow whether they are shown it already
     */
    static boolean wanted(double dx, double dy, double dz, double tracked, int near, int range, boolean shownNow) {
        double across = Math.sqrt(dx * dx + dz * dz);
        double distance = Math.sqrt(across * across + dy * dy);
        if (distance > range + (shownNow ? SLACK : 0.0)) {
            return false;
        }
        double margin = MARGIN + (shownNow ? SLACK : 0.0);
        return across > Math.min(tracked, near) - margin || Math.abs(dy) > near - margin;
    }

    /** One server tick for the players who take part, each with where they are now. */
    void tick(Collection<Session> sessions, int tick, Limits limits) {
        this.now = tick;
        Set<Object> watched = new HashSet<>();
        for (Session session : sessions) {
            if (session.accepted) {
                watched.add(session.level);
            }
        }
        for (Map.Entry<Object, Map<UUID, Known>> level : this.levels.entrySet()) {
            if (!watched.contains(level.getKey())) {
                rest(level.getValue());
            }
        }
        for (Object level : watched) {
            Map<UUID, Known> known = this.levels.computeIfAbsent(level, key -> new LinkedHashMap<>());
            if (tick % SCAN == 0 || known.isEmpty() && tick % DECIDE == 0) {
                this.scan(level, known);
            }
            if (tick % DECIDE == 0) {
                this.look(known);
            }
        }
        for (Session session : sessions) {
            if (session.accepted) {
                this.turn(session, this.levels.get(session.level), limits);
            }
        }
    }

    /** Nobody looks at this level from afar any more: only where vehicles were seen last is kept, no entity itself. */
    private static void rest(Map<UUID, Known> known) {
        known.values().removeIf(entity -> !entity.parked() && (entity.player || entity.hidden || entity.place == null));
        for (Known entity : known.values()) {
            entity.source = null;
            entity.tracked = 0.0;
        }
    }

    /** Looks through a level's entities for chosen ones, and at what was left in chunks that have loaded since. */
    private void scan(Object level, Map<UUID, Known> known) {
        for (Source source : this.game.entities(level)) {
            Known entity = known.computeIfAbsent(source.uuid(), Known::new);
            if (entity.source != source) {
                entity.take(source);
                entity.look();
            }
        }
        known.values().removeIf(entity -> entity.parked() && this.game.missing(level, entity.uuid, entity.x, entity.z));
    }

    /** Where each known entity is now, and which are gone. */
    private void look(Map<UUID, Known> known) {
        int parked = 0;
        for (Iterator<Known> it = known.values().iterator(); it.hasNext(); ) {
            Known entity = it.next();
            State state = entity.parked() ? State.UNLOADED : entity.source.state();
            if (state == State.PRESENT) {
                entity.look();
            } else if (state == State.GONE || entity.player || entity.hidden || entity.place == null) {
                it.remove();
            } else {
                entity.source = null;
                entity.tracked = 0.0;
                parked++;
            }
        }
        for (Iterator<Known> it = known.values().iterator(); parked > MOST_PARKED && it.hasNext(); ) {
            if (it.next().parked()) {
                it.remove();
                parked--;
            }
        }
    }

    private void turn(Session session, Map<UUID, Known> known, Limits limits) {
        List<Integer> gone = new ArrayList<>();
        if (this.now % DECIDE == 0) {
            this.decide(session, known, limits.entities(), gone);
        }
        double perTick = limits.kbps() * 1024.0 / 20.0;
        // A second's worth can be saved up, and one large entity may overdraw it
        session.room = Math.min(session.room + perTick, perTick * 20.0);
        List<Shown> due = new ArrayList<>();
        for (Shown shown : session.shown.values()) {
            if (this.now >= shown.dueAt) {
                due.add(shown);
            }
        }
        due.sort(Comparator.comparingDouble((Shown shown) -> shown.lateness(this.now)).reversed()
                .thenComparingDouble(shown -> session.distance(shown.known.x, shown.known.y, shown.known.z)));
        List<Entry> entries = new ArrayList<>();
        int bytes = 0;
        for (Shown shown : due) {
            if (session.room <= 0.0) {
                break;
            }
            Known entity = shown.known;
            entity.read(this.now);
            if (entity.place == null) {
                continue;
            }
            shown.interval = interval(session.distance(entity.x, entity.y, entity.z));
            shown.dueAt = this.now + shown.interval;
            Entry entry = entity.since(shown.seen, shown.interval);
            shown.seen = entity.count;
            if (entry.empty()) {
                continue;
            }
            int size = entry.size();
            if (entries.size() == DistantNet.MAX_ENTRIES || bytes + size > STEP_BYTES && !entries.isEmpty()) {
                this.send(session, gone, entries, bytes);
                gone = new ArrayList<>();
                entries = new ArrayList<>();
                bytes = 0;
            }
            entries.add(entry);
            bytes += size;
            session.room -= size;
        }
        if (!gone.isEmpty() || !entries.isEmpty()) {
            this.send(session, gone, entries, bytes);
        }
    }

    private void send(Session session, List<Integer> gone, List<Entry> entries, int bytes) {
        int from = 0;
        // More ids than one step takes: steps of their own
        for (; gone.size() - from > DistantNet.MAX_GONE; from += DistantNet.MAX_GONE) {
            this.game.send(session, new DistantNet.Step(session.epoch, this.now, ids(gone.subList(from, from + DistantNet.MAX_GONE)), List.of()));
        }
        this.game.send(session, new DistantNet.Step(session.epoch, this.now, ids(gone.subList(from, gone.size())), List.copyOf(entries)));
        session.steps++;
        session.bytesSent += bytes + 8L + gone.size() * 3L;
    }

    private static int[] ids(List<Integer> ids) {
        return ids.stream().mapToInt(Integer::intValue).toArray();
    }

    /** What a player is shown from now on: players first, then the nearest. */
    private void decide(Session session, Map<UUID, Known> known, int most, List<Integer> gone) {
        Set<Integer> own = this.game.own(session);
        List<Known> wanted = new ArrayList<>();
        for (Known entity : known.values()) {
            if (!entity.hidden && !own.contains(entity.id) && wanted(entity.x - session.x, entity.y - session.y, entity.z - session.z, entity.tracked, session.near,
                    session.range, session.shown.containsKey(entity.uuid))) {
                wanted.add(entity);
            }
        }
        if (wanted.size() > most) {
            wanted.sort(Comparator.comparing((Known entity) -> !entity.player).thenComparingDouble(entity -> session.distance(entity.x, entity.y, entity.z)));
            wanted = wanted.subList(0, most);
        }
        Map<UUID, Shown> before = new HashMap<>(session.shown);
        session.shown.clear();
        for (Known entity : wanted) {
            Shown shown = before.get(entity.uuid);
            // Known anew, or loaded with another id: a new entity to the client
            if (shown != null && shown.known == entity && shown.id == entity.id) {
                before.remove(entity.uuid);
            } else {
                shown = new Shown(entity, this.now);
            }
            session.shown.put(entity.uuid, shown);
        }
        Set<Integer> stay = new HashSet<>();
        for (Shown shown : session.shown.values()) {
            stay.add(shown.id);
        }
        for (Shown shown : before.values()) {
            if (shown.seen >= 0 && !stay.contains(shown.id)) {
                gone.add(shown.id);
            }
        }
    }

    void forget(Object level) {
        this.levels.remove(level);
    }

    /** Entities known in a level, and how many of them are in unloaded chunks (for the status). */
    int[] known(Object level) {
        Map<UUID, Known> known = this.levels.getOrDefault(level, Map.of());
        return new int[]{known.size(), (int) known.values().stream().filter(Known::parked).count()};
    }
}
