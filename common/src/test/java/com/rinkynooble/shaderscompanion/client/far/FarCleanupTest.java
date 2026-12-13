package com.rinkynooble.shaderscompanion.client.far;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FarCleanupTest {
    private static final long NO_CAP = Long.MAX_VALUE;
    private static final String DIMENSION = "minecraft_overworld";

    @TempDir
    Path game;
    private Path lod;
    private Path saves;

    @BeforeEach
    void folders() throws IOException {
        lod = Files.createDirectories(game.resolve("shaderscompanion").resolve("lod"));
        saves = Files.createDirectories(game.resolve("saves"));
    }

    private Set<String> worlds() throws IOException {
        Set<String> names = new TreeSet<>();
        try (Stream<Path> list = Files.list(lod)) {
            list.forEach(path -> names.add(path.getFileName().toString()));
        }
        return names;
    }

    private void save(String name) throws IOException {
        Files.createDirectories(saves.resolve(name));
    }

    @Test
    void onlyStoresOfDeletedWorldsGo() throws IOException {
        save("Kept");
        save("New World");
        String hashed = FarFolders.singleplayerKey(Path.of("New World"));
        for (String world : new String[]{"sp-Kept", hashed, "sp-New_World", "sp-Deleted", "mp-host", "mp-lan-w0123456789ab", "mp-lan"}) {
            TestFolders.store(lod, world, DIMENSION, 100);
        }
        Files.writeString(lod.resolve("servers.txt"), "kept");
        FarCleanup.run(lod, "mp-host", saves, NO_CAP);
        assertEquals(new TreeSet<>(Set.of("sp-Kept", hashed, "sp-New_World", "mp-host", "mp-lan-w0123456789ab", "servers.txt")), worlds());
    }

    @Test
    void aStorePastTheCapByItselfDoesntCostTheOthersTheirs() throws IOException {
        for (String world : new String[]{"Old", "Running"}) {
            save(world);
            TestFolders.store(lod, "sp-" + world, DIMENSION, 5000);
        }
        FarCleanup.run(lod, "sp-Running", saves, 4000);
        assertEquals(new TreeSet<>(Set.of("sp-Old", "sp-Running")), worlds());
        // A store of another world past the cap still goes
        FarCleanup.run(lod, "mp-host", saves, 6000);
        assertEquals(1, worlds().size());
    }

    @Test
    void theRunningWorldsStoreStaysWhateverTheSavesFolderSays() throws IOException {
        TestFolders.store(lod, "sp-Running", DIMENSION, 100);
        FarCleanup.run(lod, "sp-Running", saves, 1);
        assertEquals(Set.of("sp-Running"), worlds());
    }

    @Test
    void aStoreAnotherGameHasOpenStays() throws IOException {
        TestFolders.store(lod, "mp-other", DIMENSION, 5000);
        try (StoreLock lock = StoreLock.take(lod.resolve("mp-other").resolve(DIMENSION))) {
            FarCleanup.run(lod, "mp-host", saves, 100);
            assertEquals(Set.of("mp-other"), worlds());
        }
        FarCleanup.run(lod, "mp-host", saves, 100);
        assertEquals(Set.of(), worlds());
    }

    @Test
    void nothingGoesWhenTheSavesFolderCantBeListed() throws IOException {
        TestFolders.store(lod, "sp-Deleted", DIMENSION, 100);
        FarCleanup.run(lod, "mp-host", null, NO_CAP);
        FarCleanup.run(lod, "mp-host", game.resolve("missing"), NO_CAP);
        assertEquals(Set.of("sp-Deleted"), worlds());
    }

    @Test
    void pastTheCapTheStoreUsedLongestAgoGoesFirst() throws IOException {
        for (String world : new String[]{"Old", "Older", "Recent", "Running"}) {
            save(world);
            TestFolders.store(lod, "sp-" + world, DIMENSION, 1000);
        }
        TestFolders.used(lod.resolve("sp-Old"), 20);
        TestFolders.used(lod.resolve("sp-Older"), 30);
        TestFolders.used(lod.resolve("sp-Recent"), 1);
        TestFolders.used(lod.resolve("sp-Running"), 90);
        FarCleanup.run(lod, "sp-Running", saves, 3000);
        assertEquals(new TreeSet<>(Set.of("sp-Old", "sp-Recent", "sp-Running")), worlds());
        FarCleanup.run(lod, "sp-Running", saves, 2500);
        assertEquals(new TreeSet<>(Set.of("sp-Recent", "sp-Running")), worlds());
    }

    @Test
    void whatADeleteLeftBehindGoes() throws IOException {
        save("Kept");
        TestFolders.store(lod, "sp-Kept", DIMENSION, 100);
        TestFolders.store(lod, "sp-Kept", DIMENSION + ".discarded-1700000000000", 100);
        TestFolders.store(lod, "sp-Kept.discarded-1700000000000", DIMENSION, 100);
        FarCleanup.run(lod, "sp-Kept", saves, NO_CAP);
        assertEquals(Set.of("sp-Kept"), worlds());
        try (Stream<Path> dimensions = Files.list(lod.resolve("sp-Kept"))) {
            assertEquals(1, dimensions.count());
        }
    }
}
