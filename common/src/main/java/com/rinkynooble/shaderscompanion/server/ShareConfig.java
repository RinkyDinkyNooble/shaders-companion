package com.rinkynooble.shaderscompanion.server;

import com.rinkynooble.shaderscompanion.config.ConfigSpec;
import java.util.List;

/**
 * The server's settings for sharing far terrain and showing distant entities, saved in config/shaderscompanion-common.toml (a dedicated server's, or the
 * game's own for a singleplayer world opened to LAN). The file is read again when it changes (checked about once a
 * second while a server runs) and every setting applies at once, to the players online too.
 */
public final class ShareConfig {
    public static final ConfigSpec SPEC;
    public static final ConfigSpec.BooleanValue SHARE;
    public static final ConfigSpec.IntValue RADIUS;
    public static final ConfigSpec.IntValue KBPS_PER_PLAYER;
    public static final ConfigSpec.IntValue KBPS_TOTAL;
    public static final ConfigSpec.BooleanValue UPDATES;
    public static final ConfigSpec.BooleanValue HIDE_ENCLOSED;
    public static final ConfigSpec.BooleanValue LAN;
    public static final ConfigSpec.ConfigValue<List<? extends String>> EXCLUDED_DIMENSIONS;
    public static final ConfigSpec.IntValue CACHE_MB;
    public static final ConfigSpec.BooleanValue DISTANT_ENTITIES;
    public static final ConfigSpec.ConfigValue<List<? extends String>> DISTANT_CHOICE;
    public static final ConfigSpec.IntValue DISTANT_RANGE;
    public static final ConfigSpec.IntValue DISTANT_MOST;
    public static final ConfigSpec.IntValue DISTANT_KBPS;
    public static final ConfigSpec.BooleanValue DISTANT_HIDE_UNDERGROUND;
    public static final ConfigSpec.ConfigValue<List<? extends String>> DISTANT_EXCLUDED_DIMENSIONS;

    static {
        ConfigSpec.Builder builder = new ConfigSpec.Builder();
        builder.comment("Far terrain sharing: a server with Shaders Companion sends its players who have the mod (and the far store on) the world's saved",
                "chunks around them for their far terrain, so they see what has been explored without going there. That shows every such player",
                "the land and the buildings on it out to the radius below, far past the view distance. Where players hide their bases from each",
                "other, set enabled to false or name the dimension in excludedDimensions. Nothing is sent from player to player, no chunk is",
                "generated for it, and a player can turn it down (/shaderscompanion far server deny).",
                "The file is read again when you save it, and changes apply at once to the players online.").push("farShare");
        SHARE = builder
                .comment("Share the world's saved chunks with players who have Shaders Companion.")
                .definePermission("enabled", true);
        RADIUS = builder
                .comment("Most chunks around a player that are sent (each player asks for at most their own farRange). 64 chunks = 1,024 blocks.")
                .defineInRange("radius", 64, 8, 512);
        KBPS_PER_PLAYER = builder
                .comment("Most KB a second sent to one player.")
                .defineInRange("kbpsPerPlayer", 512, 16, 1 << 20);
        KBPS_TOTAL = builder
                .comment("Most KB a second sent to all players together (0: no limit beyond each player's).")
                .defineInRange("kbpsTotal", 4096, 0, 1 << 20);
        UPDATES = builder
                .comment("Send new and changed chunks as the server saves them (about 10 seconds after a change) to players for whom they are far terrain.")
                .define("updates", true);
        HIDE_ENCLOSED = builder
                .comment("Before sending, replace what can't be seen from outside with the rock around it (against x-ray): blocks with full blocks on",
                        "all six sides, such as ores, and rooms closed in by full blocks that lie inside one chunk (16 x 16 blocks). Rooms that cross",
                        "a chunk border or have a door or a window are sent as they are, with what stands in them, and so are ores on cave walls.",
                        "This doesn't hide bases.")
                .define("hideEnclosed", true);
        LAN = builder
                .comment("Also share when a singleplayer world is opened to LAN (with the players who join it).")
                .definePermission("lan", true);
        EXCLUDED_DIMENSIONS = builder
                .comment("Dimensions never shared, by id: [\"minecraft:the_nether\"].")
                .defineExclusions("excludedDimensions", entry -> entry instanceof String);
        CACHE_MB = builder
                .comment("Memory for columns already packed for sending, in MB (players near each other get the same columns).")
                .defineInRange("cacheMb", 32, 0, 1024);
        builder.pop();
        builder.comment("Distant entities (Minecraft 1.20.1): players who have Shaders Companion see other players and vehicles far past the view distance,",
                "as far as their far terrain reaches. Such a player's game is told where those are, so set enabled to false where nobody may",
                "know. Entities are only shown where the server has them loaded anyway: no chunk is loaded for it. A vehicle whose chunk is",
                "unloaded stays where it was last seen. Invisible players and spectators are never shown. Also used in singleplayer.",
                "The file is read again when you save it, and changes apply at once to the players online.").push("distantEntities");
        DISTANT_ENTITIES = builder
                .comment("Show distant entities to players who have Shaders Companion.")
                .definePermission("enabled", true);
        DISTANT_CHOICE = builder
                .comment("Which entities: an id (minecraft:boat), every entity of a mod (minecraft:*), a tag (#minecraft:raiders) or",
                        "@superbwarfare_vehicles for the vehicles of Superb Warfare and its addons. An entry with ! in front leaves out what the others",
                        "choose (!superbwarfare:drone). What a chosen entity rides is shown with it.")
                .defineListAllowEmpty(List.of("entities"), () -> List.of("minecraft:player", "@superbwarfare_vehicles", "!superbwarfare:vehicle_assembling_table"), entry -> entry instanceof String);
        DISTANT_RANGE = builder
                .comment("How far away they are shown, in blocks (each player sees at most as far as their own farRange).")
                .defineInRange("range", 4096, 64, 8192);
        DISTANT_MOST = builder
                .comment("Most entities shown to one player at a time: players first, then the nearest.")
                .defineInRange("maxPerPlayer", 64, 1, 512);
        DISTANT_KBPS = builder
                .comment("Most KB a second sent to one player for this.")
                .defineInRange("kbpsPerPlayer", 64, 4, 1 << 20);
        DISTANT_HIDE_UNDERGROUND = builder
                .comment("Don't show entities that no sky light reaches: in caves, cellars and closed rooms. Nobody could see them from afar, and a",
                        "cheating client can't learn where they are.")
                .definePermission("hideUnderground", true);
        DISTANT_EXCLUDED_DIMENSIONS = builder
                .comment("Dimensions where none are shown, by id: [\"minecraft:the_nether\"].")
                .defineExclusions("excludedDimensions", entry -> entry instanceof String);
        builder.pop();
        SPEC = builder.build("No far terrain is shared and no distant entities are shown");
    }

    private ShareConfig() {
    }

    /** Whether far terrain is shared, as far as the file says: not while it could never be read, for it may say no. */
    static boolean shares() {
        return SPEC.known() && SHARE.get();
    }

    /** Whether distant entities are shown; not while the file could never be read either. */
    static boolean showsEntities() {
        return SPEC.known() && DISTANT_ENTITIES.get();
    }
}
