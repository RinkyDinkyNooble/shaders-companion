package com.rinkynooble.shaderscompanion.client.levels;

import java.util.function.Predicate;

/**
 * The level that suits the graphics card and the size of the picture.
 *
 * @param level null if no level can be used here
 * @param score the card's points at 1920 x 1080, fewer for a larger picture
 */
record Recommendation(Level level, int score, Pixels pixels) {
    /** @param usable whether a level can be used here at all */
    static Recommendation of(LevelsFile file, Card card, Pixels pixels, Predicate<Level> usable) {
        int score = (int) Math.round(card.points() / pixels.cost());
        Predicate<Level> fits = level -> level.automatic() && usable.test(level) && enoughMemory(level, card);
        Level lowest = lowest(file, fits);
        Level level = null;
        if (card.known()) {
            for (Level candidate : file.levels()) {
                if (fits.test(candidate) && candidate.minScore() <= score && (level == null || candidate.minScore() >= level.minScore())) {
                    level = candidate;
                }
            }
        } else {
            level = file.unknownCard() != null ? file.level(file.unknownCard()) : lowest(file, fits.and(Level::shaders));
            if (level != null && !(usable.test(level) && enoughMemory(level, card))) {
                level = null;
            }
        }
        return new Recommendation(level != null ? level : lowest, score, pixels);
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
     * Whether the card has the memory the level asks for. Unknown memory counts as enough, and a little too few as well: an
     * 8 GB card tells less than 8192 MB, and AMD's driver only what is free.
     */
    private static boolean enoughMemory(Level level, Card card) {
        return card.memoryMb() == 0 || card.memoryMb() >= 0.85 * level.minMemoryMb();
    }
}
