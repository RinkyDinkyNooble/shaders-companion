package com.rinkynooble.shaderscompanion.client.far;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
 * terrain; as soon as a second world turns up in the same dimension it is put back, and never used under a seed
 * again. And some servers send another hash every time, to hide their seed: when {@link #UNSTABLE} worlds were seen at
 * an address, none of them twice, the hash says nothing, and the address alone is the key as before. What was seen is
 * kept in {@code shaderscompanion/lod/server-worlds.txt}, per address and dimension.
 */
final class ServerWorlds {
    static final String FILE = "server-worlds.txt";
    /** In a store's folder: it was under the address alone before. */
    static final String TAKEN_OVER = "from-address.txt";
    /** Worlds seen at one address in one dimension, none of them twice, from which on their seeds say nothing. */
    static final int UNSTABLE = 6;
    /** Worlds remembered per address and dimension: the ones visited last. */
    private static final int MOST = 8;
    private static final Pattern LINE = Pattern.compile("(mp-[A-Za-z0-9._-]{1,120}) ([A-Za-z0-9._-]{1,120}) ([0-9a-f]{12}) ([0-9]{1,9})");

    /** The store of a world just entered: its key, and whether it is the only world seen in that dimension of the address. */
    record Found(String key, boolean alone) {
    }

    private final Path lodRoot;
    /** By address and dimension ("mp-host minecraft_overworld"), each world's visits, the world visited last at the end. */
    private final Map<String, Map<String, Integer>> seen = new LinkedHashMap<>();

    ServerWorlds(Path lodRoot) {
        this.lodRoot = lodRoot;
        Path file = lodRoot.resolve(FILE);
        try {
            if (Files.isRegularFile(file) && Files.size(file) < 1 << 20) {
                for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                    Matcher m = LINE.matcher(line.trim());
                    if (m.matches()) {
                        seen.computeIfAbsent(m.group(1) + " " + m.group(2), k -> new LinkedHashMap<>()).put(m.group(3), Integer.parseInt(m.group(4)));
                    }
                }
            }
        } catch (IOException e) {
            ShadersCompanion.LOGGER.warn("Shaders Companion far store: {} can't be read", file, e);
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
        save();
        boolean unstable = worlds.size() >= UNSTABLE && worlds.values().stream().allMatch(v -> v == 1);
        return new Found(unstable ? serverBase : serverBase + "-s" + world, worlds.size() == 1);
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
     * only world seen there, or takes it back from the world that has it once there are more. Never throws: a store that
     * can't be moved stays where it is, and the world starts one of its own.
     */
    static void settle(Path lodRoot, String serverBase, String dimension, Found found) {
        if (found.key().equals(serverBase)) {
            return;
        }
        try {
            Path shared = FarFolders.child(FarFolders.child(lodRoot, serverBase), dimension);
            Path own = FarFolders.child(FarFolders.child(lodRoot, found.key()), dimension);
            if (found.alone()) {
                if (isStore(shared) && !Files.exists(own, LinkOption.NOFOLLOW_LINKS)) {
                    move(shared, own);
                    Files.writeString(own.resolve(TAKEN_OVER), "Shaders Companion: this store was kept under the server's address alone before its worlds were told apart.\n");
                }
                return;
            }
            for (Path world : worldsOf(lodRoot, serverBase)) {
                Path taken = world.resolve(dimension);
                if (Files.exists(taken.resolve(TAKEN_OVER)) && !Files.exists(shared, LinkOption.NOFOLLOW_LINKS)) {
                    Files.delete(taken.resolve(TAKEN_OVER));
                    move(taken, shared);
                }
            }
        } catch (IOException | RuntimeException e) {
            ShadersCompanion.LOGGER.warn("Shaders Companion far store: couldn't move the store of {} {}", serverBase, dimension, e);
        }
    }

    private static boolean isStore(Path folder) {
        return Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS);
    }

    private static void move(Path from, Path to) throws IOException {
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
