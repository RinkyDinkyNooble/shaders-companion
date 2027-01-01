# Changelog

## 4.6.0-beta (2027-01-01)

For Minecraft 1.20.1 (Forge) only; the other versions stay at 4.1.0-beta for now. Your settings carry over. There was no 4.4.0 or 4.5.0.

- **Shadow-Casting Flashlights**: flashlights and gun lights shine a real beam, with shadows from blocks, mobs and plants, on water and metal and in reflections. Other players' lights too. The mod names no items itself: config/shaderscompanion-lights.json says which items, and which laser attachments of TaCZ's guns, shine while you hold them, and how wide, far and bright. config/shaderscompanion/lights-defaults.json shows how to write it.
- **Sun-Style Flashlights**: in the High, Ultra and Max presets the beams are lit like sunlight, with soft shadows, coloured light through stained glass, and light in fog, rain and snow. It costs some FPS while a light shines. **If you play on Low or Medium, choose your preset once more after the update**, or it stays on there too.
- **Muzzle Flash Lighting**: every shot of a TaCZ gun that shows a flash lights up what is around it for a moment, with shadows. Silenced shots don't. It needs no setup.
- **Shader levels for modpacks**: a modpack can ship a list of shader settings, and a new player's first start picks one by their graphics card and screen. Players who already have settings keep them. Nothing happens without that list. The README on GitHub says how.
- Other mods and KubeJS scripts can add lights of their own; API.md on GitHub says how.
- Comes with ABZA Shader 4.6.0-beta, whose new anti-aliasing is calmer on thin lights and far reflections.

Fixed:
- Name tags no longer show in mirrors and reflections.

Known in this beta:
- In your own hand the light shines along your line of sight, so a shadow stands right behind what casts it and can look like a dark copy of it, most of all in grass.
- Muzzle flashes don't show in fog, and neither do beams with Sun-Style Flashlights off.
- In the first moment of a shot, mobs may cast no shadow.

Tell us what you think of the flashlights' shadows in grass. Ground-Cast Plant Shadows, an option in the shader's Shaders Companion menu that is off by default, keeps the shadows of plants off the plants behind them. Does it look better to you on or off?

## 4.3.0-beta (2026-12-28)

For Minecraft 1.20.1 (Forge) only; the other versions stay at 4.1.0-beta for now. Your settings carry over.

- **Real-Time Mirrors on furniture**: the mirrors of Modern Furniture Forked show you and the room as sharply as water and glass do. In ABZA Shader, Planar Mirrors and the Auto-PBR Material Engine both have to be on, as they are in the Max preset. To add another mod's mirror, write a line such as mirror somemod:wall_mirror in a .rules file in config/shaderscompanion.
- Comes with ABZA Shader 4.3.0-beta.

Fixed:
- Buildings made of blocks that are drawn bright in the dark are no longer black from far away.
- Halls on pillars, wide bridges and other wide roofs are open from far away, with no grey wall under them.
- Land you build a roof over gets dark under it in the far terrain too.
- Thin bright lines at the edges of block faces are gone.

Known in this beta:
- With "Mirror planes" at 1, a much larger window or lake takes the mirror's place, and the mirror shows its old reflection. A mirror seen in another mirror is a plain plate.
- Land that was built over before this update can stay too bright under its roof from far away. To have it stored anew, close the game and delete that world's folder in shaderscompanion/lod. The far terrain you have explored there then fills again as you play.
- From far away, a large hall is closed for a few seconds when it is first stored, and low openings that lead deep inside stay closed.
- Magma and some other glowing blocks are darker from far away than close by.
- Glossy reflections still leave a faint trail while you walk, and reflections on far water can flicker.

## 4.2.0-beta (2026-12-25)

For Minecraft 1.20.1 (Forge) only; the other versions stay at 4.1.0-beta for now. Your settings carry over.

- **Long-Range Entity LODs**: players, what they ride and Superb Warfare vehicles stay in sight far past the render distance, as far as your far terrain reaches. They keep their real models, skins and gear, turrets and wheels move, and hills hide them. In singleplayer you see the vehicles you left behind.
- On a server, the mod has to be on the server and in each player's game. The server decides who and what is shown: add any mob or vehicle to the entities list under distantEntities in config/shaderscompanion-common.toml, such as a boss.
- **For server owners:** this is on by default, and it tells players' games where others are. Spectators and invisible players are never sent, nor by default anyone no sky light reaches. To turn it off, set enabled to false under distantEntities in the same file.
- **Thermal Air Simulation**: the air over lava, fire and running machines shimmers, and so do hot ground by day and the Nether. It works with the temperatures of Cold Sweat and Ad Astra and the machines of Mekanism. More hot blocks can be named in config/shaderscompanion/heat.txt.
- Comes with ABZA Shader 4.2.0-beta. The shimmer is on in its Max preset only. **If you play on Max, choose Max once more after the update**, or it stays off.

Known in this beta:
- Far players and vehicles cast no shadows and don't show in reflections, and shots and explosions don't show from afar. Very far away they can stand a little too high.
- After a server restart, a parked vehicle shows only once someone has been near it.
- Reflections and mirrors don't show the shimmer, and lava far away has none.
- Glossy reflections still leave a faint trail while you walk, and reflections on far water can flicker.

## 4.1.0-beta for Minecraft 1.21.1, 1.21.11, 26.1, 26.2 and 26.3 (2026-12-20)

For Minecraft 1.21.1, 1.21.11, 26.1, 26.2 and 26.3, on NeoForge and Fabric. These versions come from 3.0.4 and now have everything 1.20.1 has: what 3.1.0, 4.0.0-beta and 4.1.0-beta brought there is new for you, and the main points are below. Your settings carry over.

Fog, clouds and drops on the screen are on in ABZA Shader's Max preset only. **If you play on Max, choose Max once more after the update**, or they stay off.

- **World-Space Fog**: mist that belongs to the world. It lies in valleys and over water, leaves ridges clear and stays out of closed rooms, with light shafts cutting through it. Each biome has its own fog, and rain and its haze are only where it rains.
- **Fluid Fog Dynamics**: near you the fog moves like air. Wind carries it around buildings and through open doors, players, mobs and vehicles leave a wake, and explosions blow it apart.
- **Volumetric Cloudscapes**: low clouds that follow the biomes below. Mountains reach into them, and you can fly through them and leave a hole.
- **World-Synced Skies**: everyone in a world sees the same clouds in the same place. The server doesn't need the mod.
- Liquids: the mod tells the shader pack about every liquid, so modded liquids get their own colour, waves, gloss and fog in ABZA Shader, and their own colour in the far terrain. On Fabric, which doesn't say how far you see inside a liquid, the fog inside a modded liquid is worked out from its colour. Any of it can be changed in config/shaderscompanion/fluids.txt.
- Drops on the screen: after you leave water, lava or a modded liquid, drops of it cling to the screen, slide, smear and dry as you move.
- Distant Horizons is no longer supported: the mod's own far terrain replaces it. Remove Distant Horizons when you update, or both draw far terrain.

Fixed and improved:
- Reflections: creepers and lit TNT flash white and hurt mobs turn red, banners, patterned shields, beacon beams, falling blocks and blocks moved by pistons look right, and what touches a mirror meets its reflection without a gap.
- NeoForge 1.21.11: lit TNT, item frames, an enderman's block and other things drawn as blocks show in reflections.
- The mirror takes video memory only for the mirrors there are, and none on presets without it.
- Far terrain: colours follow biomes and modded tints better; saved far terrain survives crashes and damaged or locked files without lasting holes; similar world names and LAN games no longer share far terrain; with little video memory the farthest land goes first.
- 1.21.11 and 26.x: a world last played before 1.21.9 shows its far terrain without a visit, and iron chains are metal, as on the older versions.
- 1.21.11 and 26.x: newer Iris versions read the textures the mod gives the shader pack without their smoothing. They are now read as the mod makes them.
- /shaderscompanion status ends with a "Patches:" line, which says which of the mod's patches are in place, for bug reports. A mistake in a settings file changes nothing, and the chat says which line it is on.
- Comes with ABZA Shader 4.1.0-beta (these versions had 3.0.3): fog, clouds with a Cloud quality option, the "Lava and liquids" screen with modded liquids, drops and "Molten lava", and a menu that is easier to read.

Requirements:
- 1.21.1 and 1.21.11 need the same Iris and Sodium as before.
- 26.1 and 26.2: Sodium 0.9.2. Sodium 0.9.4 refuses Iris 1.11.4, the newest Iris for these versions.
- 26.3: Iris 1.11.7, with Sodium 0.9.3-beta.1 on NeoForge and Sodium 0.9.2 on Fabric. Iris 1.12 isn't supported yet: the game would stop at the first frame, so the mod refuses it at start, and Sodium 0.9.4 refuses Iris 1.11.7.

Known in this beta:
- Glossy reflections leave a faint trail while you walk, most beside lamps, and reflections on far water can flicker, as on 1.20.1.
- On NeoForge 1.21.1 and on 26.x, small specks show on water seen from above. They are the game's underwater particles, which Iris for these versions draws in front of the water.

## 4.1.0-beta (2026-12-20)

For Minecraft 1.20.1 (Forge) only; the other versions stay at 3.0.4 for now. Your settings carry over.

This update is about fog and clouds. All three are experimental and on in ABZA Shader's Max preset only. **If you play on Max, choose Max once more after the update**, or they stay off.

- **World-Space Fog**: mist that belongs to the world. It lies in valleys and over water, leaves ridges clear and stays out of closed rooms, with light shafts cutting through it. Each biome has its own fog, and rain and its haze are only where it rains.
- **Fluid Fog Dynamics**: near you the fog moves like air. Wind carries it around buildings and through open doors, players, mobs and vehicles leave a wake, explosions blow it apart, and the rotors of Superb Warfare's helicopters push it down.
- **Volumetric Cloudscapes**: low clouds that follow the biomes below. Mountains reach into them, and you can fly through them and leave a hole.
- **World-Synced Skies**: everyone in a world sees the same clouds in the same place. The server doesn't need the mod.
- Fog and clouds can be changed per dimension and biome in config/shaderscompanion-fog.json and config/shaderscompanion-clouds.json. /shaderscompanion fog status and clouds status say what there is where you stand.

Reflections:
- Creepers and lit TNT flash white and hurt mobs turn red in reflections, as they do in the game.
- Banners, patterned shields, beacon beams, falling blocks and blocks moved by pistons look right.
- What touches a mirror meets its reflection without a gap.
- A block changed behind you no longer keeps its old look.
- The mirror takes video memory only for the mirrors there are.
- TaCZ 1.1: the muzzle flash stays at the muzzle.

Far terrain:
- Colours follow biomes, seasons and modded tints better.
- Saved far terrain survives crashes, damaged files, locked files and restored worlds without lasting holes, and worlds saved with Starlight are read.
- Worlds behind one server address no longer share far terrain.
- With little video memory, the farthest land goes first, not the nearest, and no stone walls show under highways beside land that isn't generated.
- An error or a full graphics card no longer ends it until a restart.

Other:
- Server sharing settings apply at once to players who are online.
- A mistake in a settings file changes nothing, and the chat says which line it is on.
- The light leak fix works beside other mods that change Embeddium's lighting.
- Comes with ABZA Shader 4.1.0-beta: Cloud quality from Low to Extreme, a menu that is easier to read, and soft shade under mobs and vehicles again.

Known in this beta:
- Glossy reflections still leave a faint trail while you walk, most beside lamps.
- Reflections on far water can flicker.

## 4.0.0-beta (2026-12-06)

For Minecraft 1.20.1 (Forge) only; the other versions stay at 3.0.4 for now. Your settings carry over.

- Distant Horizons is no longer supported: the mod's own far terrain replaces it. Remove Distant Horizons when you update. The mod no longer looks for it, so with both installed both would draw far terrain. farTerrain = auto, the default, now draws the mod's far terrain unless a Voxy mod is installed.
- Less video memory: on presets without the mirror view, the mirror no longer keeps up to about 300 MB for the whole session; the copy of the blocks around you is freed when you turn the mod off or leave a world; and while the shader pack shows far terrain only in reflections, the far terrain's screen layers and shadow map are freed.
- Fixed: joining one LAN game after another, when the hosts don't have the mod, showed the first world's far terrain in the second and saved into it. Far terrain from such a game is now kept only while you play it.
- Fixed: singleplayer worlds with similar names (such as "New World" and "New_World") shared one far terrain, and switching between them wiped it. Each world now has its own; the far terrain you already have moves over by itself the next time you join, without reading the world again.
- Fixed: after /shaderscompanion off, drops on the screen and a liquid's fog could stay frozen on screen, and joining another world after quitting while swimming started with a screen full of drops. Drops also hold still while the game is paused.
- Fixed: an error from a modded mob could leave reflections frozen and drifting with you until a restart; the shader pack now falls back to its own reflections.
- Fixed: a mirror that moves from a small window to a lake no longer starts at the window's lower resolution.
- Far terrain: holes left while farGpuMb was full now fill once room frees up; a damaged or locked file no longer stops the far terrain or leaves lasting holes; F3+T builds the far terrain again with the reloaded blocks.
- Servers sharing far terrain: a rejoin no longer downloads again what the server sent you before; columns whose offer timed out are offered again; turning hideEnclosed on while the server runs now covers every column sent after it; the server's work per tick stays small at large radii; players share the total rate fairly; a broken world id file is replaced instead of stopping players from joining.
- Material rules: the example.rules file is written whenever config/shaderscompanion has no rules file; one bad entry or file no longer drops the others; a rule like metal mekanism:* no longer takes Mekanism's liquids; a block in two storage tags keeps the same class from one launch to the next. A modded liquid the mod can't read is left out, where before it left out every liquid.
- Fixed: with latticeSize = 64, ambient occlusion could be too bright in places about 20 blocks away.
- New: /shaderscompanion status ends with a "Patches:" line, how many of the mod's patches to the game and other mods are in place and which aren't, for bug reports after one of them updates.
- The mod now reads and writes its config files itself, with the same names, keys and comments. A config file it can't read is kept as a .bak copy and the defaults are used, instead of the game stopping.
- Comes with ABZA Shader 4.0.0-beta: Distant Horizons support removed, a new "Star-tinted moonlight" option (off by default), fixes for far terrain and hot liquids in reflections, and the Max preset with World-space reflections loads again.

## 3.1.0 (2026-12-05)

For Minecraft 1.20.1 (Forge) only; the other versions stay at 3.0.4 for now.

- New: liquids. The mod tells the shader pack about every liquid: which liquid each modded liquid block is, and its colour, thickness, fog, glow and heat, worked out from the liquid itself. Any of them can be changed in config/shaderscompanion/fluids.txt, where the mod lists every liquid it finds. In ABZA Shader, modded liquids get their own colour, waves and gloss, and fog in their colour while you are inside them (on from the High preset up). Swimming and the liquids themselves play as before.
- New: modded liquids in the far terrain in their own colour, the see-through ones like water (Mekanism's liquids showed white there). With ABZA Shader's "Molten lava" on, far lava looks molten too.
- New: drops on the screen. After you leave a liquid, drops of it cling to the screen, and the mod moves each one by its size: they slide down, smear and leave drying trails as you turn and move, stream outward when you go forward fast, and fly off when you shake the view. In ABZA Shader: "Drops on the screen" (Lava and liquids screen), on in the Max preset.
- Comes with ABZA Shader 3.1.0: the new "Lava and liquids" screen, with "Molten lava" (lava as dark crust plates on glowing cracks, off by default), modded liquids and drops on the screen.

## 3.0.4 (2026-12-01)

- New: versions for Minecraft 1.21.1, 1.21.11, 26.1, 26.2 and 26.3, on NeoForge and on Fabric (the Fabric files also run on Quilt), with Iris and Sodium. Every feature is there, the far terrain and its multiplayer sharing included.
- Comes with ABZA Shader 3.0.3: enchantment glint shows on Minecraft 26.3, which draws it in a new way. Nothing changes on other versions.
- Fixed: with Forge's early loading window turned off (earlyWindowControl = false in config/fml.toml), the far terrain and the mod's ambient occlusion for ABZA Shader stayed off, even on graphics cards that support them. They now work there too, and /shaderscompanion status says why when the far terrain can't draw.
- Fixed: guns from TaCZ 1.2 were missing from reflections. A gun held by you, another player or a mob, a dropped gun and a gun in an item frame now show in reflections in water and glass, as TaCZ 1.1's guns always did.

## 3.0.3 (2026-11-29)

- Comes with ABZA Shader 3.0.2: rain puddles now form on metal blocks too. With the Auto-PBR Material Engine on, blocks it gives a metal look (many decorative modded blocks among them) stayed dry in the rain while the grass beside them got puddles.

## 3.0.2 (2026-11-28)

- Fixed: the grey wall under bridges and highways could still show in the far terrain. Where the world saved its light unfinished, the far terrain now leaves the air under the deck open in every case.
- Fixed: a line across far water where the far terrain's detail changes, and a step where your chunks' water meets the far water. Far water now lies at the same height as the water near you at every distance.
- Comes with ABZA Shader 3.0.1: with "Reflections from the mod only" on and the mirror view off, water past your render distance reflects buildings and hills again instead of only the sky.

## 3.0.1 (2026-11-28)

- Fixed: a grey wall under bridges and highways in the far terrain (Lost Cities highways over water showed it). Where the world saved its light unfinished, at the edge of the land generated so far, the far terrain took the air under the deck for a cave and closed it with stone.
- Fixed: with shaders off and the far terrain shown (/shaderscompanion far show), a band of sky between your render distance and the far terrain. While it is shown, the fog starts far out, so your chunks no longer fade into the sky colour at your render distance.
- /shaderscompanion far on no longer shows the far terrain with shaders off. That view is far show and far hide (off by default), as before.
- The far terrain is stored again once: in singleplayer it fills from your world's saved chunks again by itself.
- New: /shaderscompanion far reset deletes the far terrain stored for the world and dimension you are in and builds it again (it asks you to confirm within 30 seconds). In singleplayer it refills from your world's saved chunks; on a server, from what the server shares and what you load. For far terrain that looks wrong or out of date.

## 3.0.0 (2026-11-27)

For Minecraft 1.20.1, Forge 47, Oculus 1.8.0 and Embeddium 0.3.31 (exactly this version). Distant Horizons is optional. Client, and optionally the server too.

- Far terrain: the world past your render distance, out to 1,024 blocks (farRange), drawn by the mod from its own copy of the world and shaded by ABZA Shader with its light, shadows, fog, clouds and light shafts. On by default; /shaderscompanion far off turns it off. In singleplayer it fills from the world's saved chunks as soon as you join, chunks pre-generated with Chunky included, and from every chunk the world saves after that. On a server it is what you have loaded there, plus what the server shares.
- Far terrain in reflections: water, glass and mirrors show the far land, also while Distant Horizons draws the far terrain on screen. Distant Horizons' own terrain is no longer drawn into reflections (2.0.0 did that).
- With Distant Horizons drawing far terrain, or a Voxy mod installed, the mod's far terrain stays out of the way on screen. farTerrain (or /shaderscompanion far mode) chooses.
- Servers: with the mod on the server too, players who have it get the world's saved chunks around them for their far terrain, so they see what has been explored without going there, and new and changed chunks follow as the server saves them. Nothing goes from one player to another, and blocks deep inside the rock (ores, hidden rooms) are never sent. Settings in the server's config/shaderscompanion-common.toml; /farshare (operators) shows what is sent. A player turns it down for one server with /shaderscompanion far server deny. A server without the mod works as before.
- Disk: the far terrain is kept in shaderscompanion/lod, at most 4 GB for every world and server together (farStoreDiskMb). Past that, the worlds and servers you visited longest ago are let go, and the far terrain of deleted worlds is removed. One server can fill at most 2 GB (farServerDiskMb).
- farHiddenBlocks leaves blocks out of the far terrain: command blocks by default, so Lost Cities buildings don't show them from afar.
- Comes with ABZA Shader 3.0.0, which shades the far terrain (options under Shaders Companion > "Far terrain") and has depth of field off by default.
- For shader pack authors: far terrain protocol 1 and the far shadow map. See API.md.

## 2.0.0 (2026-11-22)

For Minecraft 1.20.1, Forge 47, Oculus 1.8.0 and Embeddium 0.3.31 (exactly this version now). Distant Horizons 3.3.2 is optional. Client only.

- Up to four mirrors at once: a lake and a window beside it, or two walls of a glass building, each get their own sharp reflection. ABZA Shader's "Mirror planes" sets how many (one in Ultra, four in Max).
- Mirrors no longer switch between surfaces while you stand still, in stores full of glass and metal too.
- Steady ambient occlusion (with ABZA Shader, every preset): the mod keeps a copy of the blocks around you, so shading in corners and under overhangs no longer changes as you turn or flickers as things move past. Reflections of what is off screen use the same copy, so shiny surfaces indoors show the room around them instead of the sky through the walls, lamps' glow included.
- Auto-PBR Material Engine (with ABZA Shader, Max preset or the Shaders Companion screen): blocks without a resource pack's PBR maps get a material, so glass, ice, polished stone, metals and gems reflect and shine as they should. Vanilla blocks and Mekanism's, Superb Warfare's and Ad Astra's machines come from the mod's tables, other modded blocks from their sound, tags and name. Rules of your own go in .rules files in config/shaderscompanion (an example file is written there).
- Held items can reflect the world (ABZA Shader's "Held items reflect the world", off by default), TaCZ guns included; "Entity materials" (off by default, experimental) does the same for armour, vehicles and dropped items.
- Light no longer leaks through the closed sides of stairs and slabs into dark rooms (lightLeakFix, on). With ABZA Shader's "Closed doors keep light out" on (off by default), closed doors and trapdoors keep the light out too.
- Glass beside a lamp no longer glows by itself.
- Comes with ABZA Shader 2.0.0: new presets (Low, Medium, High, Ultra, Max and ABZA), a new menu, reflections shaded like the screen, steadier rough reflections and TAA. Your shader settings carry over; pick a preset to get the new ones.
- For shader pack authors: the lattice, material classes and up to four mirror planes. See API.md.

## 1.0.0 (2026-11-19)

For Minecraft 1.20.1, Forge 47, Oculus 1.8.0 and Embeddium 0.3.31. Distant Horizons 3.3.2 is optional. Client only.

- Fixed: far water past your render distance (Distant Horizons water) losing the mirror, which left it blurry with a hard edge where the mirror began. With a window near you, the mirror no longer flips between the window and the water.
- Fixed: strips of water behind grass and flowers losing their mirror.
- Fixed: far terrain flickering through near terrain in reflections.
- Fixed: memory use growing without end with mods that keep making new render types while they draw.
- Comes with ABZA Shader 1.1.0, with the mirror options on in every preset, Potato included: far water reflects the far shore instead of nearby trees, glass no longer shifts the room behind it at shallow angles ("Thin glass"), Steady exposure in every preset, and reflections of what is behind you get a night vision mod's light too.

## 0.9.3 Hotfix (2026-11-15)

For Minecraft 1.20.1, Forge 47, Oculus 1.8.0 and Embeddium 0.3.31. Distant Horizons 3.3.2 is optional. Client only.

- Fixed: reflections on far water and large glass walls flickering. A small or distant mirror is no longer dropped for single frames, and a surface the mirror newly takes over fades in (with ABZA Shader).
- Comes with ABZA Shader 1.0.30: indoor glass no longer shows flickering patches of daylight in its reflections; the Standard preset uses Metered exposure and the ABZA preset keeps Steady.
- For shader pack authors: mirror_info has a ninth texel, the fade-in. See API.md.

## 0.9.2 (2026-11-14)

For Minecraft 1.20.1, Forge 47, Oculus 1.8.0 and Embeddium 0.3.31. Distant Horizons 3.3.2 is optional. Client only.

- Comes with ABZA Shader 1.0.29: lit buildings no longer glare at night with its Steady exposure ("Night lift", Exposure).

## 0.9.1 (2026-11-14)

For Minecraft 1.20.1, Forge 47, Oculus 1.8.0 and Embeddium 0.3.31. Distant Horizons 3.3.2 is optional. Client only.

- Comes with ABZA Shader 1.0.28.
- Water and glass in reflections look like the water and glass around you (with ABZA Shader): reflected water has its colour, waves and sky, and reflected stained glass tints what lies behind it.
- In rain, the ground under glass roofs stays dry (with ABZA Shader): the mod tells the shader pack where the rain stops.
- TaCZ guns show in reflections.
- Mirrors are ready as you turn to them, at any frame rate, and a lake far below a tall building gets mirrored too.
- Faster: only the part of the mirror that is on screen is drawn, small mirrors are drawn at a lower resolution, and far mobs and block entities are redrawn less often (entityLod).
- Fixed: mobs popping in at a mirror's edge while turning.
- For shader pack authors: two new textures, what lies behind water and glass in the mirror view, and where rain falls. See API.md.

## 0.6.5 (2026-11-11)

First public version, for Minecraft 1.20.1, Forge 47, Oculus 1.8.0 and Embeddium 0.3.31. Distant Horizons 3.3.2 is optional. Client only.

- Water and stained or tinted glass work as mirrors: the largest one on screen shows a sharp reflection of the world, your own player included, with the shader pack's light and shadows.
- Other reflecting surfaces show what is behind, beside and above you instead of nothing.
- Reflections include terrain, water, glass, mobs, other players, chests and other block entities, and Distant Horizons' far terrain.
- Comes with ABZA Shader 1.0.23, installed as shaderpacks/ABZA Shader.zip.
- /shaderscompanion on, off, status, debug and dump.
- Any shader pack can use the views; the format is in API.md on GitHub.
