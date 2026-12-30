package com.rinkynooble.shaderscompanion.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Which package may use which: each of the client's only those before it in {@link #ORDER}, so no two hang on each other
 * and a feature can be read, changed and ported by itself. The client's own package, which starts and runs them all, comes
 * last. What a dedicated server loads uses none of them.
 */
class PackagesTest {
    private static final List<String> ORDER = List.of("game", "gl", "settings", "pack", "hud", "liquid", "far", "world", "light", "material", "lattice", "fog", "heat", "cloud",
            "lamps", "view", "levels", "");
    private static final Set<String> ON_SERVERS = Set.of("compat", "config", "far", "server");
    /** A class of the client's as class files name it. */
    private static final Pattern CLIENT_CLASS = Pattern.compile("com/rinkynooble/shaderscompanion/client/(?:(\\w+)/)?(\\w+)");

    private static int place(String name) {
        assertTrue(ORDER.contains(name), "a package with no place in the order: " + name);
        return ORDER.indexOf(name);
    }

    private static List<Path> classes(Path folder) throws IOException {
        try (Stream<Path> files = Files.walk(folder)) {
            return files.filter(file -> file.toString().endsWith(".class")).toList();
        }
    }

    @Test
    void noPackageUsesOneAfterIt() throws IOException, URISyntaxException {
        Path mod = Path.of(ClientInit.class.getProtectionDomain().getCodeSource().getLocation().toURI()).resolve("com/rinkynooble/shaderscompanion");
        Set<String> wrong = new TreeSet<>();
        int seen = 0;
        for (Path file : classes(mod)) {
            String[] at = mod.relativize(file).toString().replace('\\', '/').split("/");
            boolean client = at[0].equals("client");
            if (!client && !ON_SERVERS.contains(at[0])) {
                continue;
            }
            int most = client ? place(at.length == 3 ? at[1] : "") : -1;
            Matcher used = CLIENT_CLASS.matcher(new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1));
            while (used.find()) {
                seen++;
                if (place(used.group(1) == null ? "" : used.group(1)) > most) {
                    wrong.add(mod.relativize(file) + " uses " + used.group());
                }
            }
        }
        assertTrue(seen > 1000, "found " + seen + " uses only: the test looks in the wrong place");
        assertEquals(Set.of(), wrong);
    }
}
