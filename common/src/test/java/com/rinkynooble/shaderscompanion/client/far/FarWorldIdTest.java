package com.rinkynooble.shaderscompanion.client.far;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.rinkynooble.shaderscompanion.far.WorldIds;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FarWorldIdTest {
    private static final String DIMENSION = "minecraft_overworld";

    @TempDir
    Path game;
    private Path lod;
    private Path save;
    private Path store;
    private Path legacy;

    @BeforeEach
    void folders() throws IOException {
        lod = Files.createDirectories(game.resolve("lod"));
        save = Files.createDirectories(game.resolve("saves").resolve("New World"));
        store = lod.resolve(FarFolders.singleplayerKey(save));
        legacy = lod.resolve(FarFolders.legacySingleplayerKey(save));
    }

    private void makeStore(Path folder, String id) throws IOException {
        TestFolders.store(lod, folder.getFileName().toString(), DIMENSION, 100);
        if (id != null) {
            WorldIds.writeId(folder.resolve(FarWorldId.STORE_FILE), id, "a test");
        }
    }

    @Test
    void aWorldKeepsItsStore() throws IOException {
        makeStore(store, WorldIds.readOrCreate(save));
        FarWorldId.claim(lod, store, save);
        assertTrue(Files.isDirectory(store.resolve(DIMENSION)));
    }

    @Test
    void aStoreWithoutAnIdGetsTheWorlds() throws IOException {
        makeStore(store, null);
        FarWorldId.claim(lod, store, save);
        assertTrue(Files.isDirectory(store.resolve(DIMENSION)));
        assertEquals(WorldIds.read(save), WorldIds.readId(store.resolve(FarWorldId.STORE_FILE)));
    }

    @Test
    void anotherWorldsStoreOfTheSameNameGoes() throws IOException {
        makeStore(store, "another-world");
        FarWorldId.claim(lod, store, save);
        assertFalse(Files.exists(store.resolve(DIMENSION)));
        assertEquals(WorldIds.read(save), WorldIds.readId(store.resolve(FarWorldId.STORE_FILE)));
    }

    @Test
    void theStoreUnderTheUnhashedKeyMovesOnlyWhenItIsThisWorlds() throws IOException {
        String id = WorldIds.readOrCreate(save);
        makeStore(legacy, "another-world");
        FarWorldId.migrate(legacy, store, save);
        assertTrue(Files.exists(legacy));
        assertFalse(Files.exists(store));

        WorldIds.writeId(legacy.resolve(FarWorldId.STORE_FILE), id, "a test");
        FarWorldId.migrate(legacy, store, save);
        assertFalse(Files.exists(legacy));
        assertTrue(Files.isDirectory(store.resolve(DIMENSION)));

        // Never over a store that is there
        makeStore(legacy, id);
        FarWorldId.migrate(legacy, store, save);
        assertTrue(Files.exists(legacy));
    }
}
