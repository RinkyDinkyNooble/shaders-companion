package com.rinkynooble.shaderscompanion.client.levels;

import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The graphics card and how strong it is by its specifications.
 *
 * @param points   100 for a GeForce RTX 5050
 * @param basis    what the points were made from
 * @param memoryMb its own memory, 0 if it is unknown or has none
 */
record Card(String name, double points, Basis basis, int memoryMb) {
    enum Basis {
        /** The levels file gives the card's points. */
        LEVELS_FILE,
        /** The table's cores and clock. */
        SPECS,
        /** The driver's cores, for a card the table doesn't have. */
        CORES,
        /** The memory alone. */
        MEMORY,
        /** Not a card: the processor draws. */
        SOFTWARE,
        UNKNOWN
    }

    // Points: cores x clock, against the 2,560 cores and 2,572 MHz of an RTX 5050.
    // Below 4 GB of memory they shrink with it. One built into a processor shares the computer's: that counts as 2 GB.
    // Nothing else counts: not the maker, not the generation, nothing measured.
    private static final int CORES = 2560;
    private static final int CLOCK = 2572;
    /** For a card the table doesn't have: workstation and older cards run at about this, newer ones faster. */
    private static final int UNLISTED_CLOCK = 1500;
    private static final int ENOUGH_MB = 4096;
    private static final int SHARED_MB = 2048;
    /** Where only the memory is known: every card of the table with 6 GB or more has at least as many. */
    private static final double POINTS_PER_GB = 3.5;

    private static final Pattern SOFTWARE = Pattern.compile("llvmpipe|softpipe|swrast|software rasterizer|gdi generic|basic render|swiftshader|svga3d|virgl|virtualbox");

    /** @param exceptions points by card name, from the levels file */
    static Card of(Hardware hardware, Map<String, CardSpecs> table, Map<String, Double> exceptions) {
        CardSpecs specs = CardSpecs.of(hardware.renderer(), table);
        int memory = memory(hardware, specs);
        // The shown name can hold the processor's, by which a file may name built-in graphics
        String longest = null;
        for (String name : exceptions.keySet()) {
            if ((CardName.means(name, hardware.renderer()) || CardName.means(name, hardware.card())) && (longest == null || name.length() > longest.length())) {
                longest = name;
            }
        }
        if (longest != null) {
            return new Card(hardware.card(), exceptions.get(longest), Basis.LEVELS_FILE, memory);
        }
        if (SOFTWARE.matcher(hardware.renderer().toLowerCase(Locale.ROOT)).find()) {
            return new Card(hardware.card(), 0, Basis.SOFTWARE, memory);
        }
        if (specs != null) {
            return new Card(hardware.card(), points(specs.cores(), specs.clockMhz(), specs.builtIn() ? SHARED_MB : memory), Basis.SPECS, memory);
        }
        if (hardware.cores() > 0) {
            return new Card(hardware.card(), points(hardware.cores(), UNLISTED_CLOCK, memory > 0 ? memory : ENOUGH_MB), Basis.CORES, memory);
        }
        if (memory > 0) {
            return new Card(hardware.card(), POINTS_PER_GB * memory / 1024 * Math.min(1, memory / (double) ENOUGH_MB), Basis.MEMORY, memory);
        }
        return new Card(hardware.card(), 0, Basis.UNKNOWN, 0);
    }

    private static double points(int cores, int clockMhz, int memoryMb) {
        return 100.0 * cores / CORES * clockMhz / CLOCK * Math.min(1, memoryMb / (double) ENOUGH_MB);
    }

    /** The driver's number if it is the whole memory, else the larger one: the table has the smaller size of a card, and what is free is less than all. */
    private static int memory(Hardware hardware, CardSpecs specs) {
        if (specs == null || hardware.wholeMemory() && hardware.memoryMb() > 0 && !specs.builtIn()) {
            return hardware.memoryMb();
        }
        return specs.builtIn() ? 0 : Math.max(specs.memoryMb(), hardware.memoryMb());
    }

    boolean known() {
        return this.basis != Basis.UNKNOWN;
    }
}
