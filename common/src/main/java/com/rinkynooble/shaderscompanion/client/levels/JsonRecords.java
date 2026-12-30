package com.rinkynooble.shaderscompanion.client.levels;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import com.rinkynooble.shaderscompanion.platform.FileSwap;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Saves a record as a JSON file and reads it again. */
final class JsonRecords {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().serializeNulls().disableHtmlEscaping().create();

    private JsonRecords() {
    }

    static void write(Path file, Record content) throws IOException {
        FileSwap.replace(file, GSON.toJson(content).getBytes(StandardCharsets.UTF_8));
    }

    /** What the file lacks is null, 0 or false. */
    static <T extends Record> T read(Path file, Class<T> type) throws IOException {
        T content;
        try {
            content = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), type);
        } catch (JsonParseException e) {
            throw new IOException(file + " can't be read", e);
        }
        if (content == null) {
            throw new IOException(file + " is empty");
        }
        return content;
    }
}
