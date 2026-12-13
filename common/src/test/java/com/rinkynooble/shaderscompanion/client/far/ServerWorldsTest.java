package com.rinkynooble.shaderscompanion.client.far;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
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
        return ServerWorlds.settle(lod, HOST, dimension, new ServerWorlds(lod).visit(HOST, dimension, seed));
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

    /** The last batch written to a store that took over the old one, this many minutes after it did. */
    private static void played(Path store, int minutes) throws IOException {
        Path journal = store.resolve(StoreJournal.FILE);
        Files.writeString(journal, "a batch");
        Files.setLastModifiedTime(journal, FileTime.fromMillis(Files.getLastModifiedTime(store.resolve(ServerWorlds.TAKEN_OVER)).toMillis() + minutes * 60_000L));
    }

    @Test
    void theWorldThePlayerLivesInKeepsTheOldStore() throws IOException {
        mark(lod.resolve(HOST).resolve(OVERWORLD), "home");
        mark(lod.resolve(HOST).resolve(NETHER), "nether");
        // One evening there, and then a look at the event world
        played(enter(OVERWORLD, 1), 60);
        assertEquals(null, land(enter(OVERWORLD, 2)));
        assertEquals("home", land(enter(OVERWORLD, 1)));
        // Entered often, with files that say nothing (copied to another disk, say)
        for (int visit = 0; visit < 3; visit++) {
            enter(NETHER, 1);
        }
        assertEquals(null, land(enter(NETHER, 2)));
        assertEquals("nether", land(enter(NETHER, 1)));
    }

    @Test
    void aLobbyOnTheWayDoesntKeepIt() throws IOException {
        Path shared = lod.resolve(HOST).resolve(OVERWORLD);
        mark(shared, "mixed");
        Path lobby = enter(OVERWORLD, 1);
        played(lobby, 1);
        assertEquals(null, land(enter(OVERWORLD, 2)));
        assertEquals("mixed", land(shared));
        assertFalse(Files.exists(lobby));
    }

    @Test
    void anOldStoreThatCantMoveNowIsUsedWhereItIs() throws IOException {
        Path shared = lod.resolve(HOST).resolve(OVERWORLD);
        mark(shared, "home");
        for (int visit = 0; visit < 3; visit++) {
            try (StoreLock open = StoreLock.take(shared)) {
                assertEquals(shared, enter(OVERWORLD, 1));
            }
        }
        Path own = enter(OVERWORLD, 1);
        assertNotEquals(shared, own);
        assertEquals("home", land(own));
        assertFalse(Files.exists(shared));
        assertEquals(own, enter(OVERWORLD, 1));
    }

    @Test
    void aStoreThatCantMoveNowIsPutBackLater() throws IOException {
        Path shared = lod.resolve(HOST).resolve(OVERWORLD);
        mark(shared, "mixed");
        Path first = enter(OVERWORLD, 1);
        try (StoreLock open = StoreLock.take(first)) {
            assertEquals(null, land(enter(OVERWORLD, 2)));
            assertEquals("mixed", land(first));
        }
        enter(OVERWORLD, 2);
        assertEquals("mixed", land(shared));
        assertFalse(Files.exists(first));
    }

    @Test
    void aListThatCantBeReadNowIsLeftAlone() throws IOException {
        Path shared = lod.resolve(HOST).resolve(OVERWORLD);
        mark(shared, "mixed");
        enter(OVERWORLD, 1);
        enter(OVERWORLD, 2);
        Path list = lod.resolve(ServerWorlds.FILE);
        Path aside = Files.move(list, lod.resolve("aside"));
        Files.createDirectory(list);
        assertEquals(null, land(enter(OVERWORLD, 3)), "nobody knows whether it is the first");
        assertEquals("mixed", land(shared));
        Files.delete(list);
        Files.move(aside, list);
        enter(OVERWORLD, 1);
        assertTrue(Files.readString(list).lines().filter(line -> line.startsWith(HOST)).count() == 2);
    }

    @Test
    void aServerThatHidesItsSeedKeepsOneStore() throws IOException {
        mark(lod.resolve(HOST).resolve(OVERWORLD), "home");
        long seed = 100;
        for (int visit = 1; visit < ServerWorlds.UNSTABLE; visit++) {
            Path store = enter(OVERWORLD, seed++);
            if (visit == 1) {
                played(store, 60);
            }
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
