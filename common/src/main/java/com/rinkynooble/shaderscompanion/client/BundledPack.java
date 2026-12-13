package com.rinkynooble.shaderscompanion.client;

import com.mojang.logging.LogUtils;
import com.rinkynooble.shaderscompanion.platform.FileSwap;
import com.rinkynooble.shaderscompanion.platform.Platform;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Pattern;
import org.slf4j.Logger;

/**
 * Installs the shader pack this jar carries (ABZA Shader) as {@code shaderpacks/ABZA Shader.zip}. The name has no
 * version, so the shader loader's selection ({@code config/iris.properties}, Oculus's {@code config/oculus.properties})
 * and the player's settings file ({@code shaderpacks/ABZA Shader.zip.txt}) carry over from one version to the next.
 * <p>
 * Runs once, from the mixin config plugin as the game launches: the shader loader reads its pack when the renderer
 * starts, before mods are constructed and their configs loaded, so the client config's {@code installBundledPack} is
 * read straight from its file here, or from the modpack's default one while there is none yet. Only classes outside
 * Minecraft are used. The file is written only when it is missing, or when it is a copy of this mod's and the jar carries
 * a different one: the copy it wrote last (its SHA-256 is kept in {@code config/shaderscompanion/bundled-pack.properties}),
 * or any that a released version carried ({@code bundled/released-packs.txt} in the jar, which a modpack that ships its
 * own record or a deleted {@code config} folder can't confuse). A file the player put there is left alone. Nothing else in
 * {@code shaderpacks} is touched.
 */
public final class BundledPack {
    /** The file name in shaderpacks: fixed, without a version. */
    public static final String FILE_NAME = "ABZA Shader.zip";
    private static final String PACK_RESOURCE = "/bundled/abza-shader.zip";
    private static final String INFO_RESOURCE = "/bundled/pack.properties";
    /** The packs the released versions carried: a SHA-256 and a name a line. */
    private static final String RELEASED_RESOURCE = "/bundled/released-packs.txt";
    private static final String CONFIG_FILE = "shaderscompanion-client.toml";
    private static final Pattern INSTALL_OFF = Pattern.compile("(?mi)^\\s*installBundledPack\\s*=\\s*\"?false\\b");
    private static final Logger LOGGER = LogUtils.getLogger();

    /** What happened at startup, for the status line. */
    static String status = "not checked yet";
    private static boolean done;

    private BundledPack() {
    }

    public static void installEarly() {
        if (done) {
            return;
        }
        done = true;
        try {
            if (!Platform.INSTANCE.isClient()) {
                status = "not on a server";
                return;
            }
            if (turnedOff(Platform.INSTANCE.configDir().resolve(CONFIG_FILE), Platform.INSTANCE.defaultConfigDir().resolve(CONFIG_FILE))) {
                status = "not installed (installBundledPack is off)";
                LOGGER.info("Shaders Companion: installBundledPack is off, shaderpacks/{} isn't checked", FILE_NAME);
                return;
            }
            byte[] bundled;
            try (InputStream in = BundledPack.class.getResourceAsStream(PACK_RESOURCE)) {
                if (in == null) {
                    status = "none in this jar";
                    return;
                }
                bundled = in.readAllBytes();
            }
            Properties info = new Properties();
            try (InputStream in = BundledPack.class.getResourceAsStream(INFO_RESOURCE)) {
                if (in != null) {
                    info.load(in);
                }
            }
            String name = info.getProperty("name", "ABZA Shader") + " " + info.getProperty("version", "?");
            install(bundled, name, releasedPacks(), Platform.INSTANCE.gameDir().resolve("shaderpacks"),
                    Platform.INSTANCE.configDir().resolve("shaderscompanion").resolve("bundled-pack.properties"));
        } catch (IOException | RuntimeException e) {
            status = "install failed: " + e;
            LOGGER.error("Shaders Companion: couldn't install the bundled shader pack as shaderpacks/{}", FILE_NAME, e);
        }
    }

    /** Whether the config file turns the pack off; while there is none, the modpack's default file it will be made from. */
    static boolean turnedOff(Path config, Path defaults) throws IOException {
        Path file = Files.isRegularFile(config) ? config : defaults;
        return Files.isRegularFile(file) && INSTALL_OFF.matcher(Files.readString(file, StandardCharsets.UTF_8)).find();
    }

    /** The packs the released versions carried, name by hash. */
    static Map<String, String> releasedPacks() throws IOException {
        Map<String, String> packs = new HashMap<>();
        try (InputStream in = BundledPack.class.getResourceAsStream(RELEASED_RESOURCE)) {
            if (in != null) {
                for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\\R")) {
                    if (!line.isBlank() && !line.startsWith("#")) {
                        String[] parts = line.strip().split("\\s+", 2);
                        packs.put(parts[0], parts[1]);
                    }
                }
            }
        }
        return packs;
    }

    static void install(byte[] bundled, String name, Map<String, String> released, Path shaderpacks, Path recordFile) throws IOException {
        Path target = shaderpacks.resolve(FILE_NAME);
        String bundledHash = sha256(bundled);
        Properties record = new Properties();
        if (Files.isRegularFile(recordFile)) {
            try (Reader reader = Files.newBufferedReader(recordFile, StandardCharsets.UTF_8)) {
                record.load(reader);
            }
        }
        String recordedHash = record.getProperty("sha256", "");
        String replaced = null;
        if (Files.exists(target)) {
            String current = sha256(Files.readAllBytes(target));
            if (current.equals(bundledHash)) {
                if (!bundledHash.equals(recordedHash)) {
                    saveRecord(recordFile, name, bundledHash);
                }
                status = name + " installed";
                LOGGER.info("Shaders Companion: {} is installed as shaderpacks/{}", name, FILE_NAME);
                return;
            }
            replaced = current.equals(recordedHash) ? record.getProperty("pack", "an older one") : released.get(current);
            if (replaced == null) {
                status = "shaderpacks/" + FILE_NAME + " isn't this mod's copy, left alone";
                LOGGER.warn("Shaders Companion: shaderpacks/{} isn't a copy this mod installed, so it is left alone. Delete it to get {} from the mod.",
                        FILE_NAME, name);
                return;
            }
        }
        FileSwap.replace(target, bundled);
        saveRecord(recordFile, name, bundledHash);
        boolean other = replaced != null && !replaced.equals(name);
        status = name + " installed" + (other ? ", replacing " + replaced : "");
        LOGGER.info("Shaders Companion: installed {} as shaderpacks/{}{}", name, FILE_NAME, other ? " (was " + replaced + ")" : "");
    }

    private static void saveRecord(Path recordFile, String name, String hash) throws IOException {
        Properties record = new Properties();
        record.setProperty("pack", name);
        record.setProperty("sha256", hash);
        Files.createDirectories(recordFile.getParent());
        try (Writer writer = Files.newBufferedWriter(recordFile, StandardCharsets.UTF_8)) {
            record.store(writer, "The copy of shaderpacks/" + FILE_NAME + " Shaders Companion installed last. It replaces the file only while it is this copy or one a released version carried.");
        }
    }

    private static String sha256(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
