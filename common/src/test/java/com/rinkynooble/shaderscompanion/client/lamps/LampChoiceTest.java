package com.rinkynooble.shaderscompanion.client.lamps;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

/** Which lamps are drawn, from the camera at 0, 0, 0. */
class LampChoiceTest {
    private static final double FRAME = 1.0 / 60.0;
    private final LampChoice choice = new LampChoice();

    private static Lamp lamp(String id, boolean own, double x) {
        return new Lamp(id, own, own, x, 0.0, 0.0, 1.0F, 0.0F, 0.0F, LampLook.PLAIN, false);
    }

    private static Lamp flash(String id, boolean own, double x) {
        return Lamp.flash(id, own, new Vec3(x, 0.0, 0.0), LampLook.PLAIN);
    }

    private List<Lamps.Shining> after(double seconds, List<Lamp> lamps) {
        List<Lamps.Shining> chosen = List.of();
        for (double at = 0.0; at < seconds; at += FRAME) {
            chosen = this.choice.choose(lamps, 0.0, 0.0, 0.0, FRAME);
            assertTrue(chosen.size() <= LampChoice.MOST);
        }
        return chosen;
    }

    private static Set<String> ids(List<Lamps.Shining> chosen) {
        return chosen.stream().map(one -> one.lamp().id()).collect(Collectors.toSet());
    }

    private static List<Lamp> row(int count) {
        List<Lamp> lamps = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            lamps.add(lamp("other" + i, false, 5.0 + 5.0 * i));
        }
        return lamps;
    }

    @Test
    void theNearestFourAndTheOwnFirst() {
        List<Lamp> lamps = row(6);
        assertEquals(Set.of("other0", "other1", "other2", "other3"), ids(this.after(1.0, lamps)));
        lamps.add(lamp("own", true, 0.3));
        List<Lamps.Shining> chosen = this.after(1.0, lamps);
        assertEquals(Set.of("own", "other0", "other1", "other2"), ids(chosen));
        assertEquals("own", chosen.get(0).lamp().id());
        chosen.forEach(one -> assertEquals(1.0F, one.share(), 1.0e-5F));
    }

    @Test
    void nonePops() {
        List<Lamp> lamps = row(4);
        this.after(1.0, lamps);
        lamps.add(lamp("own", true, 0.3));
        float before = 1.0F;
        float ownBefore = 0.0F;
        for (int i = 0; i < 60; i++) {
            float given = 0.0F;
            float own = 0.0F;
            for (Lamps.Shining one : this.choice.choose(lamps, 0.0, 0.0, 0.0, FRAME)) {
                given = one.lamp().id().equals("other3") ? one.share() : given;
                own = one.lamp().own() ? one.share() : own;
            }
            assertTrue(before - given <= 0.1F && own - ownBefore <= 0.1F, before + " to " + given + ", " + ownBefore + " to " + own);
            before = given;
            ownBefore = own;
        }
        assertEquals(1.0F, ownBefore, 1.0e-5F);
    }

    @Test
    void switchedOffIsGoneAtOnce() {
        this.after(1.0, row(2));
        assertEquals(Set.of("other0"), ids(this.after(FRAME, row(1))));
    }

    /** Two lamps as strong as each other, the one farther by turns, don't take turns. */
    @Test
    void aliveOnesKeepTheirPlace() {
        List<Lamp> lamps = row(3);
        lamps.add(lamp("a", false, 40.0));
        lamps.add(lamp("b", false, 40.2));
        Set<String> first = ids(this.after(1.0, lamps));
        for (int i = 0; i < 20; i++) {
            lamps.set(3, lamp("a", false, i % 2 == 0 ? 41.0 : 40.0));
            assertEquals(first, ids(this.after(0.1, lamps)));
        }
    }

    @Test
    void aFlashIsThereAtOnceAndGoneAtOnce() {
        List<Lamp> lamps = row(4);
        lamps.set(3, lamp("own", true, 0.3));
        this.after(1.0, lamps);
        List<Lamp> flashing = new ArrayList<>(lamps);
        flashing.add(flash("shot", true, 1.0));
        List<Lamps.Shining> chosen = this.after(FRAME, flashing);
        // In place of the lamp that counts least
        assertEquals(Set.of("own", "other0", "other1", "shot"), ids(chosen));
        chosen.forEach(one -> assertEquals(1.0F, one.share(), 1.0e-5F));
        chosen = this.after(FRAME, lamps);
        assertEquals(Set.of("own", "other0", "other1", "other2"), ids(chosen));
        chosen.forEach(one -> assertEquals(1.0F, one.share(), 1.0e-5F));
    }

    @Test
    void ofManyFlashesTheOwnAndTheNearest() {
        List<Lamp> lamps = row(4);
        this.after(1.0, lamps);
        lamps.addAll(List.of(flash("far", false, 30.0), flash("near", false, 8.0), flash("mine", true, 1.0)));
        assertEquals(Set.of("other0", "other1", "mine", "near"), ids(this.after(FRAME, lamps)));
    }

    /** A shot 100 blocks away doesn't switch off a lamp nearby; with a place to spare it is drawn. */
    @Test
    void aFarFlashTakesNoLampsPlace() {
        List<Lamp> lamps = row(4);
        this.after(1.0, lamps);
        lamps.add(flash("far", false, 100.0));
        assertEquals(Set.of("other0", "other1", "other2", "other3"), ids(this.after(FRAME, lamps)));
        lamps.remove(3);
        assertEquals(Set.of("other0", "other1", "other2", "far"), ids(this.after(FRAME, lamps)));
    }

    /** Whatever its light is in the file. */
    @Test
    void aFlashShinesAllRound() {
        LampLook beam = new LampLook(true, 14.0F, 6.0F, 96.0F, new float[]{1.0F, 1.0F, 1.0F}, 1.0F);
        Lamp flash = Lamp.flash("shot", true, Vec3.ZERO, beam);
        assertEquals("false 64.0", flash.look().cone() + " " + flash.look().reach());
    }

    @Test
    void farOnesFade() {
        assertEquals(Set.of(), ids(this.after(1.0, List.of(lamp("far", false, 161.0)))));
        assertEquals(0.5F, this.after(1.0, List.of(lamp("far", false, 144.0))).get(0).share(), 1.0e-4F);
    }
}
