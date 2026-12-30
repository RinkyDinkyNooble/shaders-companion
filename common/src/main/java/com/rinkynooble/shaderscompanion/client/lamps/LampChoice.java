package com.rinkynooble.shaderscompanion.client.lamps;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Which lamps are drawn: at most {@link #MOST}, as each needs a shadow map. The player's own come first, then the strongest
 * and nearest. One that comes in or gives way to another fades, so none pops; one that is switched off is gone at once.
 * Flashes ({@link Lamp#flash}) are gone before anything could fade: they are drawn at once, the last of the lamps left out
 * for them where there are too many, and back when the flash is over.
 */
final class LampChoice {
    static final int MOST = 4;
    /** The most flashes of them. */
    static final int MOST_FLASHES = 2;
    /** Seconds a lamp takes to come in or to give way. */
    static final double FADE_SECONDS = 0.2;
    /** Beyond its reach, a lamp is left out from this many blocks from the camera on, and fades over the last {@link #RANGE_FADE}. */
    private static final double RANGE = 128.0;
    private static final double RANGE_FADE = 32.0;
    /** How much more one that is drawn counts than one that isn't, so two alike don't take turns. */
    private static final double KEEP = 1.5;

    /**
     * A lamp to draw.
     *
     * @param share how much of its strength it has now, above 0 to 1
     */
    record Chosen(Lamp lamp, float share) {
    }

    private record Rated(Lamp lamp, double weight, double inRange) {
    }

    /** The share of each lamp drawn last, by its id. */
    private Map<String, Double> shares = new HashMap<>();

    /** The lamps to draw now, {@code seconds} after the last call. */
    List<Chosen> choose(List<Lamp> lamps, double cx, double cy, double cz, double seconds) {
        List<Rated> rated = new ArrayList<>();
        List<Rated> flashes = new ArrayList<>();
        for (Lamp lamp : lamps) {
            double distance = lamp.distance(cx, cy, cz);
            double inRange = lamp.own() ? 1.0 : Math.min(1.0, (lamp.look().reach() + RANGE - distance) / RANGE_FADE);
            if (inRange > 0.0) {
                double near = distance / lamp.look().reach();
                double weight = lamp.own() ? Double.MAX_VALUE : lamp.look().strength() * inRange / (0.1 + near * near) * (this.shares.containsKey(lamp.id()) ? KEEP : 1.0);
                (lamp.flash() ? flashes : rated).add(new Rated(lamp, weight, inRange));
            }
        }
        rated.sort(Comparator.comparingDouble(Rated::weight).reversed());
        flashes.sort(Comparator.comparingDouble(Rated::weight).reversed());
        long drawn = rated.stream().filter(one -> this.shares.containsKey(one.lamp.id())).count();
        double step = seconds / FADE_SECONDS;
        Map<String, Double> next = new HashMap<>();
        List<Chosen> chosen = new ArrayList<>();
        for (int i = 0; i < rated.size(); i++) {
            Rated one = rated.get(i);
            Double had = this.shares.get(one.lamp.id());
            if (had == null && (i >= MOST || drawn >= MOST) || next.containsKey(one.lamp.id())) {
                // It waits until one that gives way is gone
                continue;
            }
            double share = Math.min(1.0, (had == null ? 0.0 : had) + (i < MOST ? step : -step));
            if (had == null) {
                drawn++;
            }
            if (share > 0.0) {
                next.put(one.lamp.id(), share);
                chosen.add(new Chosen(one.lamp, (float) (share * one.inRange)));
            }
        }
        this.shares = next;
        int flashing = Math.min(flashes.size(), MOST_FLASHES);
        while (chosen.size() > MOST - flashing) {
            chosen.remove(chosen.size() - 1);
        }
        flashes.subList(0, flashing).forEach(one -> chosen.add(new Chosen(one.lamp, (float) one.inRange)));
        return chosen;
    }

    void forget() {
        this.shares = new HashMap<>();
    }
}
