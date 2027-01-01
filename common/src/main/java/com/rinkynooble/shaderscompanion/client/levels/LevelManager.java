package com.rinkynooble.shaderscompanion.client.levels;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Supplier;

/**
 * The levels at work: which one is recommended, which one is in use, and switching between them. The screen and the
 * main menu button use nothing else.
 *
 * <p>Before every switch the settings are copied. If that fails, nothing is switched; if the switch itself fails, the
 * copy is put back. "My settings" are the player's own from before a level took their place and nothing else: a level the
 * player has changed is only kept as a copy.
 */
final class LevelManager {
    enum Kind {
        /** The player's own settings. */
        OWN,
        /** A level as it was set. */
        LEVEL,
        /** A level the player has changed since. */
        CHANGED,
        /** Neither: those of a level the modpack has removed since, or the mod's memory can't be read. */
        OTHER
    }

    /**
     * What is in use now.
     *
     * @param level       null for {@link Kind#OWN} and {@link Kind#OTHER}
     * @param newSettings whether the modpack has changed this level since it was set
     */
    record Status(Kind kind, Level level, boolean newSettings) {
    }

    enum Block { NONE, PACK_MISSING, NEEDS_GL43 }

    enum Result { DONE, PACK_MISSING, NOT_COPIED, FAILED }

    private final LevelsFile file;
    private final Card card;
    private final boolean gl43;
    private final Supplier<Pixels> pixels;
    private final PackLoader loader;
    private final PackOptionFiles packs;
    private final SettingsCopies copies;
    private final StateFile stateFile;

    private State state;
    private boolean stateUnreadable;
    private boolean fellBack;

    /**
     * @param gl43   whether the parts of OpenGL 4.3 that large shader packs use are there
     * @param pixels the size the game renders at now
     */
    LevelManager(LevelsFile file, Card card, boolean gl43, Supplier<Pixels> pixels, PackLoader loader, PackOptionFiles packs, SettingsCopies copies,
                 StateFile stateFile) {
        this.file = file;
        this.card = card;
        this.gl43 = gl43;
        this.pixels = pixels;
        this.loader = loader;
        this.packs = packs;
        this.copies = copies;
        this.stateFile = stateFile;
    }

    // At a start of the game

    /**
     * Runs once as the game starts, after the shader loader has read its settings and before it compiles a pack.
     *
     * @param earlierSettings a file with settings that was there before this start, null if there was none
     * @param otherChooser    another mod that chooses at the first start, null for none
     */
    void start(String earlierSettings, String otherChooser) {
        Recommendation recommendation = this.recommendation();
        ShadersCompanion.LOGGER.info("Shaders Companion: {}, {} MB, {} points by {}: score {} at {} x {}, recommended level: {}", this.card.name(),
                this.card.memoryMb() == 0 ? "?" : this.card.memoryMb(), Math.round(this.card.points()), this.card.basis(), recommendation.score(),
                recommendation.pixels().width(), recommendation.pixels().height(), recommendation.level() == null ? "none" : recommendation.level().id());
        try {
            this.state = this.stateFile.read();
        } catch (IOException e) {
            ShadersCompanion.LOGGER.warn("Shaders Companion: nothing is changed at this start, because the mod's memory can't be read", e);
            this.stateUnreadable = true;
            return;
        }
        boolean known = this.state != null && this.state.level() != null && this.file.level(this.state.level()) != null;
        if (this.state != null && this.state.level() != null && !known) {
            ShadersCompanion.LOGGER.info("Shaders Companion: the level {} is no longer in the levels file, its settings stay", this.state.level());
            return;
        }
        boolean untouched = known && this.untouched();
        boolean newSettings = known && this.hasNewSettings(this.file.level(this.state.level())) && !this.overTheirs(this.file.level(this.state.level()));
        StartRule rule = StartRule.decide(this.state, earlierSettings != null, otherChooser != null, untouched, newSettings);
        switch (rule) {
            case OWN_SETTINGS -> {
                ShadersCompanion.LOGGER.info("Shaders Companion: no level is chosen, because {}", earlierSettings != null
                        ? earlierSettings + " was there before this start: the player's settings stay"
                        : otherChooser + " is installed and may choose as well");
                this.remember(State.own(this.card.name()));
            }
            case FIRST_CHOICE -> this.firstChoice();
            case AFTER_CRASH -> this.afterCrash();
            case FOLLOW_UPDATE -> {
                Level level = this.file.level(this.state.level());
                ShadersCompanion.LOGGER.info("Shaders Companion: the modpack has changed the level {}, its new settings are set", level.id());
                this.apply(level, this.state.by(), this.state.card(), this.state.trial(), false);
            }
            case KEEP -> this.keep(untouched);
        }
    }

    private void keep(boolean untouched) {
        State now = this.state;
        if (this.state.trial()) {
            // Changed by the player since: no longer the mod's to judge. Otherwise the trial goes on.
            now = now.withTrial(untouched, false);
        }
        if (untouched && this.state.applied() != null && this.state.applied().shaders()) {
            // An update of the pack may have moved its defaults, and with them what is in its options file
            State.Applied applied = this.state.applied();
            try {
                now = now.withApplied(new State.Applied(true, applied.pack(), applied.asked(),
                        only(this.packs.read(applied.pack()), applied.asked().keySet())));
            } catch (IOException e) {
                ShadersCompanion.LOGGER.warn("Shaders Companion: the options of {} can't be read", applied.pack(), e);
            }
        }
        if (!now.equals(this.state)) {
            this.remember(now);
        }
    }

    private void firstChoice() {
        Level level = this.recommendation().level();
        if (level == null) {
            ShadersCompanion.LOGGER.warn("Shaders Companion: no level is chosen, because none of them can be used here");
            this.remember(State.own(this.card.name()));
        } else if (this.apply(level, State.By.SCORE, this.card.name(), true, true) == Result.DONE) {
            ShadersCompanion.LOGGER.info("Shaders Companion: first start, the level {} is set", level.id());
        }
    }

    private void afterCrash() {
        Level lowest = Recommendation.lowest(this.file, level -> level.automatic() && this.blockOf(level) == Block.NONE);
        // The lowest one itself is set again if the game ended before all of it was set
        if (lowest == null || lowest.id().equals(this.state.level()) && this.state.applied() != null) {
            ShadersCompanion.LOGGER.warn("Shaders Companion: the game didn't close properly after its first start with the level {}. There is no lower one", this.state.level());
            this.remember(this.state.withTrial(false, false));
            return;
        }
        ShadersCompanion.LOGGER.warn("Shaders Companion: the game didn't close properly after its first start with the level {}, so the lowest one, {}, is set",
                this.state.level(), lowest.id());
        this.fellBack = this.apply(lowest, State.By.CRASH, this.card.name(), false, false) == Result.DONE;
    }

    /**
     * The main menu opens, and with it the shader loader compiles the pack: only from here on a level can be what ends the game.
     * While the game loads, another mod's error or a closed window does, and no event tells of it.
     */
    void menuOpens() {
        if (this.state != null && this.state.trial() && !this.state.running()) {
            this.remember(this.state.withTrial(true, true));
        }
    }

    /** The first start has gone well: the player has been in a world for a while. */
    void provedItself() {
        if (this.state != null && this.state.trial()) {
            this.remember(this.state.withTrial(false, false));
        }
    }

    /**
     * The game closes properly.
     *
     * @param menuReached whether the main menu was there, and with it the compiled shaders
     */
    void closing(boolean menuReached) {
        if (this.state != null && this.state.trial()) {
            this.remember(this.state.withTrial(!menuReached, false));
        }
    }

    // What the screen shows

    LevelsFile file() {
        return this.file;
    }

    Card card() {
        return this.card;
    }

    /** The level that suits the card at the size the game renders at now. */
    Recommendation recommendation() {
        return Recommendation.of(this.file, this.card, this.pixels.get(), level -> this.blockOf(level) == Block.NONE);
    }

    Status status() {
        if (this.ownInUse()) {
            return new Status(Kind.OWN, null, false);
        }
        Level level = this.state == null ? null : this.file.level(this.state.level());
        if (level == null) {
            return new Status(Kind.OTHER, null, false);
        }
        return new Status(this.untouched() ? Kind.LEVEL : Kind.CHANGED, level, this.hasNewSettings(level));
    }

    /**
     * Whether the player's own settings are in use: only those may become "My settings". Without its memory the mod can't
     * tell, but while there is no "My settings" nobody has ever switched away from them. A pack that no level uses is the
     * player's own as well: they went back to it in the shader loader's screen.
     */
    private boolean ownInUse() {
        if (this.stateUnreadable) {
            return !this.copies.hasMine();
        }
        return this.state == null || this.state.level() == null || this.loader.shadersOn() && this.loader.pack() != null && !this.ofLevels(this.loader.pack());
    }

    /** Whether a level may have set options of this pack. In the options file of any other there is only what the player has set. */
    private boolean ofLevels(String pack) {
        State.Applied applied = this.state == null ? null : this.state.applied();
        return applied == null || pack.equals(applied.pack()) || this.file.levels().stream().anyMatch(level -> pack.equals(level.pack()));
    }

    /** Whether the player's own settings can be brought back. */
    boolean hasMySettings() {
        return this.copies.hasMine();
    }

    /** Whether this start took the lowest level because of a crash. */
    boolean fellBack() {
        return this.fellBack;
    }

    /** Whether the graphics card is another one than at the last choice, and another level is recommended for it. */
    boolean newCard() {
        if (this.state == null || this.state.card() == null || this.state.card().equals(this.card.name())) {
            return false;
        }
        Level level = this.recommendation().level();
        return level != null && !level.id().equals(this.state.level());
    }

    /** Why a level can't be chosen here. */
    Block blockOf(Level level) {
        if (level.shaders() && !this.packs.packThere(level.pack())) {
            return Block.PACK_MISSING;
        }
        return level.needsGl43() && !this.gl43 ? Block.NEEDS_GL43 : Block.NONE;
    }

    // Switching

    /** The player picks a level. It is kept until they pick another. */
    Result choose(Level level) {
        Block block = this.blockOf(level);
        if (block != Block.NONE) {
            ShadersCompanion.LOGGER.warn("Shaders Companion: the level {} can't be chosen here: {}", level.id(), block);
            return block == Block.PACK_MISSING ? Result.PACK_MISSING : Result.FAILED;
        }
        Result result = this.apply(level, State.By.PLAYER, this.card.name(), false, false);
        if (result == Result.DONE) {
            ShadersCompanion.LOGGER.info("Shaders Companion: the player chose the level {}", level.id());
        }
        return result;
    }

    /** Brings back the player's own settings, as they were when a level last took their place. */
    Result chooseMySettings() {
        SettingsCopy before;
        SettingsCopy mine;
        try {
            mine = this.copies.readMine();
            if (mine.shaders() && mine.pack() != null && !this.packs.packThere(mine.pack())) {
                // Before the copy: each try would push an older one out
                return Result.PACK_MISSING;
            }
            // What the player has set since in packs of their own is newer than the copy
            mine.packs().keySet().removeIf(pack -> !this.ofLevels(pack));
            before = this.copyNow(mine.packs().keySet());
            this.copies.keep(before);
            this.setAsideUnreadable();
        } catch (IOException e) {
            ShadersCompanion.LOGGER.error("Shaders Companion: nothing is changed, because the settings can't be copied", e);
            return Result.NOT_COPIED;
        }
        State old = this.state;
        boolean unreadable = this.stateUnreadable;
        try {
            this.put(mine);
            if (mine.shaders() && mine.pack() != null && this.loader.packOptions() == null) {
                throw new IOException(mine.pack() + " couldn't be loaded");
            }
            this.save(State.own(this.card.name()));
            ShadersCompanion.LOGGER.info("Shaders Companion: the player's own settings are back");
            return Result.DONE;
        } catch (IOException | RuntimeException | LinkageError e) {
            ShadersCompanion.LOGGER.error("Shaders Companion: the player's own settings couldn't be set, the present ones stay", e);
            this.putBack(before, old, unreadable);
            return Result.FAILED;
        }
    }

    private Result apply(Level level, State.By by, String card, boolean trial, boolean firstStart) {
        SettingsCopy before;
        try {
            before = this.copyNow(Set.of());
            // On the first start there is only what the shader loader begins with
            if (!firstStart) {
                if (this.ownInUse()) {
                    this.copies.writeMine(this.own(before));
                }
                this.copies.keep(before);
            }
            this.setAsideUnreadable();
        } catch (IOException e) {
            ShadersCompanion.LOGGER.error("Shaders Companion: the level {} isn't set, because the present settings can't be copied", level.id(), e);
            return Result.NOT_COPIED;
        }
        State old = this.state;
        boolean unreadable = this.stateUnreadable;
        State next = new State(level.id(), by, card, null, trial, trial);
        try {
            // Noted first: if the game ends on the way, the next start must not take what is set by then for the player's own
            this.save(next);
            this.save(next.withApplied(this.set(level)).withTrial(trial, false));
            return Result.DONE;
        } catch (IOException | RuntimeException | LinkageError e) {
            ShadersCompanion.LOGGER.error("Shaders Companion: the level {} couldn't be set, the settings from before stay", level.id(), e);
            this.putBack(before, old, unreadable);
            return Result.FAILED;
        }
    }

    private State.Applied set(Level level) throws IOException {
        if (!level.shaders()) {
            this.loader.select(false, this.loader.pack());
            if (this.loader.shadersOn()) {
                throw new IOException("the shaders stayed on");
            }
            return new State.Applied(false, null, Map.of(), Map.of());
        }
        this.loader.select(true, level.pack());
        if (this.loader.packOptions() == null || !this.loader.shadersOn()) {
            throw new IOException(level.pack() + " couldn't be loaded");
        }
        Map<String, String> wanted = this.wanted(level);
        if (wanted == null) {
            throw new IOException(level.pack() + " has no preset called " + level.profile());
        }
        level.options().keySet().stream().filter(name -> !wanted.containsKey(name))
                .forEach(name -> ShadersCompanion.LOGGER.warn("Shaders Companion: level {}: {} has no option called {}, or not with the value {}", level.id(), level.pack(),
                        name, level.options().get(name)));
        if (!holds(this.loader.packOptions(), wanted)) {
            this.loader.setOptions(wanted);
            if (this.loader.packOptions() == null || !this.loader.shadersOn()) {
                throw new IOException(level.pack() + " couldn't be loaded with the level's options");
            }
            if (!holds(this.loader.packOptions(), wanted)) {
                ShadersCompanion.LOGGER.warn("Shaders Companion: level {}: {} didn't take every option as the level gives it", level.id(), level.pack());
            }
        }
        return new State.Applied(true, level.pack(), wanted, only(this.packs.read(level.pack()), wanted.keySet()));
    }

    /** What the level sets in the loaded pack: its preset, with its own options on top. Null if that can't be told now. */
    private Map<String, String> wanted(Level level) {
        Map<String, String> now = this.loader.packOptions();
        if (now == null || !level.pack().equals(this.loader.pack())) {
            return null;
        }
        Map<String, String> wanted = new TreeMap<>();
        if (level.profile() != null) {
            Map<String, String> profile = this.loader.profile(level.profile());
            if (profile == null) {
                return null;
            }
            wanted.putAll(profile);
        }
        wanted.putAll(level.options());
        wanted.keySet().retainAll(now.keySet());
        // For a switch the shader loader takes nothing but true and false
        wanted.entrySet().removeIf(option -> isSwitch(now.get(option.getKey())) && !isSwitch(option.getValue()));
        return wanted;
    }

    private static boolean isSwitch(String value) {
        return value.equals("true") || value.equals("false");
    }

    /** Whether the settings are still what the level has set. Options the level doesn't name don't count. */
    private boolean untouched() {
        State.Applied applied = this.state.applied();
        if (applied == null) {
            // The game ended while the level was being set: at the first choice nobody else can have changed anything
            return this.state.trial();
        }
        if (this.loader.shadersOn() != applied.shaders()) {
            return false;
        }
        if (!applied.shaders()) {
            return true;
        }
        if (!applied.pack().equals(this.loader.pack())) {
            return false;
        }
        // For each option either is enough: an update of the pack can move its default, which changes one of the two without the player
        Map<String, String> now = this.loader.packOptions();
        Map<String, String> moved = new TreeMap<>(applied.asked());
        if (now != null) {
            moved.entrySet().removeIf(option -> holds(now, Map.of(option.getKey(), option.getValue())));
        }
        if (moved.isEmpty()) {
            return true;
        }
        try {
            return only(this.packs.read(applied.pack()), moved.keySet()).equals(only(applied.file(), moved.keySet()));
        } catch (IOException e) {
            ShadersCompanion.LOGGER.warn("Shaders Companion: the options of {} can't be read, so they count as the player's own", applied.pack(), e);
            return false;
        }
    }

    /** Whether choosing the level again would change something, because the modpack or the shader pack has been updated. */
    private boolean hasNewSettings(Level level) {
        State.Applied applied = this.state.applied();
        if (applied == null) {
            return false;
        }
        if (level.shaders() != applied.shaders()) {
            return true;
        }
        if (!level.shaders()) {
            return false;
        }
        if (!level.pack().equals(applied.pack())) {
            return this.packs.packThere(level.pack());
        }
        Map<String, String> wanted = this.wanted(level);
        // The second case: the pack's update moved a default the level had relied on
        return wanted != null && (!wanted.equals(applied.asked()) || this.untouched() && !holds(this.loader.packOptions(), wanted));
    }

    /**
     * Whether setting the level again would replace something the player has set: a line in the pack's options file, which
     * holds what differs from the defaults, that isn't the level's doing.
     */
    private boolean overTheirs(Level level) {
        if (!level.shaders()) {
            return false;
        }
        State.Applied applied = this.state.applied();
        Set<String> ours = level.pack().equals(applied.pack()) ? applied.asked().keySet() : Set.of();
        // Null while another pack is loaded: then every line of this one's file counts
        Map<String, String> wanted = this.wanted(level);
        try {
            Map<String, String> file = this.packs.read(level.pack());
            return file != null && file.entrySet().stream().anyMatch(line -> !ours.contains(line.getKey())
                    && (wanted == null || !wanted.getOrDefault(line.getKey(), line.getValue()).equals(line.getValue())));
        } catch (IOException e) {
            ShadersCompanion.LOGGER.warn("Shaders Companion: the options of {} can't be read, so the level's new settings are only offered", level.pack(), e);
            return true;
        }
    }

    // Copies

    /** @param also packs to copy besides the levels' and the one in use: everything a switch writes has to be in the copy */
    private SettingsCopy copyNow(Set<String> also) throws IOException {
        Set<String> names = new TreeSet<>(also);
        this.file.levels().stream().filter(Level::shaders).forEach(level -> names.add(level.pack()));
        if (this.loader.pack() != null) {
            names.add(this.loader.pack());
        }
        Map<String, Map<String, String>> options = new LinkedHashMap<>();
        for (String name : names) {
            options.put(name, this.packs.read(name));
        }
        return new SettingsCopy(this.loader.shadersOn(), this.loader.pack(), options);
    }

    /**
     * The player's own settings, which are in use now. If they went back to a pack of their own while a level was set, the
     * levels' packs still have that level's options: theirs are in the "My settings" from before.
     */
    private SettingsCopy own(SettingsCopy now) {
        if (this.state == null || this.state.level() == null || !this.copies.hasMine()) {
            return now;
        }
        Map<String, Map<String, String>> packs = new LinkedHashMap<>(now.packs());
        try {
            this.copies.readMine().packs().forEach((pack, options) -> {
                if (this.ofLevels(pack)) {
                    packs.put(pack, options);
                }
            });
        } catch (IOException e) {
            ShadersCompanion.LOGGER.warn("Shaders Companion: the earlier copy of the player's own settings can't be read", e);
        }
        return new SettingsCopy(now.shaders(), now.pack(), packs);
    }

    private void put(SettingsCopy copy) throws IOException {
        for (Map.Entry<String, Map<String, String>> pack : copy.packs().entrySet()) {
            this.packs.write(pack.getKey(), pack.getValue());
        }
        this.loader.select(copy.shaders(), copy.pack());
    }

    /**
     * Undoes a switch that failed.
     *
     * @param old        what the mod remembered before, null for nothing
     * @param unreadable whether it had a memory it couldn't read
     */
    private void putBack(SettingsCopy copy, State old, boolean unreadable) {
        try {
            this.put(copy);
        } catch (IOException | RuntimeException | LinkageError e) {
            ShadersCompanion.LOGGER.error("Shaders Companion: the settings from before couldn't be put back. They are in config/shaderscompanion/levels/copies", e);
        }
        if (!unreadable) {
            this.remember(old != null ? old : State.own(this.card.name()));
            return;
        }
        this.state = null;
        this.stateUnreadable = true;
        try {
            this.stateFile.bringBack();
        } catch (IOException e) {
            ShadersCompanion.LOGGER.warn("Shaders Companion: the mod's memory can't be saved", e);
        }
    }

    /** Before the mod's memory is written anew. */
    private void setAsideUnreadable() throws IOException {
        if (this.stateUnreadable) {
            this.stateFile.setAside();
        }
    }

    private void save(State next) throws IOException {
        this.stateFile.write(next);
        this.state = next;
        this.stateUnreadable = false;
    }

    /** Saves the state where a failure changes nothing for the player. */
    private void remember(State next) {
        this.state = next;
        try {
            this.stateFile.write(next);
        } catch (IOException e) {
            ShadersCompanion.LOGGER.warn("Shaders Companion: the mod's memory can't be saved", e);
        }
    }

    /** Whether these options have the wanted values. Options that no longer exist don't count. */
    private static boolean holds(Map<String, String> options, Map<String, String> wanted) {
        return wanted.entrySet().stream().allMatch(entry -> !options.containsKey(entry.getKey())
                || options.get(entry.getKey()).equals(entry.getValue()));
    }

    private static Map<String, String> only(Map<String, String> options, Set<String> names) {
        Map<String, String> some = new TreeMap<>();
        if (options != null) {
            options.forEach((name, value) -> {
                if (names.contains(name)) {
                    some.put(name, value);
                }
            });
        }
        return some;
    }
}
