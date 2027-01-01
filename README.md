# Shaders Companion

A mod for Minecraft 1.20.1 (Forge) and 1.21.1, 1.21.11, 26.1, 26.2 and 26.3 (NeoForge and Fabric) that gives shader packs a second view and far terrain. Screen-space reflections can only show what is on screen; with this mod a shader pack can also reflect what is behind or beside the player, and draw the land past the render distance.

The newest version is 4.6.0-beta for Minecraft 1.20.1 and 4.1.0-beta for the others. "4.1.0", "4.2.0", "4.3.0" and "4.6.0" below mark what is new in those betas.

| A shader pack gets | How it works | For pack authors |
|---|---|---|
| A cube around the camera, and mirror views of water, glass and mirrors with your own player in them | [Views](#views) | [Cube](API.md#cube), [Mirror view](API.md#mirror-view) |
| The lattice: the blocks around the camera with their shapes and light, and how open each place is | [The lattice](#the-lattice) | [Lattice](API.md#lattice) |
| Material classes for blocks, items and entities without PBR maps | [Materials](#materials) | [Material classes](API.md#material-classes) |
| Far terrain out to 1,024 blocks by default, which a server with the mod can share with its players | [Far terrain](#far-terrain), [Servers](#servers) | [Far terrain](API.md#far-terrain) |
| Every liquid's look, and drops on the screen | [Liquids](#liquids) | [Fluid table](API.md#fluid-table) |
| Hot air (4.2.0) | [Hot air](#hot-air) | [Heat](API.md#heat) |
| Flashlights, gun lights and muzzle flashes, and other mods' lights (4.6.0) | [Lamps](#lamps) | [Lamps](API.md#lamps) |
| World-space fog and clouds (4.1.0) | [Fog and clouds](#fog-and-clouds) | [Fog](API.md#fog), [Clouds](API.md#clouds) |
| Where rain falls, and a clock all players share (4.1.0) | [Rain cover](#rain-cover) | [Rain cover](API.md#rain-cover), [World clock](API.md#world-clock) |

The rest of this page: [Versions](#versions), [Install](#install), [Bundled shader pack](#bundled-shader-pack), [Shader levels](#shader-levels), [Requirements](#requirements), [Commands](#commands), [Settings](#settings), [Building](#building), [Unit tests](#unit-tests), [Dev check](#dev-check). [PORTING.md](PORTING.md) says where code goes and which package holds what.

ABZA Shader comes with the mod in the same version and reads all of it.

**The mirror view is experimental.** In ABZA Shader it is "Planar Mirrors" (Shaders Companion screen), on in the Ultra and Max presets. That option, or `mirror = false` in the config, turns it off and leaves the cube's reflections working.

![A wall of dark glass reflecting the player and the city behind them](curseforge/images/reflection-distant-horizons.jpg)

| Without the mod | With the mod |
|---|---|
| ![A black glass wall without the mod](curseforge/images/mirror-without.jpg) | ![The same wall with the mod](curseforge/images/mirror-with.jpg) |

## Versions

One jar per Minecraft version and loader, all with the same features but for what is marked 4.2.0, 4.3.0 or 4.6.0, which only 1.20.1 has so far. On Fabric, which gives a liquid no fog colour or sight of its own, the mod works them out from the liquid's colour; `fluids.txt` can set them (see [Liquids](#liquids)).

| Jar | Minecraft | Loader | Shader loader |
|---|---|---|---|
| `shaderscompanion-4.6.0-beta+mc1.20.1-forge.jar` | 1.20.1 | Forge 47 | Oculus 1.8.0, Embeddium 0.3.31 (exactly) |
| `shaderscompanion-4.1.0-beta+mc1.21.1-neoforge.jar`, `-fabric.jar` | 1.21, 1.21.1 (NeoForge: 1.21.1) | NeoForge 21.1; Fabric or Quilt with Fabric API | Iris 1.8.14-beta.1 or later, Sodium 0.8.13 or later |
| `shaderscompanion-4.1.0-beta+mc1.21.11-neoforge.jar`, `-fabric.jar` | 1.21.11 | NeoForge 21.11.42 or later; Fabric or Quilt with Fabric API | Iris 1.10.8 or later, Sodium 0.8.14 or later |
| `shaderscompanion-4.1.0-beta+mc26.1-neoforge.jar`, `-fabric.jar` | 26.1 to 26.1.2 | NeoForge; Fabric or Quilt with Fabric API | Iris 1.11.4 or later, Sodium 0.9.2 (Sodium 0.9.4 refuses Iris 1.11.4) |
| `shaderscompanion-4.1.0-beta+mc26.2-neoforge.jar`, `-fabric.jar` | 26.2 | NeoForge; Fabric or Quilt with Fabric API | Iris 1.11.4 or later, Sodium 0.9.2 (Sodium 0.9.4 refuses Iris 1.11.4) |
| `shaderscompanion-4.1.0-beta+mc26.3-neoforge.jar`, `-fabric.jar` | 26.3 | NeoForge; Fabric or Quilt with Fabric API | Iris 1.11.7 or a later 1.11, not 1.12; Sodium 0.9.3-beta.1 on NeoForge, 0.9.2 on Fabric (Sodium 0.9.4 refuses Iris 1.11.7) |

There is no Forge version past 1.20.1: no shader loader exists for Forge on 1.21.11 or 26.x. This source builds every version's jars (see [Building](#building)).

## Install

Put the jar for your version and loader in `mods`: on 1.20.1 next to Oculus and Embeddium, on the other versions next to Iris and Sodium (and Fabric API on Fabric). Start the game and choose "ABZA Shader.zip" under Options, Video Settings, Shader Packs. On a server the jar is optional: with it there, players who have the mod get the server's saved chunks for their far terrain (see [Servers](#servers)); a server without it works as before, and players without the mod can still join a server that has it. Downloads are on CurseForge; the public description and changelog are in [curseforge/](curseforge/).

## How it works

### Views

- Every frame, just before the world renders and outside Oculus's world pass, the mod redraws one or more faces of a cube around the camera (two of six by default, so the whole cube every third frame).
- It doesn't rebuild any geometry. It draws the chunk meshes Embeddium has already built and uploaded, straight from Embeddium's region buffers, with its own small GL program: solid and cut-out blocks, then translucent ones (water, glass) over them. It reads Oculus's extended terrain vertex layout, so it gets each block's `block.properties` id too. Sections in range that Embeddium hasn't built yet (behind the player) are queued for building.
- Entities and block entities are drawn through Minecraft's own entity and block-entity renderers into a buffer source that keeps each render type's texture and stores the vertices for the mod's entity program, so modded mobs draw like vanilla ones. Oculus only wraps its own buffer sources, so it leaves this one alone. Nearest first, within a small time budget per frame. They are collected after the world is drawn, so mods that animate mobs see the game's own draw first, and show a frame late in the views; your own player in the mirror view doesn't.
- Far terrain in the views: the mod's own [far terrain](#far-terrain), also while a Voxy mod draws the far terrain on screen (`farTerrainInViews`).
- The mirror view: a few rays from the camera each frame find the reflecting surfaces on screen (water, blocks drawn in the translucent layer such as stained and tinted glass, and the mirrors of [mirror blocks](#materials)). The rays stop at collision shapes, so grass and flowers don't hide the water behind them, and water past the chunk terrain's range (far water) counts while the rays find that water level nearer by. The flat surfaces covering the most screen become the mirror planes (as many as the pack asks for, up to four: a lake and a window beside it), and the same terrain, entities and far terrain are drawn once more for each from the camera mirrored in its plane, at the screen's resolution, with everything behind the plane cut away. Your own player is drawn into it too, so you can see yourself in water, glass and mirrors. A mirror on a block counts twice its area against windows and water, and its view keeps the full resolution. A pack reads a plane's view where a pixel lies on that plane: sharp reflections there, and the cube for everything else.
- Shadows for the mirror view: Oculus draws into a pack's shadow map only what can cast a shadow into your own view, so things behind you would have no shadows in reflections, and the shadows would come and go as you turn. While a mirror view is drawn, a small mixin into Oculus's shadow culling also keeps whatever can cast a shadow into the mirror view (`mirrorShadows` in the config).
- What lies behind water and glass: the mirror view is copied after its opaque surfaces and before water and glass are drawn over them (only while a pack reads the copy), so a pack can shade reflected water over the depth below it and let glass tint what is behind it.
- It writes surface data, not a finished picture: colour, normal, block and sky light, what the texel is (block id, the far terrain's too, or entity id), the block's own light, and distance. The shader pack lights it with its own lighting, so reflections match the rest of the image.

### Rain cover

Minecraft's `MOTION_BLOCKING` heightmap (where the game stops rain) for 512 x 512 blocks around the camera, read per chunk as chunks come into range and again in turn for placed and broken blocks, uploaded only where it changed. Glass lets full sky light through, so a pack can't tell from sky light alone that a glass roof keeps the rain off.

### The lattice

A copy of the blocks around the camera (a box 128 blocks tall and 64, 128 or 256 wide, `latticeSize`), each block's shape in quarter blocks, its light, glow and material class, kept on the GPU and updated only where blocks or light change, within a time budget per frame. From it the mod bakes an openness field (how closed in each half block is, once per change), which gives a pack ambient occlusion that doesn't change with the view, and a pack can trace reflection rays through it where neither the screen nor the cube can answer them.

### Light leaks

- Stairs and slabs (`lightLeakFix`, on): smooth lighting averages the light of the cells around each face, and a stair or slab stores the light that comes in through its open sides, so a wall of stairs with its flat back to a dark room lights the floor, ceiling and walls along it with the daylight outside (vanilla and Embeddium alike; shader packs show it far more). While a shader pack is in use, a small mixin into Embeddium's smooth lighting (`AoFaceData`) leaves out a cell's light when it is more than could have come through an open side (the light engine's own drop per step) and a block that closes sides by its shape is around, so such a cell counts like a solid block. Everywhere else the light is Embeddium's unchanged. The terrain is rebuilt when the setting or the shader pack changes. Embeddium counts a mod with mixins into it as tainting it unless the mod depends on exactly one Embeddium version, so this mod requires Embeddium 0.3.31 exactly.
- Closed doors: Minecraft's light engine lets light through doors and trapdoors, open or closed (they aren't full blocks), so a closed room is lit by the sky or a lamp outside its door. While the light leak fix is on and the shader pack's option `COMPANION_DOOR_LIGHT` is on ("Door Light Sealing" in ABZA Shader, off by default: the room's light changes at once when a door opens), the client works out the light near each closed door (vanilla's and modded doors and trapdoors, glass doors left out) as it would be with the door solid, the way the light engine itself takes light out when a block turns solid, and chunk meshes, mobs, block entities and the shader pack's eye brightness use it. A change of light or blocks has its chunk and the eight around it worked out again, once the light has settled. The server's light, and so mob spawning, is untouched.

### Materials

Blocks, items and entities without a resource pack's own PBR maps get a material class (glass, iron, polished stone ...) from the mod's tables and from their sound, tags and name, for a shader pack that reads `shaderscompanion:material_table`. Players and modpack makers can set any of them in `config/shaderscompanion/*.rules`, one rule per line, in the style of Scalpel's and Lathe's rules: `metal betterblockz:ironslate_*`, `none mdm:white_bathtub`, `glass #forge:glass`, `item metal tacz:modern_kinetic_gun`, `entity paint superbwarfare:*` (`*` never crosses the `:`; a `#` on its own starts a comment; later rules win; the folder gets a commented `example.rules` listing the classes). A rule that names nothing, though its mod is installed, is reported in the log. What the mod worked out by itself is listed in `inferred-materials.txt` in the same folder, as rules to copy. `config/shaderscompanion-materials.json` (class name -> targets, with `items` and `entities` objects) is still read, before the rules files. Rules take effect when the shader pack is next loaded. TaCZ's first-person guns are drawn with their item's id, which TaCZ's own renderer leaves out, so they take their class like any held item.

The class `mirror` (4.3.0) is for blocks with a mirror on them: `mirror somemod:wall_mirror` gives such a block the mirror view, as water and glass have it, if the shader pack shows it there (in ABZA Shader with "Planar Mirrors" and "Auto-PBR Material Engine" on). The mirror is found on the block's model: a flat face along the block's axes, at least a quarter of a block wide and high, on the side it faces. Where the texture has a LabPBR map (`_s.png`), only its smooth metal pixels (smoothness from 235, F0 from 230) are mirror and the frame stays as it is; without a map the whole block counts, so leave out blocks that are mostly something else. The block needs a collision shape. Modern Furniture Forked's tall mirror, bathroom mirror and foyer wall units are in the mod's table, and count while that mod gives its textures their maps (`shaderMaterials` in its config).

### Far terrain

- The far store (`farStore`, on) is the mod's own copy of the world, in nodes of 32 x 32 x 32 voxels at seven levels of detail (a block a voxel at level 0, 64 blocks at level 6), on disk in `shaderscompanion/lod/<world>/<dimension>/`. The main thread only copies the sections of chunks the client loads or changes, within `farStoreBudget` microseconds a frame; one low-priority worker thread stores them, hides voxels no open air can reach, spreads sky light the world left unspread (air at sky light 0 beside sunlit air, where a chunk was saved complete beside one not yet lit; only when a section is stored for the first time, a changed one keeps the light it has in the world) and builds the coarser levels. Dark air counts as a cave and is closed with stone, except under wide roofs (halls on pillars, broad decks: dark air one gets to from a place at least about 16 blocks wide under the open sky, going sideways and up through openings some 4 to 8 blocks wide, within 88 blocks) and within sky light's reach of those, of terrain the store doesn't have or of air lit more than dark air can sit beside (light the store couldn't repair, as the two sections were never in memory together). Far water's surface lies where the chunk terrain's does, 1/9 below the top of its block, at every level of detail (a coarser level's voxel holding the sea's top block puts the sea at its height).
- Saved chunks: in singleplayer the store also reads the world's saved chunks through the integrated server's own chunk storage (`farAutoImport`): those within `farRange` of you that are new or changed since it last read them, then each complete chunk the server saves there, so chunks a pre-generator such as Chunky makes appear without a visit. What is saved further away waits until you come near, so it doesn't fill the store; `/shaderscompanion lod import [radius]` reads a square by hand.
- Drawing: a mesher thread turns the nodes around the camera into quads, each node at the coarsest level whose voxels stay under `farPixelsPerVoxel` pixels on screen, and the mod draws them into the shader pack's far textures, jittered with the pack's TAA, with a far shadow map from the sun or the moon. Nothing is drawn for a pack that doesn't read them. Where `farGpuMb` isn't enough for all of it, the farthest land is left out. With `farTerrain = auto` it stays off the screen while a Voxy mod is loaded. `farHiddenBlocks` leaves blocks out (command blocks by default).
- Disk: `farStoreDiskMb` (4,096 MB) caps every far store together. Each time a store opens, the stores of the worlds and servers used longest ago are deleted until the rest fit (never the one in use, and none when that one takes the whole cap by itself), and so are the stores of singleplayer worlds no longer in `saves`. A store belongs to its world by an id kept in both (`data/shaderscompanion-far-store-id.txt` in the save), so a new world with a deleted world's name never opens the old far terrain. Each store is a cache: a singleplayer world's fills again from its save. A singleplayer world's folder is its save's name, with a hash added when the name had characters a folder name can't keep (a 3.x folder moves to that name the next time its world starts). A LAN game whose host doesn't have the mod has no world id, so its far terrain is kept in memory only, for that session. Any other server without the mod has its worlds told apart by the hash of their seed, which the game is sent on entering a world, so worlds behind one proxy address have stores of their own. A store made before 4.1.0, keyed by the address alone, goes to the first world you enter, and to none when you only passed through that one (a lobby) on the way to another; the worlds seen are listed in `shaderscompanion/lod/server-worlds.txt`, and a server that sends another hash every time is keyed by its address again after six of them.
- Faults: a file that can't be read counts as not stored until it can, and what can't be written stays in memory (64 MB at most, the finest level given up first) and is tried again after 10 seconds, then at growing intervals up to 5 minutes; a chat line says so once. `journal.bin` in each store names the coarser nodes whose rebuild was still waiting, so a crash leaves no holes, and the world's game time, so a restored backup has its saved chunks read again. Damaged nodes are rebuilt from their children, or have their chunks read again. `store.lock` keeps a second game started from the same folder off a store that is open; that one keeps its far terrain in memory. Reading saved chunks and taking a server's stops at the disk caps and below 2 GB of free space, which the chat says. An error while the far terrain is drawn takes only that part away (the far terrain, its shadow map, or its part in the views), and it is tried again by itself; `/shaderscompanion far on` tries at once.

### Liquids

`fluids`, on. `shaderscompanion:fluid_table` numbers every liquid, gives modded liquid blocks the pack doesn't list their own block ids (through the same hook as the materials), and holds each liquid's tint, opacity, fog colour and sight, glow, heat, viscosity, waves, look and drops, from the fluid type and its client extension (on Fabric from the fluid's attributes and render handler, and its fog colour and sight from its colour) and then `config/shaderscompanion/fluids.txt` (the mod adds a commented line with what it read for each liquid the file doesn't name yet; remove the `#` to change one). It also holds the liquid the camera is in or last left, and the drops on the screen: about 70 drops when you leave a liquid, each moved every frame by gravity along the screen, the air from turning and moving and the jolt of shaking, against its own hold on the glass, shrinking as it smears and dries and leaving trail parts that dry. The far terrain colours modded liquids from the same table and meshes the see-through ones as translucent. The mod only describes liquids to the pack; swimming and buoyancy are untouched.

### Hot air

4.2.0, on Minecraft 1.20.1. `heat`, on. The air around hot blocks is simulated on the GPU, a cell per block, 20 steps a second, only while the pack reads it and a hot block is near: it rises, spreads, gathers under ceilings, leans with the wind and cools in rain. The mod also says how hot the open ground and the Nether's air are; the shader pack makes the picture shimmer there.

- Hot blocks are lava and other liquids by their temperature, fire, campfires, magma, lit furnaces, and running machines of Mekanism, Cold Sweat, Ad Astra and Create (`heat/blocks.txt` in the jar). More can be named in `config/shaderscompanion/heat.txt`.
- `HeatMods` (`loader/forge`) asks Cold Sweat for the biome's temperature and the blocks its settings call hot, Ad Astra for the planet's temperature, and Mekanism which reactors and boilers run. Another mod needs a `HeatReader` (`client/material/HeatReader.java`) added at the client's start.
- The strength follows Minecraft's Distortion Effects setting.

### Lamps

4.6.0, on Minecraft 1.20.1. `lights`, on. Lights with shadows from walls and mobs, for a pack that draws them: beams, and lights that shine all round. They come from what players hold, from the shots of TaCZ's guns and from other mods; while none shines nothing is drawn.

- `config/shaderscompanion-lights.json` names the items, and the attachments in the laser slot of TaCZ's guns, that shine while held, and each light's angle, reach, colour and strength. The mod names none itself. It is read again when it is saved; `config/shaderscompanion/lights-defaults.json` explains the settings.
- Every shot of a TaCZ gun that shows a muzzle flash lights up what is around for 0.08 seconds; a silenced one doesn't. `taczMuzzleFlashes` in the same file gives a gun another light or none.
- Other players' lamps and shots are seen too. The server needs nothing.
- Up to four at once: your own first, then the strongest and nearest. A shot takes the place of the least of them, unless it is far away.
- `"taczMuzzleFlashes": { "*": "none" }` in the lights file turns the muzzle flashes off, with what their shadows cost.
- Other mods and KubeJS scripts hand over lights with [`ShadersCompanionLights`](API.md#lights-from-other-mods).
- `client/lamps` says which lamps shine and where (`HeldLamps`, `Flashes`; `HandPlace` and `Lenses` for the place), `client/view/LampView` draws their shadow maps, six faces for a lamp that shines all round. For a pack that reads `lamps_solid` (4.6.0) it draws a beam's plants last, over a copy of the map without them; `client/material/Foliage` finds the plants of any mod, and `LampPlants` tells the terrain shader their ids. For a pack that reads `lamps_through` (4.6.0) `client/view/SunBeams` draws the beams' maps in Oculus's own shadow step instead (`ShadowRendererMixin`), so they hold what the sun's shadow map does. `loader/forge`'s `TaczShots` hears the shots. Where a gun's lens and muzzle are comes from TaCZ's own draw of the gun (`TaczLenses`), a frame old; whose gun it is, from whom the game draws just then (`EntityRenderDispatcherMixin`).

### Fog and clouds

4.1.0. The mod says where fog and clouds are in the world; the shader pack shapes, lights and draws them.

- Fog (`fog`, on): a map of 8 km says where the land collects fog, which style of fog each biome has and where rain falls. Around the camera each block has the outside air, sky light and lamp light that reach it, so rooms and caves stay clear.
- The fog's flow: the air around the camera is simulated as a fluid on the GPU, 30 steps a second, only while the pack reads it. Wind drives it, walls and closed doors stop it, players, mobs and vehicles push it, explosions blow it apart, and the rotors of Superb Warfare's helicopters blow it down.
- What blows air is told by an `AirSources.Reader` (`client/world/AirSources.java`), asked for each entity in every step. `SuperbWarfareRotors` (`loader/forge`) is the one there is: `ForgeClient` adds it at the client's start. `FogMovers` hands the 8 strongest, and what moves, to `fog_flow.csh`, 16 in all.
- Clouds (`clouds`, on): a climate map made from the biomes, a wind that follows the world's time, the noise the shapes are made of, and the wakes of what flies through them.

Their settings per dimension and biome are under [Settings](#settings).

### Textures and GL state

- A pack binds the textures with `customTexture` lines in `shaders.properties`, as `shaderscompanion:<name>`. The mod hands them over as the shader loader builds the pack's pipeline (`CustomTextureMixin`, `PackTextures`), and is asked for them on every bind. It counts that and draws only what the active pack reads, so other packs cost nothing. Without the mod Minecraft's missing texture is bound, which the pack can detect and fall back from.
- The GL state the mod's drawing changes (framebuffers, viewport, scissor, program, texture unit 0, depth, culling, blending, colour mask, stencil) is read from GL before drawing and put back afterwards, in GL and in Minecraft's record of it (`GlStateManager`), so vanilla's, Oculus's and Embeddium's state caches stay correct. The vertex array and the array buffer are left unbound; clip distances are left to whoever enables them.

The format is in [API.md](API.md), with reference GLSL in [api/shaderscompanion.glsl](api/shaderscompanion.glsl) (0BSD, free to copy into any pack).

## Servers

With the jar in a server's `mods` folder (a dedicated server, or a singleplayer world opened to LAN), the server shares its world's saved chunks with the players who have the mod, for their far terrain. Nothing is sent from one player to another, and the server never generates a chunk for this.

- Whenever a player enters a level, the server says hello with its world's id (a random id kept in the save's `data` folder, so a reset map or several worlds behind one proxy get far stores of their own); a client that takes the far terrain replies with its radius and rate. The server then offers the saved chunk columns around the player, nearest first, with the time each was saved; the client asks only for those it doesn't already hold as saved then, and the server reads them through its own chunk storage on a low-priority thread and sends them within the client's window of unacknowledged bytes and both sides' rate limits. New and changed chunks are offered as the server saves them. A rejoin asks only for what changed.
- Sharing shows players the land and the buildings on it out to the radius, far past the view distance. On a server where players hide their bases from each other, turn it off (`enabled`) or leave the dimension out (`excludedDimensions`).
- Anti x-ray (`hideEnclosed`): before sending, what can't be seen from outside is replaced by the rock around it: every block enclosed on all six sides by full blocks, such as ores, and every room closed in by full blocks that lies inside one chunk. The server packs one chunk column at a time, so a room that crosses a chunk border is sent as it is (it may have its way out in the next chunk), and so are rooms with a door or a window, and ores on cave walls.
- What a client takes is checked before it is stored: every count, index and id against its own registries, and the inflated size bounded before inflating; a column that fails is dropped whole. A server's world id is hashed before it names a folder, and every folder is checked to lie inside the far store's folder before it is opened or deleted. One server's stores take at most `farServerDiskMb` (2,048 MB), and taking from a server pauses while the disk has less than 2 GB free.
- Server settings, in `config/shaderscompanion-common.toml`: `enabled` (any value but true is off), `radius` (64 chunks, at most 512), `kbpsPerPlayer` (512), `kbpsTotal` (4,096; 0 for no total limit), `updates`, `hideEnclosed`, `lan` (likewise), `excludedDimensions`, `cacheMb` (32). The file is read again when it changes, and every setting applies at once to the players online. `/farshare` (operators) lists the settings, the sharing thread and each player's session.
- Players: `farServerTerrain` (on) in the client config; `/shaderscompanion far server deny` turns one server down (kept in `shaderscompanion/lod/servers.txt`) and `allow` turns it back on. The first time a server shares, a chat line says so, with a click that turns it down.
- The channel is `shaderscompanion:far`, far protocol 1 (described in `FarNet`'s class comment). A client and a server with different protocols share nothing and can still join.

### Distant entities

4.2.0, Minecraft 1.20.1 only. With the mod on the server and on their own game, players see other players and vehicles far past the view distance, as far as their far terrain reaches. In singleplayer it shows the vehicles you left behind.

- They are drawn with their own models, skins and gear into the far terrain's picture, so hills hide them and the shader pack lights them with the land. The game's own entity takes over where the game shows it.
- The server decides which: `entities` in its settings takes ids (`minecraft:boat`), whole mods (`minecraft:*`), tags (`#minecraft:raiders`) and `@superbwarfare_vehicles` (Superb Warfare's vehicles and its addons'); an entry with `!` in front leaves out. By default players and Superb Warfare vehicles. What a chosen entity rides is shown with it.
- No chunk is loaded for it. Players, and what they ride, are where the server has them; a vehicle whose chunk is unloaded stays where it was last seen until the server stops.
- Turrets, wheels, rotors, walking, swimming and gliding move; shots, particles, sounds and shadows on the ground don't reach that far.
- How large something looks decides whether it is drawn: under a pixel it isn't. At 1080p and a field of view of 70 that is about 1,400 blocks for a player and 6,000 for a vehicle 8 blocks long; a spyglass or scope shows more.
- It tells a player's game where others are. Spectators and invisible players are never sent, and by default nobody whom no sky light reaches (`hideUnderground`). Where players hide from each other, turn it off (`enabled`) or leave the dimension out (`excludedDimensions`).
- Server settings, in the same file under `distantEntities`: `enabled`, `entities`, `range` (4,096 blocks, at most 8,192), `maxPerPlayer` (64), `kbpsPerPlayer` (64), `hideUnderground`, `excludedDimensions`. `/farshare` lists what each player is shown. In the client's settings: `distantEntities` (on).
- The channel is `shaderscompanion:entities`, distant entities protocol 1 (described in `DistantNet`'s class comment). Either side may lack it, or speak another protocol, and can still join.

## Bundled shader pack

The jar carries ABZA Shader (the version in `bundled/pack.properties` inside it) and installs it as `shaderpacks/ABZA Shader.zip` when the game launches, so a modpack only needs the mod. The name has no version, so the selected pack and its settings (`shaderpacks/ABZA Shader.zip.txt`) carry over to the next version.

- It writes the file only when it is missing, or when it is a copy of the mod's and the jar carries another version: the copy it wrote last (its SHA-256 is kept in `config/shaderscompanion/bundled-pack.properties`), or one any released version carried (`bundled/released-packs.txt` in the jar). A file you put there yourself is left alone (the log says so); delete it to get the mod's copy back. Nothing else in `shaderpacks` is touched, and the mod never changes which pack is selected.
- `installBundledPack = false` in `config/shaderscompanion-client.toml` turns it off; a modpack can ship that in `defaultconfigs/shaderscompanion-client.toml`.
- It runs as the game launches, from the mixin config plugin: Oculus reads its pack when the renderer starts, which is before mods are constructed and their configs loaded. The config file is read directly there.
- A modpack that wants ABZA Shader on by default ships `config/oculus.properties` with `shaderPack=ABZA Shader.zip` (and its own `shaderpacks/ABZA Shader.zip.txt` for settings), but not the zip itself. With [shader levels](#shader-levels) it ships neither.

ABZA Shader is GPL-3.0 (a fork of Sundial Lite by GeForceLegend). It ships unchanged as a separate file with its licence inside; its source is at https://github.com/RinkyDinkyNooble/abza-shader-pack. This mod's own code stays 0BSD.

## Shader levels

4.6.0, on Minecraft 1.20.1, for modpacks. With `config/shaderscompanion-levels.json` in the pack, the first start picks a shader pack and its settings by the graphics card, and the main menu shows the level in use with a small screen to change it. Without that file nothing happens. `levels = false` in `shaderscompanion-client.toml` turns it off too.

A level is a shader pack with one of its presets and single options, or no shaders. [`api/shaderscompanion-levels.json`](api/shaderscompanion-levels.json) is a complete file for ABZA Shader. The mod only reads the file, so an update of the modpack may replace it. The log lists every mistake in it, and with a mistake it isn't used.

| Key | Meaning |
|---|---|
| `mainMenuButton` | `false` leaves the button out |
| `unknownCard` | The level for a card nothing is known about. Without it: the lowest one with shaders |
| `cards` | Points for single cards, such as `{ "Radeon 780M": 30 }`. The name must match to its end: "RTX 3060" isn't the RTX 3060 Ti |
| `levels` | Up to 10 levels, shown in this order, each with the keys below |
| `id` | Small letters, digits, `_` and `-`. The mod remembers the level by it, so don't change it later |
| `name` | A text, or texts by language: `{ "en_us": "High", "de_de": "Hoch" }` |
| `minScore` | The lowest score at which the first start picks it |
| `automatic` | `false`: only the player can pick it |
| `shaders`, `pack`, `profile`, `options` | `"shaders": false`, or the pack's file name in `shaderpacks`, its preset (read each time, so it follows the pack's updates) and single options on top |
| `minVramMb`, `needsGl43` | What the card must have |

**The score** is an estimate from the card's specifications: shader cores x clock, 100 for a GeForce RTX 5050 (2,560 cores, 2,572 MHz) at 1920 x 1080. Less than 4 GB of memory lowers it, and so does built-in graphics, which counts as 2 GB. Maker and generation don't count, so of two cards with the same score one can be faster. The numbers come from `levels/cards.txt` in the jar, one line a card. For a card that isn't in it, the driver's number of cores (NVIDIA) or its memory is used. The size Minecraft renders at divides the score by 0.2 + 0.8 x pixels / (1920 x 1080), a guess. The monitor's size counts until the window has another size than it opened with, because that one is the launcher's (CurseForge can open it at 1024 x 768). The log and the screen show the score.

**Whose choice wins:**

- The score chooses only at the very first start. If `options.txt`, `config/oculus.properties`, `config/iris.properties` or a `.txt` in `shaderpacks` is there already, the player has settings: nothing changes and a level is only recommended. An `oculus.properties` that Oculus has just made itself, without a pack or another choice in it, doesn't count. So a modpack must not ship those files, nor the folder `config/shaderscompanion/levels`.
- A level the player picks stays. "My settings" brings back the player's own, as they were before a level took their place, however many switches ago. Options of a pack that no level uses are left as they are. Before each switch the settings are copied too, also those of a level the player has changed; the last 20 copies are in `config/shaderscompanion/levels/copies`, for bringing something back by hand.
- When an update changes a level, one the mod picked follows, unless the player has changed it or has set an option that is new in it. Otherwise the screen offers the new settings.
- When an update takes a level away, its settings stay as they are. The button then says "Other settings".
- A new graphics card or another resolution only changes the recommendation. If the game ends at the main menu or soon after, in the first start with a level, the lowest level is set.
- With Sodium Config Presets or Distant Horizons installed, the first start picks nothing.
- Levels of one pack should all name the same options: one that a level doesn't name keeps the value of the level before.

## Requirements

On 1.20.1: Minecraft 1.20.1, Forge 47, Oculus 1.8.0, Embeddium 0.3.31 (exactly). A server needs Forge 47 only. Built and tested against exactly those versions (the ABZA modpack's); it reads Embeddium's and Oculus's internals, so other versions may need changes. It does nothing while no shader pack is active, or while the active pack doesn't read the cube.

The other versions need what the table under Versions lists (Java 21 on 1.21.x, Java 25 on 26.x). `versions/<line>/gradle.properties` has the exact versions each is built with.

Not compatible with Distant Horizons from 4.0.0: the mod's own far terrain replaces it, and the mod doesn't check for it, so with both installed both draw far terrain.

## Commands

Client commands, all under `/shaderscompanion`:

| Command | What it does |
|---|---|
| `status` | What each feature does now, a line each, with the cost per frame. The last line, "Patches:", says how many of the mod's mixins have applied, and names those that haven't (their class isn't loaded yet, or an update of the target moved it) or that found no target. The log has a "Patched X: n of m changes applied" line per patched class |
| `debug` | Shows the six faces in the top-left corner, lit with a rough preview, the mirror view next to them while there is one, and the lines of `status` |
| `dump` | Saves the faces to `screenshots/shaderscompanion-<time>-preview.png`, `-albedo.png` and `-distance.png`, and the mirror view to `-mirror.png` |
| `off`, `on` | Stops all of the mod's drawing at once, without a restart or a shader reload (reflections fall back to the pack's own), and starts it again, with it anything that stopped after an error. Both set `enabled` in the config |
| `fog status`, `clouds status` | What the fog and the clouds have where you stand: whether rain or snow falls there, how much outside air gets in, how the air moves (4.1.0, as the next four) |
| `lights status`, `lights reload` | The lamps that shine now and what is wrong with the lights file; reads it again (4.6.0) |
| `heat status`, `heat reload` | How hot the place and the air where you stand are; reads `heat.txt` again (4.2.0) |
| `fog reload`, `clouds reload` | Reads the settings file again |
| `fog dump`, `clouds dump` | Saves their maps as pictures (the clouds' noise and wakes too) |
| `fog flow` | Shows the air's movement around you in the top right corner, until you type it again |
| `fog rotors` | Turns the wind of helicopters' rotors off and on, to compare |
| `far on`, `far off` | The far store and its drawing together |
| `far mode auto\|companion\|off` | Whose far terrain is drawn (`farTerrain`) |
| `far server`, `far server allow\|deny` | What the server shares, and whether you take it |
| `far show`, `far show alone`, `far hide` | Draws the far terrain in a debug view where the screen shows sky, for when the shader pack doesn't draw it itself (`farTerrainDebug`; `far on` leaves it as it is, `far off` turns it off). With no shader pack the game's fog then starts at a quarter of the far range and ends at it, so the chunk terrain and the far terrain meet without a seam |
| `far reset`, `far reset confirm` | Says what it would delete, the far store of the world and dimension you are in; within 30 seconds `confirm` deletes it (renamed aside first, as every delete of the store) and starts an empty one. That refills in singleplayer from the saved chunks (`farAutoImport`), on a server from what it shares and what you load |
| `far stats`, `far meshmap <level> [radius]`, `far mesh on\|off` | Numbers and a map of the far meshes; stops and starts the meshing |
| `lod import [radius]`, `lod import stop` | Singleplayer: reads the world's saved chunks around you into the far store (256 chunks each way without a radius) |
| `lod stats`, `lod map <level> [radius]` | Numbers and a picture of the far store |

A part of the mod that fails says so in the chat once, the shader pack does without it, and it is tried again a few times by itself.

On a server, `/farshare` (operators) lists the sharing settings, the thread and each player's session.

## Settings

The files are in `config/` and are read again whenever they change.

- `shaderscompanion-client.toml`: the client's settings, below. What each does is written in the file.
- `shaderscompanion-common.toml`: the server's far terrain sharing and distant entities, see [Servers](#servers).
- `shaderscompanion-fog.json` and `shaderscompanion-clouds.json` (4.1.0): the fog's and the clouds' settings per dimension and biome. Each holds only what you change; everything else follows the mod's own settings, so they can improve with an update. `shaderscompanion/fog-defaults.json` and `clouds-defaults.json` list those with what they do. Saving a file doesn't start the fog or the sky over, and the chat says what is wrong in it and at which line.
- `shaderscompanion-levels.json`: a modpack's [shader levels](#shader-levels), read when the game starts. The mod doesn't write it.
- `shaderscompanion/*.rules`: material classes, see [Materials](#materials). `shaderscompanion/fluids.txt`: liquids, see [Liquids](#liquids).

A TOML file with a mistake in it is left alone and changes nothing: the settings read before stay (at the start the defaults, and a server shares no far terrain) until it is mended, and the chat or the server's console names the line and column (4.1.0).

| Topic | Settings in `shaderscompanion-client.toml` (default) |
|---|---|
| All drawing | `enabled` (on) |
| The cube | `faceSize` (pixels per face, 512), `facesPerFrame` (2), `maxDistance` (blocks; 0 = render distance) |
| What is drawn into the views | `entities` (on), `entityDistance` (48), `maxEntities` (48), `entityLod` (on: far mobs and block entities redrawn every 2nd to 4th frame, moved with them in between), `blockEntities` (on), `blockEntityDistance` (24), `maxBlockEntities` (32; of both, those in a lamp's beam come on top, up to twice that number in the beam), `farTerrainInViews` (on), `emissiveTextures` (on; 1.20.1, with Flerovium and Entity Texture Features: the glowing parts a resource pack gives mobs) |
| The mirror view | `mirror` (on), `mirrorScale` (percent of the screen's resolution, 100), `mirrorShadows` (on), `mirrorLod` (on: lower resolution for water or glass that covers little of the screen) |
| The lattice and light | `lattice` (on), `latticeSize` (64, 128 or 256 blocks; 128), `latticeBudget` (microseconds a frame, 1000), `lightLeakFix` (on) |
| Materials, liquids, fog, hot air, clouds | `materials`, `fluids`, `fog`, `heat`, `clouds` (all on) |
| Lamps | `lights` (on), `lightsBlockEntityDistance` (blocks, 64: how far from you chests, signs, machines and other block entities cast shadows in a lamp's light; Minecraft draws most of them to 64). `entities` and `blockEntities` turn the shadows of each off with the rest |
| Far terrain: what is drawn | `farTerrain` (`auto`), `farRange` (1,024 blocks), `farPixelsPerVoxel` (2), `farEdgeFade` (on), `farShadowSize` (2,048), `farHiddenBlocks` (command, structure and jigsaw blocks), `farTerrainDebug` (off) |
| Far terrain: the store | `farStore` (on), `farAutoImport` (on), `farStoreBudget` (microseconds a frame, 150), `farStoreCacheMb` (64), `farStoreDiskMb` (4,096), `farGpuMb` (256) |
| Far terrain from servers | `farServerTerrain` (on), `farServerDiskMb` (2,048), `farServerKbps` (1,024) |
| The bundled pack, shader levels | `installBundledPack`, `levels` (both on; read when the game starts) |

The mod draws a view only while the active shader pack reads it. In ABZA Shader, turning off "Surround Reflections" and "Planar Mirrors" (or reflections altogether, as the Low and Medium presets do) stops the cube and the mirror view.

## Building

One Gradle build (9.5.1, through the wrapper) makes every jar: Minecraft 1.20.1 on Forge, and 1.21.1, 1.21.11, 26.1, 26.2 and 26.3 on NeoForge and Fabric. The code every line shares is in `common/src/main` (the dev checks in `common/src/verify`), what only some lines compile in shim folders beside it (`common/src/mc1_21_1up` and so on), each loader's own code in `loader/<loader>/src` with the same folders, each line's loader project in `versions/<line>/<loader>`, and each line's versions in `versions/<line>/gradle.properties`; `settings.gradle` lists the lines, their shim folders and how the folders are named.

1. JDKs: 17 for 1.20.1, 21 for 1.21.x, 25 for 26.x. The environment variables `JDK17`, `JDK21` and `JDK25` name their folders (only those of the lines you build); Gradle never looks for or downloads others. Gradle itself runs on Java 21 or newer (`JAVA_HOME`), which Fabric's Loom needs.
2. The bundled shader pack: `../abza-shader/dist/ABZA Shader v<bundled_pack_version>-companion.zip` (`bundled_pack_version` and `bundled_pack_dir` in `gradle.properties`). Without it everything compiles and the unit tests run; only a finished jar needs it. Take it out of a released jar of this mod: save the jar's `bundled/abza-shader.zip` under that name and build with `-Pbundled_pack_version=<the version in its bundled/pack.properties>`. (ABZA Shader's developer builds it with `python tools/build.py <version>`.)
3. `gradlew build -Pmc=1.20.1` (or `-Pmc=26.3`, and so on; several with commas, `-Ploader=fabric` for one loader). A jar is `versions/<line>/<loader>/build/libs/shaderscompanion-<version>+mc<line>-<loader>.jar`, and a copy goes to `releases/` (gitignored) once the build's jar check has passed. A plain `gradlew build` builds every line. What a line compiles against (Oculus, Embeddium and TaCZ, or Iris, Sodium and Fabric API) comes from the Modrinth maven and the loaders' own mavens.

[PORTING.md](PORTING.md) says where code goes, how a fix reaches every Minecraft version and how to add one. In `tools/`: `copies.py` lists the classes that exist once per Minecraft version and what each copy still lacks; `gradlew-locked.sh` lets builds in several worktrees wait for each other; `jarcmp.py` shows what a change did to a jar; `libs.py` lists and fetches the mods a 1.20.1 dev run can load, and `devmod.py` turns such a mod's jar into one a dev run can read.

### Unit tests

`gradlew :mc1_20_1:forge:test` (on the other versions the Fabric project's `test`) runs the JUnit 5 tests in `common/src/test` (those only some versions can compile go in `common/src/test_<lines>`, named like the shim folders); a build of that project runs them too. No game runs: Minecraft's classes are on the classpath and its registries hold vanilla's content (`TestGame`), nothing more. A test class sits in the package of the class it tests.

### Dev check

`gradlew :mc1_20_1:forge:runClient -PdevWorld=<a folder in saves> -PdevViews=<file>` starts a dev client, loads that world and films the places and movements the file lists (flights, turns, what is left on the ticks after them, pack options per view), then quits: its shots are in the run folder's `screenshots/`, GL errors are counted in the log. The file's format is at the top of `common/src/verify/java/com/rinkynooble/shaderscompanion/verify/DevRun.java`. `-PdevSize=1920x1009` sets the window's size, `-PdevFov` the field of view, `-PdevTag` the name in the shots' file names, `-PdevProfile` (1.20.1) logs the passes' times. The flags that load other mods (`-PdevTacz`, `-PdevSbw` and so on) are explained in `versions/1.20.1/forge/build.gradle`. It needs a shader pack in the run folder's `shaderpacks/`, chosen in `config/oculus.properties` (`iris.properties`). The run folder is `run/` on 1.20.1 and `versions/<line>/<loader>/run/` elsewhere, where NeoForge's task is `runClient` too (`:mc26_3:neoforge:runClient`) and Fabric's `runProdClient`. Nothing in the `verify` folders ships.

`gradlew :mc1_20_1:forge:farScene` checks what the far terrain does on the graphics card without the game, in half a minute: a small land drawn in a hidden window, compared with a reference and drawn again in ways that mustn't change it (another mod's GL state, another world, a full geometry buffer, no draw count from the GPU). The pictures are in `versions/1.20.1/forge/build/far-scene`. After a change that is meant to change them, look at them and make the reference anew with `-Pscene=save`; for one that isn't, `-Pscene=<a folder>` before and after compares byte for byte.

## Not yet

Particles in reflections; textured far terrain; a mirror in a mirror.

## License

0BSD (see [LICENSE](LICENSE)). Oculus, Embeddium, Iris and Sodium aren't included; this mod only calls them.
