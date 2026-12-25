package com.rinkynooble.shaderscompanion.forge;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class SuperbWarfarePartsTest {
    @Test
    void withoutTheModsClassesThereIsNoReader() {
        assertThrows(ClassNotFoundException.class, () -> new SuperbWarfareParts(SuperbWarfarePartsTest.class.getClassLoader()));
    }

    /** With Superb Warfare's jar and the ones it needs in libs/ (tools/libs.py), every method is there by its name; else not looked at. */
    @Test
    void theModHasEveryMethodByItsName() throws Exception {
        Path libs = libs();
        assumeTrue(libs != null);
        URL[] jars = {libs.resolve("superbwarfare-0.8.9.2.jar").toUri().toURL(), libs.resolve("geckolib-4.8.4.jar").toUri().toURL()};
        try (URLClassLoader loader = new URLClassLoader(jars, SuperbWarfarePartsTest.class.getClassLoader())) {
            assertDoesNotThrow(() -> new SuperbWarfareParts(loader).all());
        }
    }

    /** The checkout's libs folder, or the main checkout's in a worktree under it. */
    private static Path libs() {
        for (Path folder = Path.of("").toAbsolutePath(); folder != null; folder = folder.getParent()) {
            if (Files.exists(folder.resolve("libs/superbwarfare-0.8.9.2.jar"))) {
                return folder.resolve("libs");
            }
        }
        return null;
    }
}
