package com.rinkynooble.shaderscompanion.client.far;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;
import java.util.function.Consumer;

/**
 * Who of the resident nodes gets the geometry buffer's room when it isn't enough for all: the nearest to the camera. A
 * mesh that needs room takes it from the farthest ones; one farther than all of them stays out, until the camera has
 * come nearer or others have left ({@link #moved}). The far terrain then ends earlier, instead of having holes nearby.
 * Counts only; worker thread.
 */
final class MeshRoom<T extends MeshRoom.Claim> {
    /** A node's claim on the room. */
    static class Claim {
        /** From the camera to the node; whoever changes it calls {@link #moved} before the next claim. */
        double distance;
        /** The room its mesh takes, in {@link GeometryRuns} units, or took when it was last meshed. */
        int units;
        /** It has its room. */
        boolean held;
        /** It had to stay out. */
        boolean leftOut;
        /** It is in {@link #farthest}. */
        boolean listed;
    }

    private final Comparator<T> farthestFirst = Comparator.comparingDouble((T claim) -> claim.distance).reversed();
    /** The claims that have their room, the farthest first, and some that gave it back since (skipped when they come up). */
    private final PriorityQueue<T> farthest = new PriorityQueue<>(farthestFirst);
    private long limit = Long.MAX_VALUE;
    private long used;
    private int leftOut;

    /** Gives a claim room for its mesh, taking it from farther ones (told to {@code letGo}) if it must; false: it stays out. */
    boolean take(T claim, int units, Consumer<T> letGo) {
        release(claim);
        claim.units = units;
        List<T> going = new ArrayList<>();
        long room = limit - used;
        while (room < units) {
            T far = farthestHeld();
            if (far == null || far.distance <= claim.distance) {
                going.forEach(this::list);
                claim.leftOut = true;
                leftOut++;
                return false;
            }
            unlistFarthest();
            going.add(far);
            room += far.units;
        }
        for (T far : going) {
            leaveOut(far, letGo);
        }
        claim.held = true;
        used += units;
        list(claim);
        return true;
    }

    private void list(T claim) {
        if (!claim.listed) {
            claim.listed = true;
            farthest.add(claim);
        }
    }

    private void unlistFarthest() {
        farthest.poll().listed = false;
    }

    private void leaveOut(T claim, Consumer<T> letGo) {
        release(claim);
        claim.leftOut = true;
        leftOut++;
        letGo.accept(claim);
    }

    /** The farthest claim that has its room, left at the head of {@link #farthest}. */
    private T farthestHeld() {
        while (!farthest.isEmpty() && !farthest.peek().held) {
            unlistFarthest();
        }
        return farthest.peek();
    }

    /** A claim needs no room any more (its node left, or has no mesh now). */
    void release(T claim) {
        if (claim.held) {
            claim.held = false;
            used -= claim.units;
        }
        if (claim.leftOut) {
            claim.leftOut = false;
            leftOut--;
        }
    }

    /**
     * The distances changed, claims were released or there is another limit: lets the farthest go while there is too
     * much, and gives to {@code admit} those left out that fit again, beside the others or in place of ones farther by
     * more than {@code margin} blocks; it has them meshed and claiming again.
     */
    void moved(Iterable<T> claims, long newLimit, double margin, Consumer<T> letGo, Consumer<T> admit) {
        limit = newLimit;
        farthest.forEach(claim -> claim.listed = false);
        farthest.clear();
        List<T> all = new ArrayList<>();
        for (T claim : claims) {
            if (claim.held) {
                list(claim);
            }
            if (claim.held || claim.leftOut) {
                all.add(claim);
            }
        }
        while (used > limit) {
            leaveOut(farthestHeld(), letGo);
        }
        if (leftOut == 0) {
            return;
        }
        all.sort(Comparator.comparingDouble(claim -> claim.distance));
        T far = farthestHeld();
        double reach = far == null ? 0 : far.distance - margin;
        // With those admitted: the room of the nearer ones, and of all
        long nearer = 0;
        long together = used;
        for (T claim : all) {
            if (claim.leftOut) {
                boolean beside = together + claim.units <= limit;
                if (!beside && (claim.distance >= reach || nearer + claim.units > limit)) {
                    continue;
                }
                release(claim);
                admit.accept(claim);
                together += claim.units;
            }
            nearer += claim.units;
        }
    }

    long used() {
        return used;
    }

    /** Claims that had to stay out. */
    int leftOut() {
        return leftOut;
    }
}
