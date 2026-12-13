package com.rinkynooble.shaderscompanion.client.far;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FarFoldersTest {
    @TempDir
    Path root;

    @Test
    void namesThatDifferNeverShareAFolder() {
        Set<String> folders = new HashSet<>();
        String[] names = {"New World", "New_World", "New-World", "new world?", "..", ".", "...", "a/b", "a\\b", "a_b", "世界", "世界2", "x".repeat(200), "x".repeat(201)};
        for (String name : names) {
            String safe = FarFolders.safe(name);
            assertTrue(folders.add(safe), name);
            assertEquals(root.toAbsolutePath().normalize(), FarFolders.child(root, safe).getParent());
        }
        assertEquals("New_World", FarFolders.safe("New_World"));
    }

    @Test
    void aFolderNeverLiesOutsideItsRoot() {
        for (String bad : new String[]{"", ".", "..", "...", "a/b", "..\\x", "C:", "a b", "x".repeat(121)}) {
            assertThrows(IllegalArgumentException.class, () -> FarFolders.child(root, bad), bad);
        }
    }

    @Test
    void theUnhashedKeyDiffersFromTheHashedOneOnlyWhereNamesWereChanged() {
        assertEquals("sp-Plain", FarFolders.singleplayerKey(Path.of("saves", "Plain")));
        assertEquals("sp-Plain", FarFolders.legacySingleplayerKey(Path.of("saves", "Plain")));
        assertEquals("sp-New_World", FarFolders.legacySingleplayerKey(Path.of("saves", "New World")));
        assertNotEquals("sp-New_World", FarFolders.singleplayerKey(Path.of("saves", "New World")));
    }

    @Test
    void discardDeletesOneStoreAndNothingElse() throws IOException {
        Path store = TestFolders.store(root, "sp-A", "minecraft_overworld", 3000);
        Path other = TestFolders.store(root, "sp-B", "minecraft_overworld", 10);
        assertEquals(TestFolders.bytes(root.resolve("sp-A")), FarFolders.discard(root, store.getParent(), "a test"));
        assertFalse(Files.exists(root.resolve("sp-A")));
        assertTrue(Files.exists(other));
        try (Stream<Path> left = Files.list(root)) {
            assertEquals(1, left.count());
        }
    }

    @Test
    void discardRefusesWhatIsNoStore() throws IOException {
        Path lod = Files.createDirectories(root.resolve("lod"));
        Path outside = TestFolders.store(root, "saves", "world", 10);
        assertThrows(IOException.class, () -> FarFolders.discard(lod, lod, "a test"));
        assertThrows(IOException.class, () -> FarFolders.discard(lod, outside, "a test"));
        assertThrows(IOException.class, () -> FarFolders.discard(lod, lod.resolve("..").resolve("saves"), "a test"));
        assertThrows(IOException.class, () -> FarFolders.discard(lod, lod.resolve("missing"), "a test"));
        assertTrue(Files.exists(outside));
    }

    @Test
    void aServersStoresAreCountedTogether() throws IOException {
        Path open = TestFolders.store(root, "mp-host-w111111111111", "minecraft_overworld", 1000);
        TestFolders.store(root, "mp-host-w111111111111", "minecraft_the_nether", 200);
        TestFolders.store(root, "mp-host", "minecraft_overworld", 30);
        TestFolders.store(root, "mp-host2", "minecraft_overworld", 4000);
        TestFolders.store(root, "sp-host", "minecraft_overworld", 5000);
        assertEquals(230, FarFolders.serverBytesElsewhere(root, "mp-host", open));
    }
}
