package com.rinkynooble.shaderscompanion.client.far;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Which far store belongs to a server's world when the server doesn't say (it doesn't have the mod, so there is no world
 * id). Its address isn't enough: behind a proxy the lobby and the survival world have one address and the same
 * dimension id, and a reset map has both of the old one. But the game is told a hash of the world's seed whenever it
 * enters a world, so the store's key is the address and that: {@code mp-<address>-s<hash>}.
 * <p>
 * Two things make that more than a name. Stores from before lie under the address alone, with one world's land or
 * several worlds' mixed. Such a store goes to the first world that asks for it, so a normal server keeps its far
 * terrain. When a second world turns up in the same dimension, the first one keeps the store if the player lives there;
 * if they only passed through it ({@link #passedThrough}: a lobby on the way to the world they play in) the store's land
 * is most likely another world's, so it is put back, and never used under a seed again. And some servers send another
 * hash every time, to hide their seed: when {@link #UNSTABLE} worlds were seen at an address, none of them twice, the
 * hash says nothing, and the address alone is the key as before. What was seen is kept in
 * {@code shaderscompanion/lod/server-worlds.txt}, per address and dimension.
 */
final class ServerWorlds {
    static final String FILE = "server-worlds.txt";
    /** In a store's folder: it was under the address alone before. */
    static final String TAKEN_OVER = "from-address.txt";
    /** Worlds seen at one address in one dimension, none of them twice, from which on their seeds say nothing. */
    static final int UNSTABLE = 6;
    /** Worlds remembered per address and dimension: the ones visited last. */
    private static final int MOST = 8;
    /** A world entered more often than this isn't one the player passes through. */
    private static final int FEW_VISITS = 2;
    /** Nor is one whose store was still written to this long after it took over the old one (milliseconds). */
    private static final long LIVED_IN_MILLIS = 10 * 60_000L;
    private static final Pattern LINE = Pattern.compile("(mp-[A-Za-z0-9._-]{1,120}) ([A-Za-z0-9._-]{1,120}) ([0-9a-f]{12}) ([0-9]{1,9})");

    /**
     * The store of a world just entered: its key, whether it is the only world seen in that dimension of the address, and
     * the keys of the others that were entered {@link #FEW_VISITS} times at most.
     */
    record Found(String key, boolean alone, Set<String> seldom) {
    }

    private final Path lodRoot;
    /** By address and dimension ("mp-host minecraft_overworld"), each world's visits, the world visited last at the end. */
    private final Map<String, Map<String, Integer>> seen = new LinkedHashMap<>();
    /** The list is there but can't be read now: which worlds were seen isn't known, and it isn't written over. */
    private boolean unread;

    ServerWorlds(Path lodRoot) {
        this.lodRoot = lodRoot;
        Path file = lodRoot.resolve(FILE);
        try {
            for (String line : new String(Files.readAllBytes(file), StandardCharsets.UTF_8).split("\n")) {
                Matcher m = LINE.matcher(line.trim());
                if (m.matches()) {
                    seen.computeIfAbsent(m.group(1) + " " + m.group(2), k -> new LinkedHashMap<>()).put(m.group(3), Integer.parseInt(m.group(4)));
                }
            }
        } catch (NoSuchFileException e) {
            // No server without the mod was entered yet
        } catch (IOException e) {
            unread = true;
            ShadersCompanion.LOGGER.warn("Shaders Companion far store: {} can't be read now", file, e);
        }
    }

    /** The player entered a world of a server ({@link FarFolders#serverBase}) with this seed hash; counted, and its store's key. */
    Found visit(String serverBase, String dimension, long hashedSeed) {
        Map<String, Integer> worlds = seen.computeIfAbsent(serverBase + " " + dimension, k -> new LinkedHashMap<>());
        String world = FarFolders.hash(Long.toHexString(hashedSeed), 12);
        Integer visits = worlds.remove(world);
        worlds.put(world, visits == null ? 1 : visits + 1);
        if (worlds.size() > MOST) {
            worlds.remove(worlds.keySet().iterator().next());
        }
        if (!unread) {
            save();
        }
        boolean unstable = worlds.size() >= UNSTABLE && worlds.values().stream().allMatch(v -> v == 1);
        Set<String> seldom = new HashSet<>();
        worlds.forEach((other, times) -> {
            if (times <= FEW_VISITS && !other.equals(world)) {
                seldom.add(key(serverBase, other));
            }
        });
        return new Found(unstable ? serverBase : key(serverBase, world), worlds.size() == 1 && !unread, seldom);
    }

    private static String key(String serverBase, String world) {
        return serverBase + "-s" + world;
    }

    private void save() {
        StringBuilder out = new StringBuilder("# Shaders Companion: the worlds seen on servers without the mod (server, dimension, hash of the world's seed hash, visits)\n");
        seen.forEach((place, worlds) -> worlds.forEach((world, visits) -> out.append(place).append(' ').append(world).append(' ').append(visits).append('\n')));
        try {
            Files.createDirectories(lodRoot);
            Path temporary = lodRoot.resolve(FILE + ".tmp");
            Files.writeString(temporary, out.toString(), StandardCharsets.UTF_8);
            Files.move(temporary, lodRoot.resolve(FILE), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            ShadersCompanion.LOGGER.warn("Shaders Companion far store: {} can't be written", FILE, e);
        }
    }

    /**
     * Before the store opens (worker thread, the one before it closed): gives the store under the address alone to the
     * only world seen there, or takes it back from the world that has it when there are more and the player only passed
     * through that one, or when the server turns out to hide its seeds. Never throws, and answers the folder to open: the
     * world's own, but the old store where it is while it can't be given to its world (a program has a file of it open);
     * the next time the player comes it is tried again.
     */
    static Path settle(Path lodRoot, String serverBase, String dimension, Found found) {
        Path shared = FarFolders.child(FarFolders.child(lodRoot, serverBase), dimension);
        Path own = FarFolders.child(FarFolders.child(lodRoot, found.key()), dimension);
        if (!found.alone()) {
            takeBack(lodRoot, serverBase, shared, found);
        } else if (isStore(shared) && !Files.exists(own, LinkOption.NOFOLLOW_LINKS)) {
            try {
                // Marked before it moves: a store that moved without its mark could never be taken back. A mark on one
                // that then didn't move means nothing
                Files.writeString(shared.resolve(TAKEN_OVER), "Shaders Companion: this store was kept under the server's address alone before its worlds were told apart.\n");
                move(shared, own);
            } catch (IOException | RuntimeException e) {
                ShadersCompanion.LOGGER.warn("Shaders Companion far store: couldn't move the store of {} {}; it is used where it is", serverBase, dimension, e);
                return shared;
            }
        }
        return own;
    }

    private static void takeBack(Path lodRoot, String serverBase, Path shared, Found found) {
        Path dimension = shared.getFileName();
        try {
            boolean hidesSeeds = found.key().equals(serverBase);
            for (Path world : worldsOf(lodRoot, serverBase)) {
                Path taken = world.resolve(dimension);
                if (Files.exists(taken.resolve(TAKEN_OVER)) && !Files.exists(shared, LinkOption.NOFOLLOW_LINKS)
                        && (hidesSeeds || found.seldom().contains(world.getFileName().toString()) && passedThrough(taken))) {
                    move(taken, shared);
                    Files.deleteIfExists(shared.resolve(TAKEN_OVER));
                }
            }
        } catch (IOException | RuntimeException e) {
            ShadersCompanion.LOGGER.warn("Shaders Companion far store: couldn't put back the store of {} {}", serverBase, dimension, e);
        }
    }

    /** Whether the player was gone within minutes from the world that took over this store: the time from its mark to the last batch written. */
    private static boolean passedThrough(Path taken) throws IOException {
        Path journal = taken.resolve(StoreJournal.FILE);
        return !Files.exists(journal) || Files.getLastModifiedTime(journal).toMillis() - Files.getLastModifiedTime(taken.resolve(TAKEN_OVER)).toMillis() < LIVED_IN_MILLIS;
    }

    private static boolean isStore(Path folder) {
        return Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS);
    }

    private static void move(Path from, Path to) throws IOException {
        if (StoreLock.inUse(from)) {
            throw new IOException("a game has it open: " + from);
        }
        Files.createDirectories(to.getParent());
        Files.move(from, to);
        ShadersCompanion.LOGGER.info("Shaders Companion far store: moved {} from {} to {}", from.getFileName(), from.getParent().getFileName(), to.getParent().getFileName());
    }

    /** The folders of a server's worlds told apart by their seeds. */
    private static List<Path> worldsOf(Path lodRoot, String serverBase) throws IOException {
        List<Path> out = new ArrayList<>();
        try (DirectoryStream<Path> worlds = Files.newDirectoryStream(lodRoot)) {
            for (Path world : worlds) {
                String name = world.getFileName().toString();
                if (!name.equals(serverBase) && FarFolders.belongsTo(name, serverBase) && isStore(world)) {
                    out.add(world);
                }
            }
        }
        return out;
    }
}
