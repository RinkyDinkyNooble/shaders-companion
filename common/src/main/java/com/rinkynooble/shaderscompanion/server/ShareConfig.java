package com.rinkynooble.shaderscompanion.server;

import com.rinkynooble.shaderscompanion.config.ConfigSpec;
import java.util.List;

/**
 * The server's far terrain sharing settings, saved in config/shaderscompanion-common.toml (a dedicated server's, or the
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
                .define("lan", true);
        EXCLUDED_DIMENSIONS = builder
                .comment("Dimensions never shared, by id: [\"minecraft:the_nether\"].")
                .defineListAllowEmpty(List.of("excludedDimensions"), List::of, entry -> entry instanceof String);
        CACHE_MB = builder
                .comment("Memory for columns already packed for sending, in MB (players near each other get the same columns).")
                .defineInRange("cacheMb", 32, 0, 1024);
        builder.pop();
        SPEC = builder.build("No far terrain is shared");
    }

    private ShareConfig() {
    }

    /** Whether far terrain is shared, as far as the file says: not while it could never be read, for it may say no. */
    static boolean shares() {
        return SPEC.known() && SHARE.get();
    }
}
