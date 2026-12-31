# One source for every Minecraft version

Shaders Companion is built for Minecraft 1.20.1 (Forge) and 1.21.1, 1.21.11, 26.1, 26.2 and 26.3 (NeoForge and Fabric) from this tree. A version is called a *line* here. 1.20.1 is the main line: new work and fixes are made there first. This file says [where code goes](#where-code-goes), [which package holds what](#the-clients-packages), [how a fix reaches the other lines](#how-a-fix-travels), [how to add one](#adding-a-minecraft-version), [what the other lines lack](#what-the-lines-lack) and [what to check before a release](#checks-before-a-release).

## Where code goes

| Folder | Compiled by |
|---|---|
| `common/src/main` | every line, unchanged |
| `common/src/mc<lines>` (a *shim* folder: `mc1_21_1`, `mc1_21_11up`, `mc1_20_1_to_1_21_1`) | the lines in its name |
| `loader/<loader>/src/main`, `loader/<loader>/src/mc<lines>` | that loader's projects, likewise |
| the same with `verify`, `verify_mc<lines>` | the dev check, never shipped |
| the same with `test`, `test_mc<lines>` | unit tests |

The comment in `settings.gradle` explains the shim names; `gradlew shims -Pmc=none` prints which folders each line compiles.

Take the first of these that works:

1. **`common/src/main`.** Nearly everything. It must compile with Java 17 (no pattern `switch`, no `List.getFirst`).
2. **A seam.** The code is the same but for a few calls whose name or shape changed: put those calls behind a method of a seam class and keep the code in `main`. A seam is a small class that has a variant per group of lines and does nothing but ask Minecraft, the loader or the shader loader.
3. **A shim of its own.** Only where a version truly works another way (entity rendering from 1.21.11 on, say). Split the class first, so that what is the same stays in `main`.

### The seams

| Class | Asks about |
|---|---|
| `compat/LevelCalls` | ids, tags, registries, biomes, heights, chunks, block states; also on a dedicated server |
| `compat/ServerCalls` | players, the host, who may use a command, a player's view |
| `compat/ChunkCoords`, `compat/Nbt`, `compat/ChunkFormat` | chunk positions, saved data, how a chunk is stored |
| `client/game/ClientCalls` | the camera, the clock, the chat, pictures, the screen |
| `client/game/Frame` | this frame's projection, fog colour, sun and daylight |
| `client/game/BlockModels`, `client/game/LightCalls`, `client/far/TintProviders` | a block's quads, light and tint |
| `client/material/ItemCalls`, `client/view/EntitySink`, `client/view/CaptureBufferSource`, `client/view/EntityDraw` | what an item is made of; the vertices of mobs, and drawing them |
| `client/gl/GlCalls`, `client/view/GameTexture`, `client/view/RenderTypeTextures`, `client/hud/HudCanvas` | GL state, the game's textures, what a render type draws with, the HUD |
| `client/far/ShaderLoader` | Oculus or Iris |
| `client/view/SodiumTerrain`, `client/view/SodiumAccess` | Embeddium's or Sodium's chunk meshes |
| `client/view/TerrainGl` (from 1.21.1), `client/hud/OverlayTexture` (from 1.21.11), `client/game/Mc` (from 26.1) | on newer lines only: Sodium's terrain as GL sees it; a texture the GUI can draw; what Minecraft renamed or moved |
| `platform/Platform`, `platform/ClientPlatform`, `platform/Network`, `platform/Liquid` | the mod loader: an interface in `common`, its implementation in `loader/<loader>` |

Rules that keep them small:

- A method is named for what the caller wants (`lowestSection`), not for Minecraft's method, and takes and returns plain values where it can. Ids are texts such as `"minecraft:desert"`.
- No version checks in code. A line's difference is which variant it compiles.
- A class whose name changed (`ResourceLocation`, since 1.21.11 `Identifier`) isn't named in shared code: pass the value on (`LevelCalls.location("a:b")`) or use its text.
- A new method goes into every variant. If the lines agree, it doesn't belong in a seam.
- Nothing in `compat`, `far`, `server` or `platform/Platform` may touch a client class: a dedicated server loads them (`PackagesTest`).

A texture the mod gives a pack goes to Oculus or Iris through `client/pack/IrisTexture`, with a `TextureAccess` of its own: since Iris 1.10 `TextureWrapper` binds every texture with one filter, whatever the texture's own.

### The client's packages

`client` starts and runs the features (`ClientInit`, `FrameHook`, `ClientCommands`, `PackTextures`). Each feature has a package of its own with as few public classes as others need. A package uses only those before it in this table; `PackagesTest` holds that order.

| Package | What it holds |
|---|---|
| `client/game`, `client/gl` | what the client asks Minecraft itself; OpenGL: state, programs, textures, uploads |
| `client/settings`, `client/pack` | the settings files; the shader pack in use: what it reads, its options, the guard every feature runs under (`Feature`, `Retry`) |
| `client/hud` | drawing over the HUD, for the debug views |
| `client/liquid` | the fluid table, drops on the lens |
| `client/far` | the far terrain: store, meshes, drawing, shadow map (shared with the server: `far`, `far/net`, `server`) |
| `client/world` | what follows the camera for more than one feature: windows, the clock, the rain cover, what moves (`Movers`) and what blows air (`AirSources`) |
| `client/light` | light leaks through stairs, slabs and closed doors |
| `client/material` | material classes and the ids they reach a pack by; where blocks have mirrors on them (`MirrorSurfaces`); how hot blocks are (`BlockHeat`) and what other mods say of heat (`HeatReader`) |
| `client/lattice` | the blocks around the camera, their fine shapes, the openness field |
| `client/fog`, `client/heat`, `client/cloud` | where fog, hot air and clouds are, and how the air moves |
| `client/view` | the cube and the mirror views, with the entities in them |
| `client/levels` | a modpack's shader levels: the levels file, the graphics card's score, what happens at a start, switching |

Something two features need goes into the earlier of them or into a package before both; a feature that wants to know of another's changes registers with it (`Lattice.follow`).

## How a fix travels

- **In `common/src/main` (or a loader's `main`):** done everywhere. Compile one other line, to see that the fix uses nothing that only 1.20.1 has.
- **In a class with copies:** fix the main copy (the oldest line's), then the others, or leave them for later: `tools/copies.py` remembers.

```
python tools/copies.py                  every copy: how far it differs, how many commits it is behind
python tools/copies.py show EntityDraw  the commits its copies lack, and the command that shows them
python tools/copies.py level EntityDraw those copies have everything now
python tools/copies.py check            copies that are equal, or that the list doesn't know
```

`tools/copies.txt` holds, for each copy, the commit up to which it has its main copy's changes. Commit it with the copies. A later commit that changed the main copy and a copy together isn't counted as missing, but `show` names it. A commit that doesn't concern a line (a call only 1.20.1 makes) counts as carried over too: look at it, then set the level.

Before carrying the third fix into the same class, ask whether its differences fit behind a seam. Compare the copies: if they differ in calls, move the main copy to `common/src/main`, delete the others, and compile every line.

When `copies.py check` says two copies are equal, move the file to the folder that names both groups of lines, or to `main`.

## Adding a Minecraft version

1. `settings.gradle`: the line at the end of `mcLines` with its loaders and Java. The `...up` folders serve it from then on.
2. `versions/<version>/gradle.properties`, copied from the newest line's: versions of Minecraft, NeoForge, Fabric API, Iris and Sodium, and the ranges the jar accepts. `versions/<version>/<loader>/build.gradle` likewise.
3. A JDK for it, if it needs a newer one: `JDK<version>` in the environment, and its name in `gradle.properties`.
4. `gradlew :mc<version>:neoforge:compileJava`. Each error is a call that changed. If a seam has that call, give the seam a variant for the new line: move its newest file from the `...up` folder into one that ends at the line before (`mc26_1up` becomes `mc26_1_to_26_3`), and put the new variant into `mc<new>up`. If no seam has it, see "Where code goes".
5. `compileVerifyJava`, then the same for the Fabric project, and its `test`. The tests show what no compiler does: what a call answers now (26.1 tints water another way), and which of the tests' own data has another form (26.3 saves block states anew).
6. Mixins name Minecraft's methods in texts that no compiler checks. Look up every target in `shaderscompanion.mixins.json` and the loader's own mixin file. In the game, `/shaderscompanion status` ends with a "Patches:" line that names the ones that found nothing.
7. The dev check (README, "Dev check") films a world on the new line. The world must already be in that line's format where the game asks before it converts one (26.1 does). Check at least: the cube and a mirror, far terrain after joining and after a dimension change, `/shaderscompanion status`, and a server with one client.
8. `README.md`: the table under "Versions".

A line that is dropped goes the other way: its entry, its `versions/` folder, its shim folders, and then `copies.py check`.

## What the lines lack

The far terrain, its store, its sharing between server and players, the views, the lattice, the fog, the clouds, the liquids and the materials are shared code; `FrameHook`, `ClientInit` and `FarShare` call them on every line. `python tools/copies.py lacks` lists the files of 1.20.1 that another line has nothing for; the accessor mixins among them are ways to reach what newer lines reach otherwise. What is left to bring over:

| What | Where it is on 1.20.1 | What it takes |
|---|---|---|
| Distant entities (4.2.0) | The server's side: `server/DistantShare`, `DistantSource`, `mixin/SynchedEntityDataAccessor`. The client's: `client/world/StandIns`, `mixin/EntityRidingAccessor`, `LivingEntityPoseAccessor`. `loader/forge`'s `DistantChannel` and `SuperbWarfareParts`, and their events in `ShadersCompanionForge` and `ForgeClient`. The rest is shared: `far/entity`, `server/DistantTurns`, `client/view/DistantView` and `DistantPass`, `client/world/Distant`, `Playback` and `ServerClock` | A variant of those classes: entity types are made another way since 1.21.2, item stacks and synced data are written with the registries at hand since 1.20.5, and mobs are drawn from render states since 1.21.2. A channel per loader. Until then `Distant.stands` is empty there, and nothing is drawn |
| No name tags from the views where a mod sends them elsewhere than it is told (Realistic Nametag) | `mixin/EntityRendererMixin` | On 1.21.1 `EntityRenderer.render` draws leads as well, so only its name tag may be skipped. From 1.21.11 on `EntityDraw` takes the tag out of the render state |
| Glowing parts of mobs under Flerovium | `EmissiveParts`, `mixin/FleroviumEntityMixin` | Nothing, unless Flerovium comes to that version |
| The wind of helicopters' rotors in the fog | `loader/forge`'s `SuperbWarfareRotors`, an `AirSources.Reader` that `ForgeClient` adds | Nothing, unless Superb Warfare comes to that version |
| Heat from Cold Sweat, Ad Astra and Mekanism in the hot air (`heat_*`; the hot air itself is shared code) | `loader/forge`'s `HeatMods`, a `HeatReader` for each mod, which `ForgeClient` adds | The same class in the other loader's code, after a look at what those mods' versions there are called and tell a client; the list of machines (`heat/blocks.txt`) already counts everywhere |
| TaCZ's guns | `mixin/TaczArmMixin`, `TaczFirstPersonMixin`, `TaczGunVboMixin`, `TaczShellMixin` (`TaczMuzzleFlashMixin` and `TaczGunModelMixin` are for TaCZ 1.1 only) | Versions of the mixins in the loader's folder. NeoForge has the first three for 1.21.1 and the first two for 1.21.11; without `TaczShellMixin`, casings fly from the wrong place while the mirror view shows the player. Its `TaczGunVboMixin` lacks what 1.20.1's does for the player's own gun in the shadow map; `copies.py` doesn't compare the two, as they are in different packages |
| Lamps on TaCZ's guns and their muzzle flashes (`lamps_*`; the lamps themselves, those of items and of other mods are shared code) | `client/lamps/TaczGuns` and the loader's `TaczShots`, which `ForgeClient` adds, `client/view/TaczLenses`, `mixin/TaczLensMixin`, `TaczLens12Mixin` and the muzzle in `TaczGunModelMixin` | The same for the TaCZ of that version, and from 1.21.11 on `Lenses.drawing` from where that version draws an entity, which says whose gun it is. Until then a gun has no lamp and its shots light nothing there. On 1.20.1 too, TaCZ 1.2 tells only of lenses in first person: its muzzle (`BedrockGunModel.render` with colours and buffers) and its third person (`renderLaserBeamUnaccelerated`, `captureThirdPersonMuzzle`) have no mixin yet. The maps without plants (`lamps_solid`, 4.6.0) are drawn on every line (`LampPlants`, `lamp_plants.glsl`, and `drawShadow` in both `SodiumTerrain`s), and which blocks are plants is shared too (`Foliage`): a new line needs `BlockModels.cutOut`, which says whether a model is drawn cut out. Nothing of the lamps has been seen on any line but 1.20.1 |
| Flashlights' beams in the shadow step (`lamps_through`, 4.6.0; `LampView` is shared and draws the beams itself where nothing calls `sunStep`) | `client/view/SunBeams`, `mixin/ShadowRendererMixin` | The same over that version's `ShadowRenderer`: its step before `createShadowFrustum`, with a frustum from the lamp's place. What takes the picture apart afterwards, the plants' quarter too, is shared (`LampView.keep`) |
| Shader levels (the levels file, the score, every decision and the texts are shared code; nothing calls them there) | `client/levels`' `OculusLoader`, `HardwareReader`, `LevelsMenu` and `LevelsScreen`, `mixin/LevelsStartMixin`, and three events in `ForgeClient` (a screen is set up, the game closes, the client's tick) | Iris has the methods `OculusLoader` calls and lists; look up where its start reads the pack and compiles it. The window, the button and the screen in that version's words, and the same three events in each loader's client class (Fabric API's `ScreenEvents` and `ClientLifecycleEvents`). `LevelsLaunch` looks for the file on every line already |
| Iris 1.12 on 26.3 | `client/pack/IrisTexture` hands every texture to the shader loader as a GL name, some of them 3D | Iris 1.12 binds a pack's textures as the game's own texture objects (`TextureAccess.getTextureView()` and a sampler), and stops at the first frame with a GL name. The 26.3 jars accept Iris below 1.12 until the mod's textures can be handed over as `GpuTextureView`s |

A line has a feature only once somebody has seen it there. With 4.1.0-beta every line and loader was filmed with ABZA Shader 4.1.0-beta: the cube and the mirror view, far terrain (also in reflections), fog, clouds, water and lava with drops on the screen, rain and a closed room were seen as on 1.20.1. Not seen on any line but 1.20.1: a modded liquid, TaCZ, Quilt, and far terrain shared by a dedicated server. On Fabric a liquid has no fog colour or sight of its own, so `FabricLiquid` leaves them to the fluid table, which works them out from the liquid's colour.

## Checks before a release

- `gradlew build -Pmc=<version>` for every line that changed: unit tests, the dev check's compile and the jar check.
- `python tools/jarcmp.py old.jar new.jar`: after a change that should do nothing, the classes that aren't the same.
- `python tools/copies.py`: what is behind goes into the changelog or gets carried over.
