package com.rinkynooble.shaderscompanion.client.levels;

import com.rinkynooble.shaderscompanion.platform.FileSwap;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;

/**
 * The files in which the shader loader keeps the player's options for each pack: {@code shaderpacks/<pack>.txt}. They
 * hold only what differs from the pack's defaults.
 */
final class PackOptionFiles {
    private final Path shaderpacks;

    PackOptionFiles(Path shaderpacks) {
        this.shaderpacks = shaderpacks;
    }

    boolean packThere(String pack) {
        return Files.exists(this.shaderpacks.resolve(pack));
    }

    /** The options in a pack's file, or null if it has none. */
    Map<String, String> read(String pack) throws IOException {
        Path file = this.file(pack);
        if (!Files.exists(file)) {
            return null;
        }
        Properties properties = new Properties();
        try (InputStream in = Files.newInputStream(file)) {
            properties.load(in);
        } catch (IllegalArgumentException e) {
            throw new IOException(file + " can't be read", e);
        }
        Map<String, String> options = new TreeMap<>();
        properties.stringPropertyNames().forEach(name -> options.put(name, properties.getProperty(name)));
        return options;
    }

    /** Puts a pack's file back as it was, null for none. */
    void write(String pack, Map<String, String> options) throws IOException {
        if (options == null) {
            Files.deleteIfExists(this.file(pack));
            return;
        }
        Properties properties = new Properties();
        properties.putAll(options);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        properties.store(out, null);
        FileSwap.replace(this.file(pack), out.toByteArray());
    }

    private Path file(String pack) {
        return this.shaderpacks.resolve(pack + ".txt");
    }
}
