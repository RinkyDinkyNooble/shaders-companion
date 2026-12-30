package com.rinkynooble.shaderscompanion.client.levels;

import java.util.function.Predicate;

/**
 * The level that suits the computer.
 *
 * @param level null if no level can be used here
 * @param card  what was known about the card
 */
record Recommendation(Level level, int score, CardPoints.Found card) {
    /** @param packThere whether a level's shader pack is installed */
    static Recommendation of(LevelsFile file, Hardware hardware, Predicate<Level> packThere) {
        CardPoints.Found card = CardPoints.of(hardware.renderer(), file.cards());
        if (card.kind() != CardPoints.Kind.NAMED_IN_FILE && !hardware.card().equals(hardware.renderer())) {
            // The shown name can hold the processor's, by which a file may name built-in graphics
            CardPoints.Found named = CardPoints.of(hardware.card(), file.cards());
            card = named.kind() == CardPoints.Kind.NAMED_IN_FILE ? named : card;
        }
        int score = Score.of(card.points(), hardware.width(), hardware.height());
        Predicate<Level> usable = level -> level.automatic() && fits(level, hardware) && packThere.test(level);
        Level lowest = lowest(file, usable);
        Level level = null;
        if (card.known()) {
            for (Level candidate : file.levels()) {
                if (usable.test(candidate) && candidate.minScore() <= score
                        && (level == null || candidate.minScore() >= level.minScore())) {
                    level = candidate;
                }
            }
        } else {
            level = file.unknownCard() != null ? file.level(file.unknownCard()) : lowest(file, usable.and(Level::shaders));
            if (level != null && !(fits(level, hardware) && packThere.test(level))) {
                level = null;
            }
        }
        return new Recommendation(level != null ? level : lowest, score, card);
    }

    /** The level that asks for the least, or null. */
    static Level lowest(LevelsFile file, Predicate<Level> usable) {
        Level lowest = null;
        for (Level level : file.levels()) {
            if (usable.test(level) && (lowest == null || level.minScore() < lowest.minScore())) {
                lowest = level;
            }
        }
        return lowest;
    }

    /**
     * Whether the card has what the level asks for. Unknown memory counts as enough, and a little too few as well: an
     * 8 GB card reports less than 8192 MB, and AMD's driver only tells how much is free.
     */
    static boolean fits(Level level, Hardware hardware) {
        return (!level.needsGl43() || hardware.gl43())
                && (hardware.memoryMb() == 0 || hardware.memoryMb() >= 0.85 * level.minMemoryMb());
    }
}
