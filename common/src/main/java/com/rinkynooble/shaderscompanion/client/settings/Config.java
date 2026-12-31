package com.rinkynooble.shaderscompanion.client.settings;

import com.rinkynooble.shaderscompanion.config.ConfigSpec;

/** Client settings, saved in config/shaderscompanion-client.toml. */
public final class Config {
    public static final ConfigSpec SPEC;
    public static final ConfigSpec.BooleanValue ENABLED;
    public static final ConfigSpec.IntValue FACE_SIZE;
    public static final ConfigSpec.IntValue FACES_PER_FRAME;
    public static final ConfigSpec.IntValue MAX_DISTANCE;
    public static final ConfigSpec.BooleanValue ENTITIES;
    public static final ConfigSpec.IntValue ENTITY_DISTANCE;
    public static final ConfigSpec.IntValue MAX_ENTITIES;
    public static final ConfigSpec.BooleanValue ENTITY_LOD;
    public static final ConfigSpec.BooleanValue BLOCK_ENTITIES;
    public static final ConfigSpec.IntValue BLOCK_ENTITY_DISTANCE;
    public static final ConfigSpec.IntValue MAX_BLOCK_ENTITIES;
    public static final ConfigSpec.BooleanValue MIRROR;
    public static final ConfigSpec.IntValue MIRROR_SCALE;
    public static final ConfigSpec.BooleanValue MIRROR_LOD;
    public static final ConfigSpec.BooleanValue MIRROR_SHADOWS;
    public static final ConfigSpec.BooleanValue INSTALL_BUNDLED_PACK;
    public static final ConfigSpec.BooleanValue LEVELS;
    public static final ConfigSpec.BooleanValue LATTICE;
    public static final ConfigSpec.ConfigValue<Integer> LATTICE_SIZE;
    public static final ConfigSpec.IntValue LATTICE_BUDGET;
    public static final ConfigSpec.BooleanValue LIGHT_LEAK_FIX;
    public static final ConfigSpec.BooleanValue EMISSIVE_TEXTURES;
    public static final ConfigSpec.BooleanValue MATERIALS;
    public static final ConfigSpec.BooleanValue FLUIDS;
    public static final ConfigSpec.BooleanValue CLOUDS;
    public static final ConfigSpec.BooleanValue FOG;
    public static final ConfigSpec.BooleanValue HEAT;
    public static final ConfigSpec.BooleanValue LIGHTS;
    public static final ConfigSpec.IntValue LIGHTS_BLOCK_ENTITY_DISTANCE;
    public static final ConfigSpec.BooleanValue FAR_STORE;
    public static final ConfigSpec.IntValue FAR_STORE_BUDGET;
    public static final ConfigSpec.IntValue FAR_STORE_CACHE_MB;
    public static final ConfigSpec.IntValue FAR_STORE_DISK_MB;
    public static final ConfigSpec.IntValue FAR_RANGE;
    public static final ConfigSpec.IntValue FAR_PIXELS_PER_VOXEL;
    public static final ConfigSpec.BooleanValue FAR_TERRAIN_DEBUG;
    public static final ConfigSpec.IntValue FAR_GPU_MB;
    public static final ConfigSpec.ConfigValue<String> FAR_TERRAIN;
    public static final ConfigSpec.BooleanValue FAR_EDGE_FADE;
    public static final ConfigSpec.IntValue FAR_SHADOW_SIZE;
    public static final ConfigSpec.BooleanValue FAR_TERRAIN_IN_VIEWS;
    public static final ConfigSpec.BooleanValue FAR_AUTO_IMPORT;
    public static final ConfigSpec.ConfigValue<java.util.List<? extends String>> FAR_HIDDEN_BLOCKS;
    public static final ConfigSpec.BooleanValue FAR_SERVER_TERRAIN;
    public static final ConfigSpec.IntValue FAR_SERVER_DISK_MB;
    public static final ConfigSpec.IntValue FAR_SERVER_KBPS;
    public static final ConfigSpec.BooleanValue DISTANT_ENTITIES;

    static {
        ConfigSpec.Builder builder = new ConfigSpec.Builder();
        ENABLED = builder
                .comment("Draw the extra views (the cube around the camera and the mirror view) while a shader pack reads them. Off stops all of the mod's drawing; /shaderscompanion on and off change this in game.")
                .define("enabled", true);
        FACE_SIZE = builder
                .comment("Pixels per side of each of the six cube faces. Higher is sharper and costs more.")
                .defineInRange("faceSize", 512, 64, 1024);
        FACES_PER_FRAME = builder
                .comment("Cube faces redrawn each frame. 6 refreshes the whole view every frame; 2 every third frame.")
                .defineInRange("facesPerFrame", 2, 1, 6);
        MAX_DISTANCE = builder
                .comment("Furthest terrain drawn, in blocks. 0 uses the render distance.")
                .defineInRange("maxDistance", 0, 0, 4096);
        ENTITIES = builder
                .comment("Draw mobs, players and other entities into the view.")
                .define("entities", true);
        ENTITY_DISTANCE = builder
                .comment("Furthest entity drawn, in blocks.")
                .defineInRange("entityDistance", 48, 4, 256);
        MAX_ENTITIES = builder
                .comment("Most entities drawn per frame, nearest first. Those in the beam of a lamp come on top, up to twice this number in the beam, so their shadows stay.")
                .defineInRange("maxEntities", 48, 0, 1024);
        ENTITY_LOD = builder
                .comment("Redraw far mobs and block entities into the views less often (every 2nd frame from 16 blocks away, every 3rd from 32, every 4th from 48), moving them with their last pose in between. Saves processor time in crowded places; mobs and block entities near you are redrawn every frame.")
                .define("entityLod", true);
        BLOCK_ENTITIES = builder
                .comment("Draw block entities (chests, signs, banners, modded machines) into the view.")
                .define("blockEntities", true);
        BLOCK_ENTITY_DISTANCE = builder
                .comment("Furthest block entity drawn, in blocks.")
                .defineInRange("blockEntityDistance", 24, 4, 128);
        MAX_BLOCK_ENTITIES = builder
                .comment("Most block entities drawn per frame, nearest first. Those in the beam of a lamp come on top, up to twice this number in the beam, so their shadows stay.")
                .defineInRange("maxBlockEntities", 32, 0, 1024);
        MIRROR = builder
                .comment("Render the mirror view: the world mirrored in the largest water surfaces, glass walls and mirrors on screen (as many as the shader pack asks for), for sharp reflections that show your own player.")
                .define("mirror", true);
        MIRROR_SCALE = builder
                .comment("Resolution of the mirror view, in percent of the screen's. Lower is faster and blurrier.")
                .defineInRange("mirrorScale", 100, 25, 100);
        MIRROR_LOD = builder
                .comment("Draw a mirror's view at a lower resolution while the mirror covers little of the screen (three quarters below about a third of the screen's centre, half below about a sixth). A mirror block's view always keeps its full resolution.")
                .define("mirrorLod", true);
        MIRROR_SHADOWS = builder
                .comment("Keep the shadows of what the mirror view shows. Oculus draws only the shadows that can fall into your own view, so without this, things behind you lose their shadows in reflections, and the shadows come and go as you move. Off draws fewer shadows while a mirror is on screen.")
                .define("mirrorShadows", true);
        INSTALL_BUNDLED_PACK = builder
                .comment("Install the shader pack this mod comes with (ABZA Shader) as shaderpacks/ABZA Shader.zip at startup, and update it with the mod. A file you put there yourself is never replaced.")
                .define("installBundledPack", true);
        LEVELS = builder
                .comment("Minecraft 1.20.1: shader levels, for modpacks. With config/shaderscompanion-levels.json there, the first start picks a shader pack and its settings by the graphics card, and the main menu has a button to change them. Without that file nothing happens. Read when the game starts.")
                .define("levels", true);
        LATTICE = builder
                .comment("Keep the lattice while a shader pack reads it: a copy of the blocks around you (their shapes in quarter blocks, their light and what kind of block they are) that the pack uses for lighting that doesn't depend on what is on screen. Built from the world and updated only where blocks or light change.")
                .define("lattice", true);
        LATTICE_SIZE = builder
                .comment("Width of the lattice around you, in blocks (it is 128 blocks tall). 128 uses 42 MB of video memory, 256 uses 168 MB.")
                .defineInList("latticeSize", 128, java.util.List.of(64, 128, 256));
        LATTICE_BUDGET = builder
                .comment("Most processor time spent on the lattice per frame, in microseconds. It is used up only while blocks wait to be read: on joining a world, after a teleport or while flying fast.")
                .defineInRange("latticeBudget", 1000, 100, 20000);
        LIGHT_LEAK_FIX = builder
                .comment("While a shader pack is on: smooth lighting takes no light from stairs, slabs and other partial blocks through their closed sides, so a wall of stairs with its flat back to a dark room doesn't light the floor, ceiling and walls along it with the daylight outside. Off is Minecraft's own smooth lighting. The world's terrain is rebuilt when this changes.")
                .define("lightLeakFix", true);
        EMISSIVE_TEXTURES = builder
                .comment("Minecraft 1.20.1 with both Flerovium and Entity Texture Features (ETF) installed: show the glowing parts a resource pack gives mobs (its _e.png textures, such as the eyes of Tissou's Zombie Pack), which Flerovium's faster model drawing otherwise leaves out. Only the parts that glow (a zombie's head, for its eyes) are drawn without Flerovium's speed-up. Does nothing without those mods.")
                .define("emissiveTextures", true);
        MATERIALS = builder
                .comment("Give blocks without their own PBR maps material values (how smooth, how reflective, whether metal) for a shader pack that reads them: vanilla blocks and some tech mods' machines from the mod's own tables, other modded blocks from their sound, tags and name, and any block from config/shaderscompanion-materials.json or the .rules files in config/shaderscompanion (see example.rules there). A resource pack's own PBR maps win. Takes effect when the shader pack is next loaded.")
                .define("materials", true);
        FLUIDS = builder
                .comment("Tell a shader pack that reads them about liquids: which liquid each modded liquid block is, each liquid's look (colour, fog inside it, glow, heat, thickness, waves, drops on the screen) from the liquid itself and config/shaderscompanion/fluids.txt, and which liquid you are in or last left. Takes effect when the shader pack is next loaded.")
                .define("fluids", true);
        CLOUDS = builder
                .comment("Companion clouds, for a shader pack that reads them: the mod keeps the cloud field (where clouds are and of which kind, per dimension and biome from config/shaderscompanion-clouds.json; the wind; the wakes entities cut through them; the noise their shapes are made of) and the pack draws and lights them. Off, or for a pack that doesn't read them, the pack draws its own clouds. /shaderscompanion clouds reload reads the JSON file again.")
                .define("clouds", true);
        FOG = builder
                .comment("World-space fog, for a shader pack that reads it: the mod keeps where fog is in the world (valleys and water that collect it, rooms and caves outside air doesn't reach, the light there, the hour and weather it forms in; per dimension and biome from config/shaderscompanion-fog.json) and the pack draws and lights it. Off, or for a pack that doesn't read it, the pack draws its own fog. /shaderscompanion fog reload reads the JSON file again.")
                .define("fog", true);
        HEAT = builder
                .comment("Hot air, for a shader pack that shows it (ABZA Shader's Thermal Air Simulation): the mod works out how heat rises from lava, fire and other hot blocks and how hot the place is, and the pack makes the air shimmer there. Which blocks are hot can be changed in config/shaderscompanion/heat.txt; /shaderscompanion heat reload reads it again.")
                .define("heat", true);
        LIGHTS = builder
                .comment("Lamps, for a shader pack that draws them: beams with shadows from what players hold (the items and TaCZ attachments in config/shaderscompanion-lights.json), the muzzle flashes of TaCZ's guns, and lights from other mods. /shaderscompanion lights reload reads the JSON file again.")
                .define("lights", true);
        LIGHTS_BLOCK_ENTITY_DISTANCE = builder
                .comment("How far from you chests, signs, machines and other block entities cast shadows in a lamp's light, in blocks. Minecraft draws most of them up to 64 blocks away. A higher number costs speed in rooms full of them.")
                .defineInRange("lightsBlockEntityDistance", 64, 0, 256);
        FAR_STORE = builder
                .comment("Far terrain past the chunk terrain: keep the mod's own copy of the world for it in shaderscompanion/lod (the chunks you load; in singleplayer the world's saved chunks too; on a server with Shaders Companion what it shares), for a shader pack that draws it, such as ABZA Shader. /shaderscompanion far on and far off change this and farTerrain together.")
                .define("farStore", true);
        FAR_STORE_BUDGET = builder
                .comment("Most processor time per frame spent copying the world for far terrain, in microseconds. It is used up only while sections wait to be copied: on joining a world, after a teleport or while flying fast.")
                .defineInRange("farStoreBudget", 150, 20, 2000);
        FAR_STORE_CACHE_MB = builder
                .comment("Memory for the far terrain kept ready near you, in MB.")
                .defineInRange("farStoreCacheMb", 64, 16, 8192);
        FAR_STORE_DISK_MB = builder
                .comment("Most disk space for far terrain, in MB, every world and server together. Past it, joining a world deletes the far stores of the worlds and servers used longest ago (they fill again when you go back: a singleplayer world's from its saved chunks); the world you are in keeps its own, and stops adding saved chunks to it at this size. The far stores of deleted singleplayer worlds are deleted too.")
                .defineInRange("farStoreDiskMb", 4096, 256, 1048576);
        FAR_RANGE = builder
                .comment("How far the far terrain reaches, in blocks.")
                .defineInRange("farRange", 1024, 64, 32768);
        FAR_PIXELS_PER_VOXEL = builder
                .comment("Far terrain detail: the most pixels one of its voxels may cover before a finer level is used. Lower is sharper and costs more.")
                .defineInRange("farPixelsPerVoxel", 2, 1, 8);
        FAR_TERRAIN_DEBUG = builder
                .comment("Show the far terrain in the mod's debug view where the screen shows sky, while the shader pack doesn't draw it itself (a pack that reads it, such as ABZA Shader, does; needs farStore). /shaderscompanion far show, far show alone and far hide change this in game.")
                .define("farTerrainDebug", false);
        FAR_GPU_MB = builder
                .comment("Most video memory for the far terrain's geometry, in MB. The buffer grows to this as terrain is meshed. If it isn't enough, the farthest land is left out.")
                .defineInRange("farGpuMb", 256, 32, 4096);
        FAR_TERRAIN = builder
                .comment("Whose far terrain is drawn past the chunk terrain while farStore is on: auto draws the mod's own unless a Voxy mod is loaded, companion draws the mod's own always, off draws none. /shaderscompanion far mode changes this in game.")
                .defineInList("farTerrain", "auto", java.util.List.of("auto", "companion", "off"));
        FAR_EDGE_FADE = builder
                .comment("Fade the far terrain out over the last tenth of farRange with a pattern the shader pack's TAA smooths into a soft edge (only while the pack jitters it for TAA).")
                .define("farEdgeFade", true);
        FAR_SHADOW_SIZE = builder
                .comment("The far terrain's shadow map, drawn while the shader pack reads it (ABZA Shader's \"Horizon shadows\"): pixels along a side of each of its two maps, the near one (512 blocks around you) and the far one (out to farRange). Larger is sharper and takes more video memory (2048: 32 MB).")
                .defineInRange("farShadowSize", 2048, 512, 4096);
        FAR_TERRAIN_IN_VIEWS = builder
                .comment("Draw the far terrain into the mod's own views (the cube and the mirror view, which the shader pack's reflections read) while farStore is on and farTerrain isn't off. The views draw it also while a Voxy mod draws the far terrain on screen: nothing else draws far terrain into them.")
                .define("farTerrainInViews", true);
        FAR_AUTO_IMPORT = builder
                .comment("In singleplayer, add generated chunks to the far terrain without /shaderscompanion lod import: the world's saved chunks within farRange of you that are new or changed since the far store last read them, and those the world saves there while you play (a pre-generator's such as Chunky's, or anything generated away from you). Runs in the background while little else waits. In multiplayer only what the server sends you is stored.")
                .define("farAutoImport", true);
        FAR_HIDDEN_BLOCKS = builder
                .comment("Blocks the far terrain leaves out, drawn as the air around them: block ids (minecraft:command_block), every block of a mod (modid:*) or block tags (#minecraft:...). The default leaves out command blocks (Lost Cities buildings can hold command blocks that turn into other blocks once you come near), structure blocks and jigsaw blocks; barriers, light blocks and structure voids are left out anyway. A change applies from the next world join to what is stored from then on: places stored before keep what they had until you visit them again or run /shaderscompanion lod import.")
                .defineListAllowEmpty(java.util.List.of("farHiddenBlocks"),
                        () -> java.util.List.of("minecraft:command_block", "minecraft:chain_command_block", "minecraft:repeating_command_block", "minecraft:structure_block",
                                "minecraft:jigsaw"),
                        entry -> entry instanceof String);
        FAR_SERVER_TERRAIN = builder
                .comment("Take the far terrain a server with Shaders Companion shares (the world's saved chunks within your farRange, sent in the background, so you see what has been explored without going there; stored like the chunks you load). /shaderscompanion far server deny turns it down for one server.")
                .define("farServerTerrain", true);
        FAR_SERVER_DISK_MB = builder
                .comment("Most disk space for far terrain one server sends you, in MB, all its worlds together; past it nothing more is asked for. Taking from a server also pauses while the disk has less than 2 GB free.")
                .defineInRange("farServerDiskMb", 2048, 64, 1048576);
        FAR_SERVER_KBPS = builder
                .comment("Most KB a second a server may send you far terrain at (the server has its own limit too).")
                .defineInRange("farServerKbps", 1024, 16, 1 << 20);
        DISTANT_ENTITIES = builder
                .comment("Minecraft 1.20.1: show the players and vehicles a server with Shaders Companion tells you of beyond what the game shows, as far as your far terrain reaches (farRange). Also works in singleplayer. Needs the far terrain; what is shown is the server's choice (its config/shaderscompanion-common.toml).")
                .define("distantEntities", true);
        SPEC = builder.build("The defaults are used");
    }

    private Config() {
    }
}
