package com.rinkynooble.shaderscompanion.client.levels;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * A graphics card's official specifications, from the table {@code levels/cards.txt}.
 *
 * @param memoryMb its own memory, 0 for one that is built into a processor and shares the computer's
 */
record CardSpecs(String name, int cores, int clockMhz, int memoryMb) {
    private static final String TABLE = "/assets/shaderscompanion/levels/cards.txt";

    boolean builtIn() {
        return this.memoryMb == 0;
    }

    /** The table's line for a card, or null. */
    static CardSpecs of(String card, Map<String, CardSpecs> table) {
        String name = CardName.simplify(card);
        CardSpecs specs = endingIn(name, table);
        // "RTX 3060 12GB" has no line of its own
        return specs != null ? specs : endingIn(name.replaceAll(" \\d+ ?gb\\b", ""), table);
    }

    /** The line for this name, or for what is left of it without the first words: some drivers put the maker first. */
    private static CardSpecs endingIn(String name, Map<String, CardSpecs> table) {
        for (String rest = name; !rest.isEmpty(); rest = rest.contains(" ") ? rest.substring(rest.indexOf(' ') + 1) : "") {
            CardSpecs specs = table.get(rest);
            if (specs != null) {
                return specs;
            }
        }
        return null;
    }

    /** All lines of the table by their simplified names. */
    static Map<String, CardSpecs> table() {
        try (InputStream in = CardSpecs.class.getResourceAsStream(TABLE)) {
            return read(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException | NullPointerException e) {
            throw new IllegalStateException(TABLE + " is missing from the mod's jar", e);
        }
    }

    static Map<String, CardSpecs> read(String text) {
        Map<String, CardSpecs> table = new HashMap<>();
        for (String line : text.split("\\R")) {
            if (line.isBlank() || line.startsWith("#")) {
                continue;
            }
            String[] parts = line.split("\\|");
            String memory = parts[3].strip();
            CardSpecs specs = new CardSpecs(parts[0].strip(), Integer.parseInt(parts[1].strip()), Integer.parseInt(parts[2].strip()),
                    memory.equals("shared") ? 0 : 1024 * Integer.parseInt(memory));
            if (table.put(CardName.simplify(specs.name()), specs) != null) {
                throw new IllegalArgumentException("two lines for " + specs.name());
            }
        }
        return table;
    }
}
