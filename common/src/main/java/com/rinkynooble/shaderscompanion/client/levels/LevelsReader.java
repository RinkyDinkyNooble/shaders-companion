package com.rinkynooble.shaderscompanion.client.levels;

import com.rinkynooble.shaderscompanion.config.JsonEntry;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Reads the levels file and collects every mistake in it, so a modpack maker sees them all at once. With an error the
 * file isn't used at all: half a list could switch a player to the wrong level.
 */
final class LevelsReader {
    /** What fits on the screen. */
    static final int MOST_LEVELS = 10;
    private static final float MOST = 1_000_000.0F;
    private static final Pattern ID = Pattern.compile("[a-z0-9_-]+");
    /** What no file's name has on every system, and names of dots alone. */
    private static final Pattern NO_FILE_NAME = Pattern.compile(".*[\\\\/:*?\"<>|\\p{Cntrl}].*|\\.*", Pattern.DOTALL);

    /** @param file null when there are errors */
    record Result(LevelsFile file, List<String> errors, List<String> warnings) {
    }

    private final List<String> errors = new ArrayList<>();
    private final List<String> warnings = new ArrayList<>();

    private LevelsReader() {
    }

    static Result read(String text) {
        LevelsReader reader = new LevelsReader();
        JsonEntry entry = JsonEntry.strict(text, reader.errors);
        LevelsFile file = reader.errors.isEmpty() ? reader.file(entry) : null;
        boolean good = reader.errors.isEmpty();
        int errors = reader.errors.size();
        if (file != null) {
            entry.reportUnknown();
        }
        reader.warnings.addAll(reader.errors.subList(errors, reader.errors.size()));
        return new Result(good ? file : null, List.copyOf(reader.errors.subList(0, errors)), List.copyOf(reader.warnings));
    }

    private LevelsFile file(JsonEntry entry) {
        boolean button = entry.flag("mainMenuButton", true);
        Map<String, Double> cards = new LinkedHashMap<>();
        if (entry.has("cards")) {
            JsonEntry points = entry.group("cards");
            points.names().forEach(card -> cards.put(card, (double) points.number(card, 0, 0, MOST)));
        }
        List<Level> levels = this.levels(entry);
        String unknownCard = entry.text("unknownCard", null);
        LevelsFile file = new LevelsFile(button, unknownCard, cards, levels);
        if (unknownCard != null && this.errors.isEmpty() && file.level(unknownCard) == null) {
            entry.problem("unknownCard names the level \"" + unknownCard + "\", but no level has this id");
        }
        return file;
    }

    private List<Level> levels(JsonEntry entry) {
        List<Level> levels = entry.list("levels", "level", List.of(), this::level);
        if (this.errors.isEmpty() && levels.isEmpty()) {
            entry.problem("levels is missing or empty");
        } else if (levels.size() > MOST_LEVELS) {
            entry.problem("there are " + levels.size() + " levels, but only " + MOST_LEVELS + " fit on the screen");
        } else if (this.errors.isEmpty() && levels.stream().noneMatch(Level::automatic)) {
            entry.problem("every level has \"automatic\": false, so none is left for the first start");
        }
        Set<String> ids = new HashSet<>();
        Map<Integer, String> scores = new LinkedHashMap<>();
        for (Level level : levels) {
            if (!ids.add(level.id())) {
                entry.problem("two levels have the id \"" + level.id() + "\"");
            }
            String other = level.automatic() ? scores.put(level.minScore(), level.id()) : null;
            if (other != null) {
                this.warnings.add("\"" + other + "\" and \"" + level.id() + "\" have the same minScore, so \"" + other + "\" is never chosen by itself");
            }
        }
        return levels;
    }

    private Level level(JsonEntry entry) {
        String id = entry.text("id", "");
        if (!ID.matcher(id).matches()) {
            entry.problem("it needs an \"id\" of small letters, digits, _ and -");
        }
        Map<String, String> names = names(entry);
        boolean automatic = entry.flag("automatic", true);
        int minScore = Math.round(entry.number("minScore", 0, 0, MOST));
        if (automatic && !entry.has("minScore")) {
            entry.problem("it needs a \"minScore\", or \"automatic\": false");
        }
        boolean shaders = entry.flag("shaders", true);
        String pack = entry.text("pack", null);
        String profile = entry.text("profile", null);
        Map<String, String> options = options(entry);
        if (shaders && !entry.has("pack")) {
            entry.problem("it needs a \"pack\", or \"shaders\": false");
        } else if (pack != null && NO_FILE_NAME.matcher(pack).matches()) {
            entry.problem("\"pack\" is the file's name in the shaderpacks folder, without a path");
        } else if (!shaders && (pack != null || profile != null || !options.isEmpty())) {
            this.warnings.add("level \"" + id + "\" turns shaders off, so its pack, profile and options do nothing");
        }
        int minMemory = Math.round(entry.number("minVramMb", 0, 0, MOST));
        boolean needsGl43 = entry.flag("needsGl43", false);
        return new Level(id, names, minScore, automatic, shaders, shaders ? pack : null, shaders ? profile : null, shaders ? options : Map.of(), minMemory, needsGl43);
    }

    /** One text, or texts by language. */
    private static Map<String, String> names(JsonEntry entry) {
        Map<String, String> names = new LinkedHashMap<>();
        if (entry.isGroup("name")) {
            JsonEntry texts = entry.group("name");
            texts.names().forEach(language -> names.put(language, texts.text(language, "")));
        } else {
            names.put(Level.LANGUAGE, entry.text("name", ""));
        }
        if (names.getOrDefault(Level.LANGUAGE, "").isEmpty()) {
            entry.problem("it needs a \"name\": a text, or texts by language with one for \"" + Level.LANGUAGE + "\"");
        }
        return names;
    }

    private static Map<String, String> options(JsonEntry entry) {
        Map<String, String> options = new LinkedHashMap<>();
        if (entry.has("options")) {
            JsonEntry values = entry.group("options");
            for (String option : values.names()) {
                List<String> value = values.texts(option);
                if (value.size() == 1) {
                    options.put(option, value.get(0));
                } else {
                    values.problem("the option " + option + " needs one value");
                }
            }
        }
        return options;
    }
}
