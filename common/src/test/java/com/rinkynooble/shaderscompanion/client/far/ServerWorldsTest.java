package com.rinkynooble.shaderscompanion.client.far;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ServerWorldsTest {
    private static final String HOST = "mp-play.example.net";
    private static final String OVERWORLD = "minecraft_overworld";
    private static final String NETHER = "minecraft_the_nether";

    @TempDir
    Path lod;

    /** Enters a world as the game does (each time from the files alone) and returns its store's folder. */
    private Path enter(String dimension, long seed) {
        ServerWorlds.Found found = new ServerWorlds(lod).visit(HOST, dimension, seed);
        ServerWorlds.settle(lod, HOST, dimension, found);
        return lod.resolve(found.key()).resolve(dimension);
    }

    /** Puts something recognisable into a store. */
    private static void mark(Path store, String land) throws IOException {
        Files.createDirectories(store);
        Files.writeString(store.resolve("land.txt"), land);
    }

    private static String land(Path store) throws IOException {
        Path file = store.resolve("land.txt");
        return Files.exists(file) ? Files.readString(file) : null;
    }

    @Test
    void aNormalServerKeepsTheStoreItHad() throws IOException {
        mark(lod.resolve(HOST).resolve(OVERWORLD), "home");
        mark(lod.resolve(HOST).resolve(NETHER), "nether");
        for (int visit = 0; visit < 10; visit++) {
            assertEquals("home", land(enter(OVERWORLD, 1)));
            assertEquals("nether", land(enter(NETHER, 1)));
        }
    }

    @Test
    void worldsBehindOneAddressNeverShareAStore() throws IOException {
        Path lobby = enter(OVERWORLD, 1);
        mark(lobby, "lobby");
        Path survival = enter(OVERWORLD, 2);
        assertNotEquals(lobby, survival);
        assertEquals(null, land(survival));
        mark(survival, "survival");
        for (int visit = 0; visit < 10; visit++) {
            assertEquals("lobby", land(enter(OVERWORLD, 1)));
            assertEquals("survival", land(enter(OVERWORLD, 2)));
        }
    }

    @Test
    void aStoreOfSeveralWorldsMixedIsUsedByNone() throws IOException {
        Path shared = lod.resolve(HOST).resolve(OVERWORLD);
        mark(shared, "mixed");
        // The first world can't know yet; from the second on nobody has it, and it isn't lost
        assertEquals("mixed", land(enter(OVERWORLD, 1)));
        for (int visit = 0; visit < 10; visit++) {
            assertEquals(null, land(enter(OVERWORLD, 2)));
            assertEquals(null, land(enter(OVERWORLD, 1)));
            assertEquals("mixed", land(shared));
            assertFalse(Files.exists(shared.resolve(ServerWorlds.TAKEN_OVER)));
        }
    }

    @Test
    void aServerThatHidesItsSeedKeepsOneStore() throws IOException {
        mark(lod.resolve(HOST).resolve(OVERWORLD), "home");
        long seed = 100;
        for (int visit = 1; visit < ServerWorlds.UNSTABLE; visit++) {
            enter(OVERWORLD, seed++);
        }
        for (int visit = 0; visit < 20; visit++) {
            assertEquals("home", land(enter(OVERWORLD, seed++)));
        }
        // It stops hiding it
        Path own = enter(OVERWORLD, 7);
        own = enter(OVERWORLD, 7);
        assertNotEquals(HOST, own.getParent().getFileName().toString());
        assertEquals(own, enter(OVERWORLD, 7));
    }

    @Test
    void manyWorldsWithOneSeenAgainAreStillToldApart() {
        for (long seed = 0; seed < 5; seed++) {
            enter(OVERWORLD, seed);
            enter(OVERWORLD, 50);
        }
        for (long seed = 10; seed < 15; seed++) {
            assertNotEquals(HOST, enter(OVERWORLD, seed).getParent().getFileName().toString());
        }
    }

    @Test
    void aDamagedListIsReadAsFarAsItGoes() throws IOException {
        Path first = enter(OVERWORLD, 1);
        Files.writeString(lod.resolve(ServerWorlds.FILE), Files.readString(lod.resolve(ServerWorlds.FILE)) + "rubbish\n../x y 0123 4\nmp-a b 0123456789ab -1\n");
        assertEquals(first, enter(OVERWORLD, 1));
        assertFalse(new ServerWorlds(lod).visit(HOST, OVERWORLD, 2).alone());
        assertTrue(new ServerWorlds(lod).visit("mp-other", OVERWORLD, 2).alone());
    }

    @Test
    void theStoresOfAnAddressAreKnownByTheirNames() {
        for (String key : new String[]{HOST, HOST + "-s0123456789ab", HOST + "-wba9876543210"}) {
            assertTrue(FarFolders.belongsTo(key, HOST), key);
        }
        for (String key : new String[]{HOST + "2", HOST + "-s0123", HOST + "-x0123456789ab", "mp-play", "sp-" + HOST}) {
            assertFalse(FarFolders.belongsTo(key, HOST), key);
        }
    }
}
