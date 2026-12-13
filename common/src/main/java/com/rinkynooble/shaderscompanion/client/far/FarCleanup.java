package com.rinkynooble.shaderscompanion.client.far;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Keeps the far stores within {@code farStoreDiskMb}, every world and server together, and deletes the stores no world
 * can open again (worker thread, once a store has opened: {@link FarStore}). Every store is a cache: a singleplayer
 * world's fills again from the world's saved chunks (the auto import), a server's from what the player loads there and
 * what the server shares. In this order:
 * <ol>
 * <li>Leftovers: folders a delete renamed aside and couldn't finish ({@code <name>.discarded-<time>}, {@link FarFolders#discard}).</li>
 * <li>Singleplayer stores whose world is gone (no folder in {@code saves} has its name, hashed or unhashed: a world
 * moves its store from the unhashed key when it next starts, {@link FarWorldId#migrate}): only a new world of that name
 * could open one, and {@link FarWorldId} would delete it then. Skipped when the saves folder can't be listed.</li>
 * <li>{@code mp-lan}, the store LAN games without a world id once shared: such games keep theirs in memory now.</li>
 * <li>Past the cap: whole stores (a world key's folder, every dimension in it), the one used longest ago first, never the
 * running world's. When that one takes the whole cap by itself nothing is deleted: it wouldn't help.</li>
 * </ol>
 * A store's last use is the newest time among its files and folders; the running world's folder is touched first, so a
 * world joined but not changed still counts as used now.
 */
final class FarCleanup {
    private static final Pattern DISCARDED = Pattern.compile(".+\\.discarded-\\d+");
    /** The world key LAN games without a world id shared before they kept their stores in memory. */
    private static final String LAN_WITHOUT_ID = "mp-lan";

    /** A world key's folder: its name, bytes on disk and last use. */
    private record Store(Path folder, String name, long bytes, long lastUsedMillis) {
    }

    private final Path lodRoot;
    private final String runningKey;
    private int deleted;
    private long deletedBytes;

    private FarCleanup(Path lodRoot, String runningKey) {
        this.lodRoot = lodRoot;
        this.runningKey = runningKey;
    }

    /**
     * Runs the steps; {@code runningKey} is the world key of the store that is open (null: it is kept in memory only),
     * {@code savesDir} the game's saves folder (null: step 2 skipped). Never throws: a failure is logged and the stores
     * stay as they are.
     */
    static void run(Path lodRoot, String runningKey, Path savesDir, long capBytes) {
        if (!Files.isDirectory(lodRoot, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        try {
            FarCleanup cleanup = new FarCleanup(lodRoot, runningKey);
            cleanup.touchRunning();
            cleanup.keepWithin(capBytes, cleanup.deleteUnused(savesDir == null ? null : singleplayerKeys(savesDir)));
        } catch (IOException | RuntimeException e) {
            ShadersCompanion.LOGGER.warn("Shaders Companion far store: couldn't check the far stores' disk use in {}", lodRoot, e);
        }
    }

    private void touchRunning() throws IOException {
        if (runningKey != null) {
            Path folder = FarFolders.child(lodRoot, runningKey);
            if (Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)) {
                Files.setLastModifiedTime(folder, FileTime.fromMillis(System.currentTimeMillis()));
            }
        }
    }

    /** Steps 1 to 3 ({@code saves}: the worlds' keys, null when they can't be told); returns the stores that are left. */
    private List<Store> deleteUnused(Set<String> saves) throws IOException {
        List<Store> left = new ArrayList<>();
        for (Path world : foldersIn(lodRoot)) {
            String name = world.getFileName().toString();
            String reason = null;
            if (DISCARDED.matcher(name).matches()) {
                reason = "an earlier delete left it";
            } else if (name.startsWith("sp-") && saves != null && !saves.contains(name) && !name.equals(runningKey)) {
                reason = "its singleplayer world is gone";
            } else if (name.equals(LAN_WITHOUT_ID) && !name.equals(runningKey)) {
                reason = "LAN games without a world id keep their far terrain in memory only";
            }
            if (reason != null && discard(world, reason)) {
                continue;
            }
            // A dimension's leftover inside a world's folder (far reset deletes one dimension's store)
            for (Path dimension : foldersIn(world)) {
                if (DISCARDED.matcher(dimension.getFileName().toString()).matches()) {
                    discard(dimension, "an earlier delete left it");
                }
            }
            left.add(measure(world, name));
        }
        return left;
    }

    /** Step 4. */
    private void keepWithin(long capBytes, List<Store> stores) {
        long total = 0;
        long running = 0;
        for (Store store : stores) {
            total += store.bytes();
            running += store.name().equals(runningKey) ? store.bytes() : 0;
        }
        stores.sort(Comparator.comparingLong(Store::lastUsedMillis));
        for (Store store : stores) {
            if (total <= capBytes || running >= capBytes) {
                break;
            }
            if (!store.name().equals(runningKey) && discard(store.folder(), String.format(
                    "the far stores took %d MB, past farStoreDiskMb (%d MB), and it was used longest ago", total >> 20, capBytes >> 20))) {
                total -= store.bytes();
            }
        }
        if (deleted > 0 || total > capBytes) {
            ShadersCompanion.LOGGER.info("Shaders Companion far store: the far stores take {} MB of farStoreDiskMb's {} MB ({} deleted, {} MB){}", total >> 20,
                    capBytes >> 20, deleted, deletedBytes >> 20, running >= capBytes ? "; the store of the world you are in takes all of that alone, so the others are kept" : "");
        }
    }

    /** The folders in a folder, listed at once: a delete renames its folder aside in the same place. */
    private static List<Path> foldersIn(Path folder) throws IOException {
        List<Path> folders = new ArrayList<>();
        try (DirectoryStream<Path> listing = Files.newDirectoryStream(folder, path -> Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS))) {
            listing.forEach(folders::add);
        }
        return folders;
    }

    /** {@link FarFolders#discard}; false when it failed (logged: the next folder is still tried). */
    private boolean discard(Path folder, String reason) {
        try {
            deletedBytes += FarFolders.discard(lodRoot, folder, reason);
            deleted++;
            return true;
        } catch (IOException | RuntimeException e) {
            ShadersCompanion.LOGGER.warn("Shaders Companion far store: couldn't delete {} ({})", folder, reason, e);
            return false;
        }
    }

    /**
     * The world keys of the worlds in the saves folder ({@link FarFolders#singleplayerKey} and the unhashed
     * {@link FarFolders#legacySingleplayerKey}); null when it can't be listed.
     */
    private static Set<String> singleplayerKeys(Path savesDir) {
        if (!Files.isDirectory(savesDir)) {
            return null;
        }
        Set<String> keys = new HashSet<>();
        try (DirectoryStream<Path> worlds = Files.newDirectoryStream(savesDir)) {
            for (Path world : worlds) {
                if (Files.isDirectory(world)) {
                    keys.add(FarFolders.singleplayerKey(world));
                    keys.add(FarFolders.legacySingleplayerKey(world));
                }
            }
        } catch (IOException | RuntimeException e) {
            return null;
        }
        return keys;
    }

    /** A world key folder's bytes and its newest file or folder time (links not followed). */
    private static Store measure(Path folder, String name) {
        long[] bytes = {0};
        long[] newest = {0};
        try (Stream<Path> walk = Files.walk(folder)) {
            walk.forEach(p -> {
                try {
                    BasicFileAttributes a = Files.readAttributes(p, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                    if (a.isRegularFile()) {
                        bytes[0] += a.size();
                    }
                    newest[0] = Math.max(newest[0], a.lastModifiedTime().toMillis());
                } catch (IOException e) {
                    // a file the store is replacing: counted next time
                }
            });
        } catch (IOException | java.io.UncheckedIOException e) {
            // counted as far as it got
        }
        return new Store(folder, name, bytes[0], newest[0]);
    }
}
