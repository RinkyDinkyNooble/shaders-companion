# Shaders Companion: API for shader packs (cube protocol 2, mirror view protocol 3, rain cover protocol 1, lattice protocol 1, material table protocol 1, far terrain protocol 1, fluid table protocol 1, clouds protocol 1, fog protocol 3, heat protocol 1, lamps protocol 1)

Shaders Companion hands the active shader pack textures, which the pack binds by name. Nothing else is needed on the pack's side, and a pack that uses them still works without the mod. Each interface is independent: bind only what you read.

| Interface | Textures (`shaderscompanion:`) | What it is | Since |
|---|---|---|---|
| [Cube](#cube) | `cube_*` | a low-resolution view all around the camera, redrawn a few faces per frame | 0.3.0 (protocol 2) |
| [Mirror view](#mirror-view) | `mirror_*` | the world mirrored in the largest water levels and glass walls on screen, at screen resolution, every frame | 2.0.0 (protocol 3) |
| [Rain cover](#rain-cover) | `rain_cover` | the height rain falls to in each column | 0.9.1 |
| [Lattice](#lattice) | `lattice_*` | the blocks around the camera: shape, light, [openness](#openness-field), [fine detail](#detail), [colour](#block-colours) | 2.0.0, colour 4.1.0 |
| [Material classes](#material-classes) | `material_table` | glass, iron, polished stone and so on for what has no PBR maps | 2.0.0 |
| [Fluid table](#fluid-table) | `fluid_table` | every liquid's look, the liquid the camera is in, drops on the screen | 3.1.0 (4.1.0 outside 1.20.1) |
| [Far terrain](#far-terrain) | `far_*` | the land past the chunk terrain, and [its shadow map](#the-far-shadow-map) | 3.0.0 |
| [World clock](#world-clock) | uniform `scWorldClock` | a time all players share | 4.1.0 |
| [Fog](#fog) | `fog_*`, uniform `scRainHere` | where fog lies and rain falls, the air around the camera | 4.1.0 |
| [Heat](#heat) | `heat_*` | the hot air around hot blocks, and how hot the place is | 4.2.0 (1.20.1) |
| [Lamps](#lamps) | `lamps_*` | beams of light from what players hold, muzzle flashes and other mods' lights, with their shadow maps | 4.5.0 (1.20.1) |
| [Clouds](#clouds) | `clouds_*` | where clouds are, how they move, their noise | 4.1.0 |

What changed in which version is under [Versions](#versions). Start with [Binding the textures](#binding-the-textures) and [Checking the link](#checking-the-link): both hold for every interface.

## Binding the textures

In `shaders.properties`, with the cube as the example:

```properties
customTexture.scAlbedo = shaderscompanion:cube_albedo
customTexture.scData = shaderscompanion:cube_data
customTexture.scDistance = shaderscompanion:cube_distance
customTexture.scInfo = shaderscompanion:cube_info
```

and in the programs that use them:

```glsl
uniform sampler2D scAlbedo;
uniform sampler2D scData;
uniform sampler2D scDistance;
uniform sampler2D scInfo;
```

When Oculus or Iris builds the pack's pipeline, the mod hands over its own texture for each of its names. Without the mod, or for a name it doesn't have, Minecraft's missing texture is bound (16 x 16, magenta and black), so the check below fails and the pack falls back to whatever it did before.

The mod draws and fills an interface's textures only while the active pack binds them: a pack without the `customTexture` lines (or with them switched off by an option) costs nothing.

## Checking the link

`texelFetch(scInfo, ivec2(0, 0), 0)` is `(4242, protocol, face size, frame counter)`. The cube is usable when the first value is 4242, the protocol is the one the pack was written for (2), and the face size is above 0. `api/shaderscompanion.glsl` has `sc_linked()`.

The same goes for everything below: each interface has a first value (its magic) that is there only while the mod keeps it up to date. While it is turned off, not read by the pack, without a world, or stopped after an error, that value is 0 (the cube's and the mirror view's magic stays, with a size of 0), and what the textures hold means nothing: fall back to whatever the pack does without the mod. Check it every frame, since an error in one interface stops that one alone, at any moment; the mod tries it again after a while, and the magic is back when it works.

## Cube

### Layout of the cube

All four cube textures are one atlas of 3 x 2 faces, `3N x 2N` pixels for faces of `N` pixels (`faceSize` in the mod's config, 512 by default). Face `i` is at column `i % 3`, row `i / 3`, with row 0 at texture coordinate v = 0 (OpenGL's bottom row).

| Face | Looks along | Up | Right |
|---|---|---|---|
| 0 | +X | +Y | +Z |
| 1 | -X | +Y | -Z |
| 2 | +Y | +Z | +X |
| 3 | -Y | -Z | +X |
| 4 | +Z | +Y | -X |
| 5 | -Z | +Y | +X |

Directions are world axes (the same as Oculus's player space). For a direction `d` from the face's capture origin: the face is the one whose "looks along" axis is `d`'s largest component, and within it `uv = 0.5 + 0.5 * vec2(dot(d, right), dot(d, up)) / dot(d, forward)`. The atlas coordinate is `((column + uv.x) / 3, (row + uv.y) / 2)`. Each face is a 90 degree perspective view.

### Contents of the cube

| Texture | Format | Contents |
|---|---|---|
| `cube_albedo` | RGBA8 | rgb: block texture times vertex tint, encoded like Minecraft's textures (sRGB). a: 1 on opaque surfaces, the texture's alpha on translucent ones (water, glass, at least 1/255), 0 where nothing was drawn (sky, or beyond the range). |
| `cube_data` | RGBA16 | Read each channel as `uint v = uint(round(x * 65535.0))`. r: surface normal, octahedral, high byte x and low byte y (each / 255). g: light, high byte block light and low byte sky light (each / 255, 1 = full light). b: what the texel shows, see below. a: for blocks (the far terrain's too), the block's own light level / 15; for entities, 1 on glowing layers (spider eyes and other "eyes" or "emissive" render types, beacon beams), else 0. |
| `cube_distance` | R32F | Distance in blocks from the face's capture origin to the surface. 0 where nothing was drawn. |
| `cube_info` | RGBA32F, 8 x 1 | Texel 0: `(4242, protocol, face size, frame counter mod 4096)`. Texels 1 to 6, for faces 0 to 5: xyz is the face's capture origin minus this frame's camera position, in blocks; w is how many frames ago the face was drawn (-1: never). Texel 7: `(near plane, far plane, chunk terrain range, far terrain range)`: the chunk terrain's range is a horizontal distance in blocks; the far terrain's is how far the mod's far terrain in the faces drawn this frame reaches, in blocks from the camera, 0 when they hold none. |

`cube_data.b`, as `uint v`:

| Range | Texel shows | Id |
|---|---|---|
| 0 | a block not listed in `block.properties` | (8212, as id 8211, for foliage while the pack names [`lamps_solid`](#lamps)) |
| 1 to 32767 | a block from the chunk meshes or the mod's far terrain | `v - 1` is its `block.properties` id |
| 32768 to 49151 (`0x8000` bit) | an entity or block entity | `(v & 0x3FFF) - 1` is its `entity.properties` id, -1 when not listed (block entities are always -1) |
| 49152 and up (`0xC000` bits) | reserved, not written (`SC_LOD` in the reference functions) | |

Faces are redrawn in turn (`facesPerFrame` in the config, 2 by default), so each face has its own capture origin. The mod writes `cube_info` every frame before the world renders, relative to that frame's camera, so a pack can use the origins as they are.

`shaderscompanion:cube_preview` (RGBA8) is a debug picture for the mod's own overlay; packs shouldn't rely on it.

### What is drawn in the cube

- Terrain from Embeddium's built chunk meshes within the render distance: solid and cut-out blocks, then translucent blocks (water, glass) over them, nearest surface first (texels with alpha below 0.1, such as clear glass, are left out). Chunks Embeddium hasn't built yet are queued for building.
- Entities within 48 blocks (mobs, other players, items, minecarts, falling blocks; at most 48, nearest first) and block entities within 24 blocks (chests, signs, banners, blocks a piston moves, modded machines; at most 32), through Minecraft's own renderers with their textures and light. Name tags, sign text, enchantment glint and shadows are left out; of invisible ones, what the game still shows (armour, held items, an item frame's item) is drawn. A hurt mob's red tint and the white flash of a creeper or TNT are in the albedo, blended over the texture as the game does: nothing for the pack to do. The local player is left out in first person (the camera is inside its head). They are collected after the world is drawn and shown in the next frame's views, a frame late and moved to that frame's camera: entity renderers that keep animation state per frame (GeckoLib) then see the game's own draw first.
- The mod's [far terrain](#far-terrain) beyond the chunk terrain, out to the far range, while the player has far terrain on (`farStore`, `farTerrain` not off) and `farTerrainInViews` (on by default): the same nodes at the same detail levels the main view's far terrain draws (the levels follow the main camera), with each face's colour, light (as in [`far_data`](#far-terrain)), the block's `block.properties` id (with its material class, as chunk blocks carry it), its own light, and its face direction; no textures. It is drawn where the chunk terrain and the entities drew nothing, so the chunk terrain stays in front wherever it reaches. The views draw it also while a Voxy mod draws the far terrain on screen (the screen's far terrain is then Voxy's): nothing else draws far terrain into the views.
- Not yet: particles. The local player in first person is drawn only in the mirror view (the cube's camera sits inside its head).

Each face's depth comes from the distance to its origin (logarithmic), so surfaces thousands of blocks away still sort correctly (the far terrain's too); `cube_distance` holds the exact distance.

## Mirror view

### Binding the mirror view

```properties
customTexture.scMirrorAlbedo = shaderscompanion:mirror_albedo
customTexture.scMirrorData = shaderscompanion:mirror_data
customTexture.scMirrorDistance = shaderscompanion:mirror_distance
customTexture.scMirrorInfo = shaderscompanion:mirror_info
```

The name the info texture is bound under says how many planes the pack wants mirrored at once: `mirror_info` one, `mirror_info_2`, `mirror_info_3` or `mirror_info_4` up to that many (the same texture under each name). For example, from a pack option:

```properties
#if MIRROR_PLANES == 2
customTexture.scMirrorInfo = shaderscompanion:mirror_info_2
#else
customTexture.scMirrorInfo = shaderscompanion:mirror_info
#endif
```

`api/shaderscompanion.glsl` has the reference functions with `#define SC_MIRROR` (and `SC_NO_CUBE` for a pack that reads only the mirror view).

### What the mirror view is

Each frame the mod casts a few rays from the camera through a grid over the screen and a margin around it, and scores the reflecting surfaces they hit: water surfaces, the faces of blocks drawn in the translucent layer (stained and tinted glass, ice and similar) and, for a pack that shows them, the mirrors of [mirror blocks](#mirror-blocks). Minecraft's surfaces are axis-aligned, so each one lies on a plane: an axis, a side and a coordinate. The planes with the most area, weighted towards where the centre of the screen will be a moment from now (the surface you look at, or turn to), are mirrored, up to as many as the pack asks for, each in a slot of its own that it keeps while it is mirrored. An empty slot takes the best plane left at once. With every slot taken, another plane takes the weakest one's slot after it has covered more for half a second, or after 60 ms when it covers twice as much. A plane that leaves the view frees its slot. A plane with a mirror block's mirror in it counts twice its area. Plain glass is drawn in the cut-out layer and isn't picked.

Each plane's view is then drawn from the camera mirrored in that plane, with the main view's rotation and a field of view 10% wider, at the screen's resolution (`mirrorScale` in the config; with `mirrorLod`, 75% or 50% of it while the plane covers little of the screen, but for mirror blocks). Only the part of the view where the plane is on screen, with a margin, is drawn: elsewhere the distance texture holds -1. Everything on the far side of the plane, and the mirror surface itself, is cut away. Surfaces lying along the plane are cut up to 0.01 block in front of it; those that cross it are drawn up to the plane, so what touches the mirror meets its reflection. Terrain, water and glass, entities and block entities and the mod's far terrain (as in the cube) are drawn, and so is your own player in first person, which the cube can't show. Far water stands a voxel high (a whole block at the first detail level, 1/9 block above the water it continues; coarser levels round the sea up to their voxel's top), so in a level plane's view far water less than a voxel above the plane is cut with it: it is the mirror's own water. A point on the plane lands on (nearly) the same texel as on screen: the reflection of a flat mirror at a screen pixel is the mirror view's texel there. For bent rays (water waves, rough glass), trace: points along the reflected ray project into the view with the matrix below, and a point is behind a surface when it is farther from the mirrored camera than the distance stored at its texel.

No mirror view is drawn while the camera is under water (or in lava or powder snow) or when no reflecting surface covers about 1% of the screen (a mirror block's, half of that). Every plane costs about as much as the first while it is on screen: its own view of the world, and whatever the pack does with it.

### Shadows in the mirror view

Oculus draws into a pack's shadow map only what can cast a shadow into the main view, unless the pack sets `shadow.culling = false`. While mirror views are drawn, the mod also keeps whatever can cast a shadow into any of them (`mirrorShadows` in the config), within the pack's shadow distance, so a pack can look the mirror view's surfaces up in its shadow map like the screen's. The cube has no such help: its surfaces behind the camera may be missing from the shadow map.

### Contents of the mirror view

`mirror_albedo` (RGBA8), `mirror_data` (RGBA16) and `mirror_distance` (R32F) hold the same fields as the cube's textures. They hold a tile for each plane mirrored now (and for a few seconds after it isn't), side by side from the left, each the size of the screen at `mirrorScale`, so their size changes while the game runs: take it from `textureSize` and a plane's tile from its info row, not from the row's number. A plane's view fills `width` x `height` texels from its tile's lower left corner (texel 0 and texel 8 of its info row), one texel per pixel of the view (1 x 1 while there is no mirror view). A view coordinate `coord` (0 to 1 across the view) is the texture coordinate `(tile + coord * size) / textureSize(...)`; keep `coord * size` within half a texel of the view's edges so filtering doesn't reach the next tile. The distance is measured from the mirrored camera (the view's origin, texel 2); 0 is open sky, and -1 marks a texel the mod didn't draw (outside the plane's part of the screen, or a tile no plane uses this frame): treat a ray that reaches one like a ray that leaves the view.

The view's rays don't always start at that origin: with view bobbing on, Oculus puts the bobbing into the view matrix, so while the player walks the view's eye sits up to about 0.1 block off the origin (as the main view's eye sits off the camera position). Projecting a point into the view with the matrix is exact either way. To turn a texel back into a position, use the texel's own ray: with `m` the matrix for points relative to the origin (the matrix below with its last column replaced by `matrix * vec4(origin, 1.0)`), the eye is `e = inverse(m) * vec4(0.0, 0.0, 1.0, 0.0)`, `e.xyz / e.w`; the ray runs from it through the texel's point on the near plane (`inverse(m) * vec4(ndc.xy, -1.0, 1.0)`), and the surface is the point on it at the stored distance from the origin. A direction taken from the origin through the near-plane point is far off while walking (the near plane is 0.05 blocks from the eye).

`mirror_info` (RGBA32F, 9 x 4: one row per slot, rows past the planes the pack asks for empty), relative to this frame's camera, written every frame before the world renders. A row:

| Texel | Contents |
|---|---|
| 0 | `(4242, protocol, width, height)`: the view's size. Width and height are 0 when the slot has no plane this frame; then ignore the rest of the row. |
| 1 | The plane: xyz its normal (pointing to the camera's side), w the camera's height above it. For a point `p` relative to the camera, `dot(xyz, p) + w` is its height above the plane. |
| 2 | xyz: the mirrored camera (the view's origin) relative to the camera; w: frame counter mod 4096. |
| 3 to 6 | Columns 0 to 3 of the matrix that takes a point relative to the camera to the view's clip space: `clip = mat4(t3, t4, t5, t6) * vec4(p, 1.0)`, texture coordinate `clip.xy / clip.w * 0.5 + 0.5`. |
| 7 | `(near plane, far plane, chunk terrain range, far terrain range)`, as the cube's texel 7: the far terrain's range is 0 when this frame's views hold none |
| 8 | x: how far the plane has faded in, 0 to 1 over 0.15 seconds after the mod starts mirroring it. For a pack that blends the mirror view's reflection with its own by it, so a surface doesn't jump between them in one frame. y and z: the lower left corner of the view's tile in the textures, in texels (y the column, z the row; z is 0 for now, as the tiles sit side by side). w: 0. |

A pixel uses a plane's view when its position lies on the plane (`abs(dot(plane.xyz, p) + plane.w)` within a few hundredths of a block, more with distance for depth precision) and its geometry normal is the plane's. Try the rows in order; at most one plane fits a pixel. Other reflecting surfaces fall back to whatever the pack did before.

### Mirror blocks

```properties
customTexture.scMaterials = shaderscompanion:material_table
customTexture.scMirrorBlocks = shaderscompanion:mirror_blocks
```

An opaque block can carry a mirror: the material class `mirror` (22, see [Material classes](#material-classes)) says so. Water and glass are told by their render layer, but smooth metal must not be, or every polished wall in a mirrored plane would switch between the view and the pack's other reflections as planes are chosen; so blocks are named, by the mod's table and the user's rules.

A pack that shows mirror views on such blocks names `mirror_blocks` in its `shaders.properties`, beside `material_table` and the mirror view's textures. The name is the request: it stands for the material table once more, and no program needs to read it. Without it no block gets the class and no plane is picked for one, so other packs see no change. With it:

- The mod looks for the mirror on the block's model: faces along the block's axes, at least a quarter of a block wide and high. The plane is that face's own, from the model, also where the block's collision shape stands out from it, and only rays that meet the mirror from its front count.
- Which pixels are mirror is the texture's to say. Of a texture with a LabPBR map, those with smoothness 235 or more (0.92) and F0 230 or more (a metal); a map's empty pixels, and all of a texture without a map, take the class's values (smoothness 250, silver), which are mirror. The pack applies the same test to a pixel of the block after it has read its specular map: only those take a plane's view, by the plane test above, as water and glass do. Frames, shelves and wood on the same block don't.
- A mirror pixel on no mirrored plane is an ordinary smooth metal one.
- In the cube, the mirror views, the lattice and the far terrain the class stands for the whole block, frame and all, without its map. A pack does best to treat it as no class there.

The mod's table gives the class to Modern Furniture Forked's mirrors, only while every texture of the block has a map and one marks the mirror. A user's rule gives it to any block.

### What lies behind water and glass

```properties
customTexture.scMirrorBehindAlbedo = shaderscompanion:mirror_behind_albedo
customTexture.scMirrorBehindData = shaderscompanion:mirror_behind_data
customTexture.scMirrorBehindDistance = shaderscompanion:mirror_behind_distance
```

The mirror views as they were after their opaque surfaces (terrain, entities, far terrain) and before water, glass and other translucent surfaces were drawn over them: the same three fields, in the same layout, tiles and size as `mirror_albedo`, `mirror_data` and `mirror_distance`, valid in the drawn part of each view. Where the mirror view shows a translucent surface (`mirror_albedo` alpha below 1), these show what lies behind it, so a pack can shade water over the depth to the ground under it and let glass tint what is behind it. Copied only while the pack binds them (they cost a copy of the drawn part each frame and about 16 bytes a pixel of memory); 1 x 1 while nothing is copied.

## Rain cover

```properties
customTexture.scRainCover = shaderscompanion:rain_cover
```

Where rain falls to: Minecraft's `MOTION_BLOCKING` heightmap, the one the game stops rain and its splashes at, for the 512 x 512 block columns around the camera. Glass and every other block that stops movement count, so a pack can keep the ground under a glass roof dry, which sky light can't tell (glass lets full sky light through).

`R32F`, 512 x 513. The column at block coordinates `(x, z)` is at texel `(x & 511, z & 511)` (`texelFetch`; the window follows the camera without moving data). Read `int v = int(texel.r)`:

- `texel.r < 0`: unknown (the column's chunk isn't loaded): fall back to whatever the pack did before.
- `v >> 12` is a tag, `((x >> 9) & 15) | (((z >> 9) & 15) << 4)` of the column the texel holds; when it isn't the tag of the column you asked for, the texel holds a column 512 blocks away: unknown.
- `(v & 4095) - 2048` is the lowest free height above the column's highest block that stops rain (Minecraft's `getFirstAvailable`). A surface point is in the rain when it is at or above that height minus half a block (the top of a bottom slab is half a block below it); test a point pushed a little off the surface along its normal, so side faces read the column in front of them.

Row 512 is the header: texel 0 is 4242, texel 1 the protocol (1), texel 2 the window size (512). Check the texture's size first: while the mod isn't writing it, it is 1 x 1, and without the mod Oculus binds Minecraft's 16 x 16 missing texture. Chunks entering the window are read at once and every chunk again within 32 frames, for blocks placed or broken; written only while the pack binds it.

## Lattice

```properties
customTexture.abzaLatticeCells = shaderscompanion:lattice_cells
customTexture.abzaLatticeShape = shaderscompanion:lattice_shape
customTexture.abzaLatticeInfo = shaderscompanion:lattice_info
```

```glsl
uniform usampler3D abzaLatticeCells;
uniform usampler3D abzaLatticeShape;
uniform isampler2D abzaLatticeInfo;
```

A copy of the blocks around the camera, built from the client's world rather than from what is drawn: every block within the window, whatever is on screen, the sun's direction or the shadow settings, with modded blocks in their own shapes and the light engine's light. It changes only where the world changes (a block placed or broken, light changing, a chunk loading), so it holds still while you look around. The two 3D textures are bound as 3D textures (the mod hands them to Oculus itself).

**Window.** `W x 128 x W` blocks, `W` the `latticeSize` config (64, 128 by default, or 256), centred on the camera's 16-block section. The block at `(x, y, z)` is at texel `(x & (W - 1), y & 127, z & (W - 1))` (`texelFetch`; two's complement makes this right for negative coordinates).

**`lattice_info`** (`RGBA32I`, 8 x 1): texel 0 is `(4242, protocol 1, W, 128)` (magic 0 while the mod isn't keeping the lattice; without the mod, Oculus binds Minecraft's missing texture, which is no integer texture: check the magic), texel 1 `xyz` the window's lowest block. Blocks outside `[min, min + (W, 128, W))` are unknown. Texels 2 and 3 describe the openness field, texel 4 the detail, texel 5 the block colours (below).

**`lattice_cells`** (`RG32UI`, until 4.1.0 `R32UI`), per block, in `r` (`g` holds its colour, [Block colours](#block-colours)):

- bits 0-3: block light, 4-7: sky light (the light engine's, 0 to 15; solid blocks hold 0, so light a face by the block in front of it; with the light leak fix on, the light near closed doors is the corrected light chunk meshes take)
- bits 8-11: the block's own light emission
- bit 12: water (waterlogged blocks too), 13: lava, 14: see-through (glass, leaves, plants: the block doesn't hide its neighbours; doors and trapdoors are never see-through, glass ones aside), 15: no collision (plants, flowers, cobwebs, torches)
- bits 16-27: material class ([Material classes](#material-classes): the class the block's id carries in the pipeline's block state to id map, 0 for none or while the pack doesn't read the material table); it follows the pack's options, as the ids do
- bits 28-30: the window tile's parity per axis, `((x >> log2 W) & 1) | ((y >> 7) & 1) << 1 | ((z >> log2 W) & 1) << 2`; when it isn't the parity of the block you asked for, the texel holds a block a window away: unknown
- bit 31: known. 0 where the chunk isn't loaded, below the world, or not read yet

**`lattice_shape`** (`RG32UI`), per block: its outline shape in 4 x 4 x 4 quarter-block cells, bit `x + 4 z + 16 y` for the cell at `(x, y, z)`; `r` holds the bits 0 to 31 (y 0 and 1), `g` the bits 32 to 63. A cell is filled when the shape covers more than 1/64 of a block of it along every axis, so panes, carpets and thin plates keep a layer of cells. The outline shape is the one you see around a block you look at: plants are their boxes (use bit 15 to treat them as sparse), fluids have none (bits 12 and 13). In a section with more new shapes of block entities' blocks than a frame has time for (a chiselled wall), they are a shape their state has elsewhere until the section is done, some frames later.

### Openness field

```properties
customTexture.abzaLatticeOpenA = shaderscompanion:lattice_open_a
customTexture.abzaLatticeOpenB = shaderscompanion:lattice_open_b
```

```glsl
uniform sampler3D abzaLatticeOpenA;
uniform sampler3D abzaLatticeOpenB;
```

Ambient occlusion baked from the lattice by the mod (a compute shader of its own, OpenGL 4.4), so a pack samples a field that holds still instead of tracing per pixel per frame. A probe every half block in a 64-block window centred on the section boundary nearest the camera (so it reaches at least 24 blocks every way), each with how open it is in six directions: 48 fixed rays (the same for every probe) through the quarter-block shapes, each counting `t / reach` of its light for a solid hit at distance `t` (reach 1 block), 0.8 per quarter block of plants (no collision) and 0.7 per quarter block of see-through blocks passed, all of it where nothing is in the way; a direction's openness is the rays' average weighted by their cosine to it. A section's probes are baked when it enters the window and again when the shapes or plant and see-through flags of it or its 26 neighbours change, nearest first, at most 4 sections a frame (about 0.22 ms of GPU each on an RTX 5050); never because the camera moved.

- `lattice_info` texel 2: `(4243, protocol 1, 64, reach in quarter blocks)`, magic 0 while the field isn't baked (the pack doesn't bind the textures, or no OpenGL 4.4); texel 3 `xyz` the window's lowest block.
- Both `RGBA8`, 128 x 128 x 128. The probe at world position `p` (a multiple of half a block) is at texel `ivec3(p * 2) & 127`. `A` = openness towards +x, -x, +y, -y; `B` = +z, -z, 1 for a probe in open space (0 inside solid matter: leave it out), and the window tile's parity + 1 over 255, the parity being `((q >> 7) & 1) | ((q.y >> 7) & 1) << 1 | ((q.z >> 7) & 1) << 2` for `q = ivec3(p * 2)`: when it doesn't match, the probe isn't baked for this place: leave it out.
- Sample a surface point by the eight probes around it pushed a little along its normal, trilinear, leaving out probes inside solid matter, behind the surface or not baked; evaluate each with the normal `n` as `n.x^2 * (n.x > 0 ? +x : -x) + n.y^2 * ... + n.z^2 * ...`.

### Detail

```properties
customTexture.abzaLatticeDetail = shaderscompanion:lattice_detail
customTexture.abzaLatticeDetailDistance = shaderscompanion:lattice_detail_distance
```

```glsl
uniform usampler3D abzaLatticeDetail;
uniform sampler3D abzaLatticeDetailDistance;
```

Each block's shape as it is drawn, at full resolution, for contact shading finer than the quarter blocks: per block state (for a block its block entity shapes, such as a modded cable or a chiselled block, per quarter-block shape the state turns up with), the distance from points in the block to the nearest surface of its model (the quads Minecraft draws for it, translucent parts left out; the outline boxes for blocks drawn otherwise, such as chests), worked out once on the processor and kept in an atlas slot shared by every block with the same shape. Blocks without collision (plants, torches), translucent blocks and blocks drawn offset (bamboo) shade nothing; full cubes take no slot.

- `lattice_info` texel 4: `(4244, protocol 1, 16, 0)`; magic 0 while the lattice isn't kept.
- `lattice_detail` (`R32UI`), per block, the window and addressing of `lattice_cells`: bits 0-25 the detail (0 shades nothing or unknown, 1 a full cube, from 2 an atlas slot), bit 26 a block in or next to this one has a detail the openness field doesn't hold as it is (from 2 or 1 without bit 27: a cheap test for whether a surface on this block needs a contact shade at all), bit 27 the openness field holds this block as it is (a solid block whose model lies on quarter blocks: full cubes, slabs, stairs; furniture and other blocks that don't hide their neighbours count as see-through in the field and don't have it), bits 28-30 the window tile's parity, bit 31 known (as `lattice_cells`).
- `lattice_detail_distance` (`R8`, linear filtering, 256 x 256 x 16 per layer of 256 slots; it grows by layers): slot `s` (from 2) at texel `((s - 2) & 15, (s - 2) >> 4 & 15, (s - 2) >> 8) * 16`, 16 x 16 x 16 texels, texel `(x, y, z)` the distance in half blocks (1 = half a block or more) from the point `((x, y, z) + 0.5) / 16` of the block to its drawn surfaces. Sample with `clamp(p * 16, 0.5, 15.5)` inside the slot so the filter stays in it. Outside the block, `sqrt(|p - q|^2 + d(q)^2)` with `q` the nearest point of the block is a lower bound. A slot reads as 1 everywhere until it is baked (about 0.3 ms of processor time a frame while shapes wait; 1264 shapes of Modern Furniture Forked took about 20 seconds).
- Block models baked again (a resource reload) work every state out again.

### Block colours

Since 4.1.0. `lattice_cells`' `g` holds how a block looks from afar, for a ray that hits a block no view shows:

- bits 0-14 the average colour of its top face, bits 15-29 that of its other faces: red, green and blue, 5 bits each, red lowest, encoded as the textures are (power 2.2)
- bits 30-31 how much of a face it covers, in thirds (full blocks 3, leaves 2, clear glass 0 or 1)

The averages are the far terrain's: the textures' pixels of the block's model weighted by alpha and area in linear light, the particle texture for blocks without a model (chests, liquids). Grass, leaves and water carry the biome's colour at the middle of their 16-block section. `g` is 0 for air and barriers and for a block whose colour isn't worked out yet (the section is uploaded again once it is), so fall back to a colour of your own there.

`lattice_info` texel 5: `(4245, protocol 1, 0, 0)`; magic 0 while the lattice isn't kept, and from versions before 4.1.0.

### Updates of the lattice

Sections are read nearest the camera first, within `latticeBudget` microseconds a frame (1000 by default): on joining a world the whole window (512 sections at 128) took 80 frames in the dev client, about 1.2 ms a frame, 94 ms in all. After that, about 40 to 60 microseconds per changed section (a section also reads the blocks around it when a neighbour may have a fine detail), plus one section read again each frame in turn and uploaded only if it changed. Written only while the pack binds the textures; half a second after it stops binding them their memory is freed. Video memory: 42 MB at 128, 168 MB at 256, 16 MB for the openness field, and 1 MB per 256 detail shapes.

## Material classes

```properties
customTexture.scMaterials = shaderscompanion:material_table
```

A pack that binds this texture asks the mod to give blocks material classes. When Oculus builds the pipeline's block state to id map from the pack's `block.properties`, the mod puts a class (1 to 511) into bits 0-8 of the ids, in Sundial's convention for feature-flag ids:

- a block the pack doesn't list gets `16384 | class`;
- a block the pack lists with an id of 16384 or more whose bits 0-8 are 0 gets `id | class`;
- any other listed block keeps its id (no class). Unlisted blocks without collision (plants) get none.
- every other block state the pack doesn't list gets `16384` (class 0, no flags) when it gives no light, has collision and isn't a plant by its sound or name. Packs that make unlisted blocks glow at full block light (Sundial's modded light detection) then glow only real light sources: a face pointing at a light-15 block samples that block's cell and has full light too (glass beside a lamp, its far face seen through it). Unlisted light sources and plants stay unlisted (-1; plants get 8211 while the pack names [`lamps_solid`](#lamps)).

So `mc_Entity.x` (and `blockEntityId`, for block entities), the cube and mirror views' ids (`cube_data.b - 1`) carry the class: `id >= 16384 ? id & 0x1FF : 0`; the lattice holds the class itself (`lattice_cells` bits 16-27). Entities and block entities in the mod's views carry no class (their `cube_data.b` is in the entity range). The mod's far terrain carries its blocks' classes in `far_data` and in the views, as chunk blocks do.

**`material_table`** (`RGBA8`, 512 x 1, read with `texelFetch(...) * 255`): texel 0 is `(42, 42, protocol 1, 0)` (all 0 without the mod: check it); texel `c` is class `c`'s LabPBR 1.3 bytes: r smoothness, g F0 (0-229) or metal (230-237 the named metals, 255 metal by albedo), b porosity / subsurface scattering, a 255 for a class in use. Use the class where the block's own specular map is absent (Oculus's default specular is 0 in every channel).

Classes come from the user's rules (`config/shaderscompanion/*.rules`, one rule per line: `[block|item|entity] <class or none> <id, id with * wildcards, or #tag> ...`; the folder gets a commented `example.rules`) and `config/shaderscompanion-materials.json` (class name -> block ids and `#tags`; `none` takes blocks out), then the mod's tables (vanilla blocks, and tech mods' blocks that inference can't read: Mekanism's and Mekanism Generators' machines, Superb Warfare's containers and radar, Ad Astra's metal blocks), then inference from a modded block's sound type, tags (`forge:glass`, `forge:storage_blocks/<metal>`, ...) and name. The classes are glass, ice, gel, polished, glazed, concrete, obsidian, gem, iron, gold, aluminum, chrome, copper, exposed_copper, silver, metal, dark_metal, sound_metal, sound_copper, sound_dark_metal, paint, mirror (numbers 1 to 22 in that order; new classes are added at the end); their values are the texture's own texels, set in `client/material/Materials.java`. Paint is a glossy coat over its colour (a dielectric), for painted vehicles. Mirror is for blocks with a mirror on them and is only given, by tables and rules, to a pack that asks for it ([Mirror blocks](#mirror-blocks)); inference never yields it. Classes 18 to 20 are modded blocks inferred as metal from their sound type alone (metal, copper or netherite sound; no tag, name word, table or block entity): their values equal metal, copper and dark_metal, so a pack that treats them like those looks the same, and a pack can give them other values (Better Blockz gives nearly every block a metal sound, painted tiles and walls included). The config's `materials` switch turns it off.

**Items.** Oculus draws each item with an id (`currentRenderedItemId`, also through `iris_Entity`): an item's id from the pack's `item.properties`, a block item's from the block state map, so a held block carries its block's class. When the pack reads the table, items the mod classes get `16384 | class` the same way (a listed item with an id of 16384 or more and bits 0-8 at 0 gets `id | class`; other listed ids are kept). The classes: tools by their tier and armour by its material (iron and chainmail iron, gold gold, diamond gem, netherite dark_metal; a modded tier or material by its repair ingredient's `forge:ingots/<metal>` or `forge:gems/<gem>` tag), items in `forge:ingots`, `nuggets`, `plates`, `gears` or `rods/<metal>` and `forge:gems/diamond`, `emerald` or `amethyst`, guns (an item whose class or a superclass is named `...GunItem`: Superb Warfare, TaCZ) as metal, and the jar's item table for the rest (buckets, shears, flint and steel, compass, clock, minecarts, horse armour, spyglass, glass bottles and potions). Item names are not read (golden apples stay out). The config file takes an `"items"` object in the same format. `heldItemId` and `heldItemId2` keep the pack's own ids (Oculus reads its map directly for them). An item drawn outside Minecraft's item renderer has no id of its own; TaCZ draws its guns in first person itself, so the mod gives that draw the gun's item id (`currentRenderedItemId`) and takes it off again for the arms TaCZ draws inside the gun.

**Entities.** When the pack reads the table, entity types the mod classes get `16384 | class` in Oculus's entity id map (`entityId`) the same way: minecarts iron (the jar's entity table), vehicles (an entity class or superclass named `...Vehicle...`, such as Superb Warfare's) paint, inferred when the first of a type is drawn, and the user's `entity` rules. Armour, items held by mobs and other players, dropped items and items in frames are drawn with their item's id, as above.

## Fluid table

Since 3.1.0 (4.1.0 outside 1.20.1).

```properties
customTexture.scFluids = shaderscompanion:fluid_table
```

Liquids, for a pack's liquid looks, its fog inside liquids and drops on the screen. Oculus gives every liquid block the pack's `block.properties` doesn't list the id -1, and its `isEyeInWater` knows water, lava and powder snow only, so a modded liquid reads as air from inside. A pack that binds this texture asks the mod to number the liquids (slots 1 to 255: 1 water, 2 lava, then every other fluid type by id, those with a block in the world first) and, when Oculus builds the pipeline's block state to id map, to give each modded liquid's block states that the pack doesn't list the id `9472 + slot` (in Sundial's special range, 8192 to 9999). Water and lava keep the pack's ids.

`RGBA32F`, 256 x 32, read with `texelFetch`. Check the size first: without the mod, Oculus binds Minecraft's 16 x 16 missing texture.

- Row 0, the header and the camera, written every frame:
  - texel 0: `(4242, protocol 1, slots in use, frame counter mod 4096)`;
  - texel 1: the liquid the camera is in: `(slot (0: none), depth under its surface in blocks (at most 16 blocks up are looked at), seconds in it, 0)`;
  - texel 2: the liquid it last left: `(slot (0: none yet), seconds since leaving it, seconds it was in it, 0)`;
  - texel 3: drops on the screen: `(drops, trail parts, 1 while the pack's LENS_DROPS option is on and the mod simulates them, 0)`.
- Rows 1 to 4, texel `slot`, written when the pipeline is built (colours linear):
  - row 1: `(tint r, g, b, opacity)`: the liquid's colour (its still texture's mean colour times its tint) and how opaque it is (1 for liquids drawn in the solid layer; at most 0.94 for translucent ones);
  - row 2: `(fog r, g, b, sight)`: the colour seen from inside it (the fog colour it gives the game where it sets one) and how far one sees in it, in blocks (the fog distance it gives the game where it sets one);
  - row 3: `(glow, heat, viscosity, waves)`: glow 0 to 1 (its light level / 15), temperature in kelvin (below 900 for a liquid that doesn't look molten, whatever it claims), viscosity times water's (water 1, lava 6), wave height 0 to 2 (1 by default);
  - row 4: `(look, drops, density, 1)`: look 0 water-like (clear), 1 molten, 2 thick (opaque); drops 1 when it leaves drops on the screen; density times water's (negative for gases); 1 for a slot in use.
- Rows 5 to 31, drops on the lens of the liquid last left, written every frame while there are any (the mod simulates them while the pack has a boolean option `LENS_DROPS` that is on; it reads `LENS_DROPS_AMOUNT` and `LENS_DROPS_SIZE` when the pack has them). Lens coordinates are in screen heights: x from the left edge to the aspect ratio, y up from the bottom edge.
  - drop `i` (0 to 255): texel `(i, 5)` `(x, y, radius, seed)`, texel `(i, 6)` `(direction x, y of its way (0, -1) at rest, stretch, cover)`: a moving drop is stretched along its way by `stretch` with its area kept (half axes `radius * sqrt(stretch)` along, `radius / sqrt(stretch)` across), and its tail behind it longer (ABZA Shader takes the length behind times `1 + 0.6 * (stretch - 1)`); cover is 0 to 1;
  - trail part `j` (0 to 511): texel `(j % 256, 7 + j / 256)` `(x0, y0, x1, y1)`, texel `(j % 256, 9 + j / 256)` `(half width at the start, at the end, fade, seed)`: the water a drop left behind, a thin film along the segment, drying over a few seconds;
  - the grid: 48 x 27 tiles over the screen, tile `(tx, ty)` for the point at screen coordinate `(tx + 0.5, ty + 0.5) / (48, 27)`, lists up to 16 entries in 4 texels from index `g = (ty * 48 + tx) * 4`, texel `(g % 256, 11 + g / 256)`: entry `i + 1` is drop `i`, `257 + j` is trail part `j`, 0 ends the list. Drops come first.

The drops: a fresh set when the camera leaves a liquid that leaves drops (about 70 at amount 1, many small and a few large, fewer after a quick dip), each with its own hold on the lens. Gravity along the lens, the air the lens moves through (the view turning, the camera moving across the view, and moving forward spreading them outward; whatever moves it counts, a boat or a horse too, and slow movement for more than its share, while a teleport or another world doesn't) and the jolt of the lens speeding up or slowing down move a drop once they pass its hold, which is larger for smaller drops; a strong jolt (shaking the view) tears large drops off. Moving drops stretch, lose water into trails and beads, merge, and leave the screen at its edges. They dry in a few seconds (thicker liquids' later); molten liquids' drops flake off as they cool.

The values come from the fluid type (Forge's viscosity, density, temperature and light level), its client extension (textures, tint, fog colour and distance) and the user's `config/shaderscompanion/fluids.txt` (one liquid per line, its id then `key=value` settings: `tint`, `fog`, `sight`, `glow`, `heat`, `viscosity`, `waves`, `drops`, `look`; the mod adds a commented line with the values it read for every liquid the file doesn't name yet). A look left at `auto` is molten from 900 kelvin if the liquid gives light (or is called lava, magma or molten), else water-like when translucent, else thick. Config `fluids` turns it off.

## Far terrain

```properties
customTexture.scFarAlbedo = shaderscompanion:far_albedo
customTexture.scFarData = shaderscompanion:far_data
customTexture.scFarDepth = shaderscompanion:far_depth
customTexture.scFarTranslucentAlbedo = shaderscompanion:far_translucent_albedo
customTexture.scFarTranslucentData = shaderscompanion:far_translucent_data
customTexture.scFarInfo = shaderscompanion:far_info
```

The mod's own far terrain (its copy of the world, beyond the chunk terrain out to the player's far range), drawn each frame before the world from the main camera with this frame's projection and view, at the size of Minecraft's main framebuffer (`viewWidth` x `viewHeight`), in two layers: the opaque surfaces, and the nearest translucent surface in front of them (water, stained glass, ice). Drawn only while the pack binds `far_info` (or `far_info_still`) and the player has far terrain on; the info texture says whether this frame's layers were drawn. While the pack binds neither name, the mod shows its far terrain in a debug view of its own over the finished frame (where the screen shows sky), or not at all.

The name the info texture is bound under sets the jitter: with `far_info` the layers are jittered for TAA as Sundial Lite jitters its gbuffers, with `far_info_still` they are not (for a pack without TAA, or with TAA off). For example:

```properties
#ifdef TAA
customTexture.scFarInfo = shaderscompanion:far_info
#else
customTexture.scFarInfo = shaderscompanion:far_info_still
#endif
```

| Texture | Format | Contents |
|---|---|---|
| `far_albedo` | RGBA8 | rgb: the face's average colour (its texture's pixels, tinted by the biome as chunk meshes are), encoded like Minecraft's textures (sRGB). A top face with a plant on it (grass, ferns, flowers, crops: the far terrain draws no plants) is darkened to 0.79 of that (0.59 in linear light, as the plant darkens its block in the chunk terrain), out to 1.25 K blocks (K: the far terrain's level-0 distance, 252 at 1009 pixels high, FOV 90, `farPixelsPerVoxel` 2) and fading out by 2 K, past which the far terrain holds no plants. a: 1 on a surface, 0 where nothing was drawn. |
| `far_data` | RGBA16 | As `cube_data`, read with `uint v = uint(round(x * 65535.0))`. r: the face's normal (world space; axis-aligned for the land, any direction for a distant entity), octahedral, high byte x, low byte y. g: light, high byte block light, low byte sky light (each / 255): the light of the air in front of the face, or the light the block's model is drawn with where that is more (Forge's `forge_data`, a model's `light_emission`, a mod's model code; the mean over the face), each channel by itself, as chunk meshes have it. b: the block's `block.properties` id + 1 (0 for an unlisted block), with the material class bits when the pack reads the material table ("Material classes"). a: the block's own light emission / 15. |
| `far_depth` | RG32F | r: the opaque surface's depth, g: the translucent surface's depth where one lies in front of the opaque one; 1.0 where there is none. Depth is OpenGL's window depth of the point's view-space z (in `gbufferModelView` space, negative in front) under a perspective depth mapping with near N and far F (texel 1 of the info): `0.5 + 0.5 * ((F + N) / (F - N) - 2 F N / ((F - N) * -z))`, below 1 even past F. So the projection that turns it into a position is `gbufferProjection` with `[2].z = -(F + N) / (F - N)` and `[3].z = -2 F N / (F - N)`, and its inverse `gbufferProjectionInverse` with `[2].w = -(F - N) / (2 F N)` and `[3].w = (F + N) / (2 F N)`. |
| `far_translucent_albedo` | RGBA8 | As `far_albedo`; a is the face's coverage (at least 1/255) where the translucent layer has a surface, 0 elsewhere. |
| `far_translucent_data` | RGBA16 | As `far_data`, for the translucent surface. |
| `far_info` | RGBA32F, 12 x 1 | Texels 4 to 11: the far shadow map's (below). Texel 0: `(4242, protocol 1, drawn, frame counter mod 4096)`; drawn is 1 when this frame's layers hold far terrain, 0 otherwise (then the other texels are 0); the frame counter is Oculus's `frameCounter` of this frame. Texel 1: `(N, F, far range, chunk terrain radius)`: the depth mapping's planes, how far the far terrain reaches (blocks from the camera; a pack's fog and far plane), and the radius inside which nothing is drawn (blocks, horizontally and vertically: (render distance - 1) x 16, where Embeddium's chunks still draw). Texel 2: `(projection [0].x, projection [1].y, jitter x, jitter y)`: the projection the layers were drawn with and the jitter added to clip-space x and y (`gl_Position.xy += jitter * gl_Position.w`; 0 with `far_info_still`). Texel 3: `(width, height, 0, 0)` of the layers. |

All layer textures use nearest filtering; read them with `texelFetch` at the pixel, or `textureLod` at its centre.

**Checking the link.** Without the mod Oculus binds Minecraft's 16 x 16 missing texture. Use the layers only when texel 0 is `(4242, 1, 1, ...)` and texel 3 equals the screen size (on the frame of a window resize it doesn't). The layers are 1 x 1 while nothing was drawn yet or far terrain is off, and again after 10 frames in a row without them drawn.

**Jitter** (with `far_info`): `i = frameCounter % 16`, `jitter = vec2(fract(0.5 + i * 0.7548776269) * 2 - 1, fract(0.5 + i * 0.5698402524) * 2 - 1) / vec2(viewWidth, viewHeight)`, Sundial Lite's `taaOffset`. The mod works out Oculus's frame counter before the world is drawn; on the frame Oculus reloads a pack it starts its counter again, and that one frame's layers carry the old counter's jitter (texel 0 shows it).

**The far edge.** With `far_info` (and the player's `farEdgeFade`, on by default), far fragments over the last tenth of the far range are thinned out with a pattern that changes with the frame index, from none at 90% of the range to all at the range, so TAA blends the edge into whatever lies behind it; with `far_info_still` the edge is hard. The depths and the layers agree either way.

**The chunk edge.** Nothing is drawn within the chunk terrain radius of the camera, horizontally (a cylinder, as Embeddium culls sections) and vertically. Embeddium's chunks reach about a chunk farther, so the two overlap by about a chunk; show far terrain only where the chunk terrain drew nothing (its solid depth is 1). Chunks Embeddium hasn't built yet inside that radius aren't covered in protocol 1. In the overlap the far terrain holds thin blocks (snow layers, slabs, fence gaps) as whole voxels, so its depth there can lie up to about a block in front of the chunk terrain's: never compare the two depths to choose between them.

**Distant entities** (4.2.0, Minecraft 1.20.1): players and vehicles beyond the chunk terrain, which a server with the mod tells of, are drawn into the opaque layer too, one surface a pixel. Their texels hold what the land's do: the texture's colour, the normal in any direction, the light where they stand, no block id (`far_data.b` 0), and `far_data.a` 1 where the entity glows. Their depth is their own, though they may stand up to a voxel higher than they are, on the ground as it is drawn there. They are not in the far shadow map, the cube or the mirror views.

**Dimensions**: drawn in every dimension. Where the dimension has sky light and no ceiling (the overworld), caves and closed rooms are left out at every detail level (air the sky doesn't reach counts as solid, so a cave mouth is closed), except the dark middle under a wide roof with open sides, which is drawn as the open space it is (sky light 0), and except seen from inside near the chunk edge: up to about 40 blocks past the chunk terrain radius the caves' own walls are drawn (sky light 0), closed with stone where they go on farther, so a cave that runs out of the chunk terrain shows dark rock; in the Nether and the End every air voxel is dark, so their far terrain keeps its caves and open spaces at every level, the Nether's roof included (its underside from below, its top from above). Far texels there carry sky light 0, as the chunk terrain's do: light them as the dimension's chunk terrain.

**Not drawn:** without OpenGL 4.3, while a Voxy mod is loaded (unless the player sets `farTerrain = companion`), and while the player's far terrain is off (`farStore`, `farTerrain`). The cube and the mirror views draw the far terrain whenever it is on, Voxy or not ("What is drawn in the cube"). The mod doesn't check for Distant Horizons: with it installed, both far terrains are drawn.

### The far shadow map

```properties
customTexture.scFarShadow = shaderscompanion:far_shadow
```

```glsl
uniform sampler2DShadow scFarShadow;
```

The far terrain drawn from the light, depth only, for the far terrain's own shadows past the pack's shadow map. Drawn only while the pack binds `far_shadow` and the far terrain is drawn for it (the pack binds `far_info` or `far_info_still` too); a pack that doesn't bind it costs nothing. The light is the pack's own: the rotation of Oculus's shadow model view (`shadowModelView`: the sun by day, the moon by night, with the pack's `sunPathRotation`), so its shadows fall where the pack's shadow map puts the near ones; nothing is drawn before Oculus's first shadow pass.

`far_shadow` is a `DEPTH_COMPONENT32F` texture of `2N x N` texels (`N` is the player's `farShadowSize`, 2,048 by default): two square cascades side by side, cascade 0 in the left half and cascade 1 in the right half. Each is an orthographic view along the light, centred on the camera: cascade 0 holds 512 blocks around it (in the light's plane), cascade 1 the far range, each with an eighth more as margin. It is set up for a shadow sampler: linear filtering with the comparison on (`GL_COMPARE_REF_TO_TEXTURE`, `GL_LEQUAL`), so one `texture(scFarShadow, vec3(coord, reference))` gives the lit share of the 2 x 2 texels around the coordinate (1 where the reference depth is at or in front of the stored one); read it only through a `sampler2DShadow`.

What it holds: the faces of the far terrain's opaque blocks that look away from the light (back faces), of every far terrain node the main view would draw at this ring choice, and also the nodes inside the chunk terrain's radius (kept for this while the pack binds the map), so the hills around the player shade far terrain too. With back faces a surface lit by the light is never behind a face of its own block, so a small bias is enough, and the chunk terrain's real blocks (a slab, snow, a block the far terrain holds coarser) are still lit when they lie inside the far terrain's voxel. No water, glass or other translucent blocks, and no plants (the far terrain has none).

A cascade is redrawn (at most one a frame) when the camera has moved an eighth of its reach, when the light has turned far enough that the shadow of something 64 blocks high would move half a texel, and when new far terrain meshes arrived (at most every 30 frames for cascade 0, 120 for cascade 1); otherwise it is kept. Its centre is snapped to its texel grid in the light's plane, so a redraw after the camera moved shows the same texels and shadows don't swim.

**The info texture**'s texels 4 to 11:

| Texel | Contents |
|---|---|
| 4 | `(ready, N, depth per block of cascade 0, depth per block of cascade 1)`: ready is 1 when both cascades hold this light's far terrain (0 otherwise, then texels 5 to 11 are 0); depth per block is how much the depth grows per block away from the light (for a bias in blocks). |
| 5, 6, 7 | Cascade 0's rows: for a position `p` in player space (`(gbufferModelViewInverse * viewPos).xyz`, relative to the camera this frame), `u = dot(t5.xyz, p) + t5.w`, `v = dot(t6.xyz, p) + t6.w`, `depth = dot(t7.xyz, p) + t7.w`. `u` and `v` run from 0 to 1 across the cascade; the texture coordinate is `((u + cascade) / 2, v)`; depth is 0 at the light's end. |
| 8, 9, 10 | Cascade 1's rows, the same way. |
| 11 | `(texel size of cascade 0 in blocks, of cascade 1, 0, 0)`. |

The rows are written every frame for this frame's camera, also between redraws. A point lies in a cascade when `u` and `v` are within 0 and 1; use cascade 0 where it does and cascade 1 beyond, and blend over cascade 0's last stretch (its texels are about 8 times finer). A lookup moved out along the surface's normal by a texel or two and toward the light by half a texel (`reference = depth - blocks * depth per block`) shows no acne.

## World clock

Since 4.1.0.

```glsl
uniform float scWorldClock;
```

The world's own time in seconds, for motion every player should see alike, such as clouds drifting: use it in place of `frameTimeCounter`, which counts each player's own time since their game started. A plain uniform the mod registers with Oculus beside `frameTimeCounter`: it takes no texture unit, works in every program, and needs no line in `shaders.properties`.

- Above 0 in a world; 0 without the mod (an unset uniform), so `scWorldClock > 0.0 ? scWorldClock : frameTimeCounter` falls back by itself.
- The game time / 20 (which the server counts and sends to everyone; the server doesn't need the mod), not the time of day: it doesn't stop or jump when someone sleeps or sets the time. Modulo 65536 seconds, so it starts over every 18 hours or so of world time, at the same moment for everyone.
- Smooth from frame to frame: it runs on real time and works off its difference from the game time by running up to twice as fast or standing still, so a slow server doesn't make things twitch. A difference of more than 5 seconds is taken over at once. It stands still while the game is paused.

## Fog

Experimental. Since 4.1.0.

```properties
customTexture.scFogInfo = shaderscompanion:fog_info
customTexture.scFogMap = shaderscompanion:fog_map
customTexture.scFogNear = shaderscompanion:fog_near
customTexture.scFogFlow = shaderscompanion:fog_flow
```
```glsl
uniform sampler2D scFogInfo;
uniform sampler3D scFogMap;
uniform sampler3D scFogNear;
uniform sampler3D scFogFlow;
```

World-space fog: the mod says where fog is in the world, the pack shapes, lights and draws it. Nothing in these textures depends on where the camera stands or looks (only on what is loaded around it), so fog read from them is the same seen from inside a cave and from in front of it. Written only while the pack binds any of them; `fog_near` and `fog_flow` also keep the lattice, and the flow is simulated only while the pack binds `fog_flow` (leave its line out for plain fog). Without the mod Oculus binds Minecraft's 16 x 16 missing texture: check the size and the magic.

Fog is made of **styles**, stacks of up to 6 layers, set in the config. A dimension uses up to 8; its biomes each have one, and where biomes meet, their styles blend.

**`fog_info`** (`RGBA32F`, 24 x 9, `texelFetch`), every frame. Row 0, the head:

| Texel | Values |
|---|---|
| 0 | `(4246 magic, protocol 3, enabled, near width)`: the magic is 0 while the fog isn't kept and for the first moment in a world; enabled is 0 in a dimension without a profile (everything else is 0 then: draw your own fog); near width is `fog_near`'s width in blocks, 0 while there is none. |
| 1 | `(styles, clock, ground wetness, lamp glow)`: how many styles there are; the world clock modulo 4096 seconds; 0 to 1, up within a minute of rain, down over some minutes after it. |
| 2 | `(tint r, g, b, highest over the ground)`: linear, over everything; how far over the ground a layer reaches (add twice the mist's depth of the map), -1e30 without one. |
| 3 | `(map centre x, map centre z, 16, most layers)`: world blocks; blocks per texel of the map; the most layers any style has now. |
| 4 | `(flow's lowest block x, y, z, flow width)`: width 0 while there is no flow. |
| 5 | `(wind x, wind z, flow height, highest altitude)`: the wind in the flow in blocks a second, the profile's up to 5 (a faster one blows as 5 here, and only the layers' drift goes with all of it); the highest world Y a layer counted from altitude reaches, -1e30 without one. |
| 6 | `(cabin x, y, z, yaw)`: the eyes of the rider of a closed vehicle, relative to the camera; the way the vehicle faces, radians, as Minecraft's yaw. |
| 7 | `(cabin half width, half height, half length, 1 or 0)`: no fog within this ellipsoid; the last value is 1 while there is one. |
| 8 | `(rain, thunder, 0, 0)`: the level's own, 0 to 1, whatever the biome at the camera. What falls at a place is the rain times the map's slice 4 there. |

Rows 1 to 8, a style each, its layers side by side, 4 texels a layer, only those with fog at this hour; a layer whose two extinctions are both 0 ends them:

| Texel | Values |
|---|---|
| 0 | `(packed, height, half thickness, extinction where it stays dry)`. Packed, as an integer: bits 0-1 what the height counts from (0 the ground, 1 the world's Y 0, 2 the hollows), bits 2-6 how strictly it gathers where the land collects fog (0 everywhere, 31 only there), bits 7 and up how far from its middle it reaches, in blocks. Height is its middle. For the hollows, height is the share of its fog at this hour (0 to 1; the less, the lower it lies) where its extinction is the larger of the two, in proportion to the extinction elsewhere, and half thickness a factor on the map's depth. Extinction per block, with density, hour and weather in it. |
| 1 | `(tint r, g, b, extinction where it rains or snows)`, the tint linear. A place's extinction lies between the two by the map's slice 4 R. |
| 2 | `(patches 0 to 1, swell in blocks, billow size in blocks, softness of its edges 0 to 1)`. |
| 3 | `(drift x, drift z, number, wind)`: blocks it has drifted, starting over after 384 billows (384 times the billow size), so a pack's noise has to repeat there in x and z; a number of its own, to shift its noise by; how many times the dimension's wind it drifts with. |

**`fog_map`** (`RGBA16F` 3D, 512 x 512 x 5, linear, repeat across): a texel per chunk over 8 km, `texture(scFogMap, vec3(world.xz / 8192.0, (slice + 0.5) / 5.0))`. Slice 0: R the mist's top (world Y, in full), G the ground (world Y, trees looked through), B how much fog the place collects (0 to 1: hollows, lakes and rivers much, flat land a little, ridges and dry biomes none), A its moisture. Slices 1 and 2: the weights of styles 0 to 3 and 4 to 7 there (a biome's density in its own style's, 4 at most). Slice 3: RGB the biomes' tint. Slice 4, what falls there while it rains, from the biomes, softened over about 100 blocks at their borders: R 1 where it rains or snows, 0 where it stays dry (deserts, badlands), G the part of R that is snow, B as R but softened over about 500 blocks (the clouds' cover), A free. Where the land isn't known (past the loaded chunks, without the far store), slice 4 holds the nearest known land's up to about 250 blocks from it, then fades over another 250 to one value, the mean of all known land; while only a few chunks are known, that leans on the camera's biome. From the loaded chunks and, past them, the far store. Read it within about 3.6 km of its centre.

**`uniform float scRainHere`** (a plain uniform beside `scWorldClock`: no texture unit, no line in `shaders.properties`, in every program): how much of the rain falls where the camera is, for what has one weather for the whole picture (the sky's colour, the exposure, drops on the screen). Slice 4 R at the camera, between the four nearest chunks, plus 1: 1 where it stays dry, 2 where all of it falls. 0 while there is no map (no mod, fog off or not bound, a dimension without a profile) or it doesn't hold the land at the camera yet (the first second or so in a world and after a teleport to land that wasn't loaded): `scRainHere >= 1.0 ? wetness * (scRainHere - 1.0) : ` the pack's own. It changes over the 100 blocks of a border, and over half a second when the map itself changes (land becoming known); after a teleport it is the new place's at once, never on the way from the old one's.

**`fog_near`** (`RGBA8` 3D, near width x 128 x near width, linear, repeat): a texel per block, at the block's position modulo the size; it reaches at least 48 blocks from the camera every way (with the lattice at 128). R sky light, G lamp light (the light engine's, over 15), B outside air, A 1 for a block with air in it and 0 for a solid one, whose other channels are 0. Sample it filtered and divide by A: solid blocks then don't count, and since the filter reaches one block, nothing comes through a wall. Outside air is 1 under the open sky (through leaves too) and drops by 1/16 a block along the best open way in; walls, glass, panes, closed doors and trapdoors and liquids stop it. Where that way narrows it is cut as well, by how many blocks wide and high it is there (3 at most each way): an opening of 7 blocks or more (a cave's mouth, a shop's open front) lets all of it in, 2 x 2 blocks 0.72, a door 0.47, a hole of one block 0.31, a window frame a quarter open 0.14, so fog reaches some 11, 7, 5 and 2 blocks through them, and thinly. The quarter-block shapes decide: two that close a place together count as closed, a closed door or a carpet belongs to the side its air is on, and under a hole in a roof the open sky counts as little as the hole lets in. After a change it settles over 24 frames at most per section.

**`fog_flow`** (`RGBA16F` 3D, flow width x 48 x flow width, linear, clamped): the air around the camera simulated as a fluid, a texel per block from the head's lowest block, 30 steps a second. RGB how the air moves apart from the wind (blocks a second), A the fog it carries, which takes the place of the near field's outside air. Solid blocks are 0: divide a filtered sample by `fog_near`'s A at the same point, and fade to the near field over the last 8 blocks before the window's edge. The wind drives it; walls, glass and closed doors stop it, land that isn't loaded is open air to it; players, mobs and vehicles push it and, from 2 blocks a second on, part the fog (the player one looks through, or what it rides, only behind itself). The running rotors of Superb Warfare's helicopters blow air down at up to 8 blocks a second and part the fog there, hovering too: over the ground it runs out to all sides. Where nothing disturbs it, A is the near field's B. Gusts cross the open air every so often, 2 to 4 blocks a second faster than the wind, and blow a tenth of the fog away at most; parted fog closes again in about 14 seconds in the open, 20 indoors. Explosions push the air out of a ball as wide as they are strong (from the explosion packet, and from the game's explosion particles for mods that send their own). It is each player's own.

The profiles: `config/shaderscompanion-fog.json` (styles; per dimension its style, density, height, hours, rain, wind, tint, lamp glow; per biome style, density, tint, moisture; which vehicles are closed). It holds only what differs from the built-in settings, which are in the jar and, with what each does, in `config/shaderscompanion/fog-defaults.json`. It is read again when it changes (and by `/shaderscompanion fog reload`): what `fog_info` holds changes at once, the map's values ease to the new ones as after any change of the land, and the magic stays. A style keeps its place in the rows and the map's weights while the settings change, so a place can have no layers in between. A pack that draws the fog in some dimensions only should say so to its players: a profile can be written for any (ABZA Shader draws it in the overworld and on Eden). `/shaderscompanion fog status` says what the textures hold where you stand (what falls there, outside air, how the air moves), `fog dump` saves the ground map and the rain map as pictures, and `fog flow` shows the air's movement around you in a corner of the screen until you type it again.

**Costs.** Video memory 26 MB (near field 8 MB and 8 MB for its passages, map 10 MB), 2 MB for the lattice's air flags, and 17 MB more with the flow. The near field's passes took 0.15 ms of GPU time for 48 sections, the most a frame does, only while something changed or the camera crossed into new sections, and their passages, once after a change, 0.1 ms. A step of the flow took 0.25 ms (RTX 5050).

## Clouds

Experimental. Since 4.1.0.

```properties
customTexture.scCloudsInfo = shaderscompanion:clouds_info
customTexture.scCloudsMap = shaderscompanion:clouds_map
customTexture.scCloudsNoise = shaderscompanion:clouds_noise
customTexture.scCloudsShape = shaderscompanion:clouds_shape
customTexture.scCloudsDetail = shaderscompanion:clouds_detail
customTexture.scCloudsDisturb = shaderscompanion:clouds_disturb
```

```glsl
uniform sampler2D scCloudsInfo;
uniform sampler2D scCloudsMap;
uniform sampler2D scCloudsNoise;
uniform sampler3D scCloudsShape;
uniform sampler3D scCloudsDetail;
uniform sampler3D scCloudsDisturb;
```

Companion clouds: the mod keeps the cloud field and the pack marches and lights it. The mod says where clouds are and of which kind (a climate map per dimension and biome from `config/shaderscompanion-clouds.json`), how they move (a wind clocked by the world's game time, so for players with the same settings they are at the same place at the same moment; how cloudy it is there can differ on a server, see `clouds_map`), what entities carved out of them, and gives the noise their shapes are made of; it never lights a cloud. The three 3D textures are bound as 3D textures (the mod hands them to Oculus itself). All six are written only while the pack binds any of them; a pack without the lines (or with them behind an option that is off) costs nothing. Without the mod, Oculus binds Minecraft's 16 x 16 missing texture: check the magic.

**Spaces.** World space is block coordinates (`cameraPosition + playerPos`). Cloud space is world space moved back by the wind: `cloud = vec3(world.x - t1.x, world.y, world.z - t1.y)`. What moves with the wind (the noise, the wakes) is in cloud space; the climate map is in world space (biomes stay where they are). Heights are world Y in both, as blocks are placed, so a mountain at y 260 reaches into a layer based at 200.

**`clouds_info`** (`RGBA32F`, 8 x 1, `texelFetch` row 0), written every frame:

| Texel | Contents |
| --- | --- |
| 0 | `(4245 magic, protocol 1, enabled, 32)`: enabled is 1 when this dimension has a profile, 0 when it is left to the pack (its own clouds or none); 32 is the map's texel size in blocks. The magic is 0 while the clouds aren't kept (the mod or its `clouds` setting off, no world, the pack not reading them, and for a second or two after the pack first binds them, while the noise is made and uploaded): draw your own clouds then. With magic 0 or enabled 0 the texels below are 0. |
| 1 | `(wind offset x, wind offset z, clock, rain)`: how far cloud space has moved, in blocks, `velocity * seconds` wrapped to 0 .. 65536 (every noise period divides 65536, so the wrap doesn't show); clock is the world clock (above) modulo 4096; rain is the level's rain strength 0 to 1. |
| 2 | `(layer base Y, layer top Y, coverage add -1 .. 1, density scale 0 .. 8)`. |
| 3 | `(shape period, detail period, 2D noise period, detail erosion strength 0 .. 4)`: blocks per texture period, 1024, 128 and 8192 at the profile's `size` 1, times `size`, rounded so that 65536 is a whole number of periods. Sample `texture(scCloudsShape, cloud / t3.x)`, `texture(scCloudsDetail, cloud / t3.y)`, `texture(scCloudsNoise, cloud.xz / t3.z)`; a whole multiple of a frequency stays seamless too. |
| 4 | `(scatter tint r, g, b (linear), ambient strength)`: the profile's colour, or where biome rules give colours, those rules' colours blended around the camera (over the blend radius, eased over about a second). |
| 5 | `(phase forward g, phase back g, forward/back blend, powder strength)`. |
| 6 | `(wake window centre x, y, z in cloud space, 2)`: the wakes' window is the centre plus or minus 128, 64 and 128 blocks, texels of 2 blocks. Its x and z follow the camera; its y follows the camera's but stays inside base - 8 to top + 8 as far as the window's 128 blocks allow (the middle of the layer when it is taller). |
| 7 | `(heal seconds, thunder 0 .. 1, map window centre x, map window centre z)`: the map's centre in world blocks. |

The profile's values, per dimension (`config/shaderscompanion-clouds.json`, which holds only what differs from the built-in settings; those are in the jar and, with what each does, in `config/shaderscompanion/clouds-defaults.json`; read again when the file changes and by `/shaderscompanion clouds reload`, and shown at once): the overworld's layer is 200 to 520, size 2 (shape, detail and 2D noise periods 2048, 256 and 16384 blocks), wind 4 blocks a second toward heading 60 (heading 0 is north, -Z; 90 east, +X), phase 0.8, -0.3, blend 0.5, powder 1, ambient 1, white, heal 40 (10 at least); ABZA's Eden the same with coverage 0.1 and wind 3 toward 200. Every other dimension has enabled 0 unless the file names it.

**`clouds_map`** (`RGBA8`, 512 x 512, linear filtering, repeat): the climate in world space, a texel per 32-block column, `texture(scCloudsMap, world.xz / 16384.0)` (the window follows the camera without moving data, as the rain cover's). The window is 32 x 32 tiles of 512 blocks around the tile corner nearest the camera (t7 z, w), so it reaches 8 km each way; past about 7 km from its centre fade to a climate of your own (texels near the window's edge may still hold columns from its other side, 16 km away; the profile's default climate isn't in the info).

- R coverage 0 to 1 (the biome's; add t2 z yourself), G type (0 stratus, 0.5 cumulus, 1 cumulonimbus), B density multiplier / 2 (0.5 is 1 x), A storm darkness 0 to 1.
- Biomes are sampled on a grid of 32 blocks for a blend radius under 128, 64 under 256, else 128 (the default blend radius is 384), at the layer's base height (clamped to the build height, so mountains and caves don't change the climate), blurred with a Gaussian of sigma half the blend radius and interpolated to the texels. In singleplayer they come from the integrated server's biome source for any column (its climate noise; no chunk is generated); on a server from the loaded chunks, out to 4 km from what the far store holds of the land (what the player has seen before, and what the server shares, `farShare`), and the profile's `default` climate elsewhere. So on a server the cover above a place is the same for players who both know its biome, which those near each other do, and can differ far off, over land only one of them has seen; a player who hosts the world knows every biome.
- A biome takes the first biome rule that matches it (ids, `#tags`, `namespace:*`) for what the rule sets (coverage, type, density, storm; a rule's colour goes to t4) and its own climate for the rest: coverage `(0.1 + 0.6 * downfall)`, halved for biomes without rain or snow; type `0.15 + 0.45 * w + 0.4 * w * downfall` with `w = clamp((temperature - 0.15) / 0.85, 0, 1)`; density 1; storm 0. So modded biomes work without rules.
- Storm darkness is the rule's storm plus, where the biome has rain or snow, 0.3 times the rain level and 0.3 times the thunder level, each rounded to quarters.
- Updates: tiles entering the window are worked out on the mod's worker, nearest first, and uploaded as 16 x 16 rectangles (at most 32 a frame). The whole map starts over (every texel the default climate, then the tiles again) for a new dimension or when the pack binds the textures again after not reading them; every tile is worked out again, and stays as it was until then, when the settings change or the rain or thunder level passes a quarter step (the biomes sampled so far are kept); in multiplayer the tiles around newly read chunks. A full fill took 1.8 seconds in the dev client (0.25 s of the worker's time, 18,500 biome samples).

**Noise.** Generated once per game on the mod's worker from a fixed seed (the same in every game; about 0.4 to 0.9 seconds on 12 threads), then uploaded over about 20 frames; the magic stays 0 until it is all there. Every texture tiles seamlessly (the Perlin lattice and the Worley cells wrap modulo their counts). Worley is used inverted, `1 - F1` with F1 the distance to the nearest of one feature point per cell, in cell sizes, clamped to 0 to 1; a Worley fBm is three octaves, each with twice as many cells, weighted 0.625, 0.25 and 0.125, except where the third would have fewer than two texels a cell: then two, weighted 0.75 and 0.25. Perlin-Worley is `remap(perlin, worley - 1, 1, 0, 1)` (`remap(v, a, b, c, d) = c + (v - a) / (b - a) * (d - c)`) with the Perlin fBm (three octaves, half the amplitude each) stretched to 0 to 1 first. Each channel is then stretched to the whole 0 to 255 range by its own minimum and maximum (the log has the raw ranges).

- `clouds_noise` (`RGBA8` 2D, 512 x 512, linear, repeat), cloud space, period t3 z: R coverage noise, Perlin-Worley from 8 Perlin cells and Worley from 8, 16, 32 cells; G a second field, independent, from 4 Perlin cells and 4, 8, 16 Worley cells; B, A the curl `(d/dz, -d/dx)` of a smooth two-octave Perlin fBm from 4 cells, `(value - 127.5) / 127.5` from -1 to 1 (0.5 is 0), both scaled by the same factor (the largest magnitude), so directions hold.
- `clouds_shape` (`RGBA8` 3D, 128 x 128 x 128, linear, repeat, 8 mip levels, trilinear), period t3 x on every axis: R Perlin-Worley from 8 Perlin cells and Worley from 4, 8, 16 cells; G Worley fBm from 8, 16, 32 cells; B 16, 32, 64; A 32, 64 (two octaves).
- `clouds_detail` (`RGBA8` 3D, 32 x 32 x 32, linear, repeat, 6 mip levels), period t3 y: R Worley fBm from 2, 4, 8 cells; G 4, 8, 16; B 8, 16 (two octaves); A 0 (spare).

**`clouds_disturb`** (`RG16F` 3D, 128 x 64 x 128, linear, repeat): what entities carved, in cloud space. A texel is `floor(cloud / 2)` modulo the size: sample `texture(scCloudsDisturb, cloud / vec3(256.0, 128.0, 256.0))`, and only inside the window (t6); outside it nothing is carved. R is how much was carved (0 to 1), G the clock when it was carved (t1 z then; rounded down to a half float, so up to 2 seconds early). Remove `R * clamp(1 - age / heal, 0, 1)` of the density, `age = mod(t1.z - G + 4100, 4096) - 4` (an age just below 0 stays just below 0 instead of turning into a whole turn of the clock): wakes drift with the cloud they cut and heal by themselves; the mod writes a texel only when it is carved again.

- Each client tick, every entity whose box reaches into base - 8 to top + 8 (spectators aside) carves a capsule from where its box's centre was last tick to where it is now, each in the cloud space of its moment, radius `max(width, height) * 0.75 + 1` blocks plus 0.05 times its speed in blocks a second (a player flying at 25 blocks a second: 3.6 blocks): fully carved within half the radius, a smoothstep to nothing at the radius. Uncarved texels up to 3.5 blocks past the edge take the time too (R 0), so filtering between them and the carved ones keeps the edge soft. A texel keeps the stronger of what is left of its old carving and the new one. A move over 16 blocks in a tick is a teleport: only its end is carved, and after a stretch without client ticks (a freeze, a shader reload) only the last tick's way. Of more than 96 entities in the layer, the 96 that show most from the camera carve. The profile's `interact: false` carves nothing.
- Cleared: the slabs that enter the window as it moves (with the camera and the wind), what has healed for 2 seconds (within some 15 seconds; else a wake would come back when the clock wraps), and everything on a wind wrap, another wind in the settings, a new dimension or a jump in the game time (back, or by more than 10 minutes). What changed is uploaded on the next frames.

**Costs and memory.** Video memory about 16 MB: the shape 9.6 MB with its mips, the wakes 4 MB, the map and the 2D noise 1 MB each, the detail 0.15 MB. On the heap 5 MB (copies of the wakes and the map), and about 45 MB for a moment while the noise is made. The render thread spent about 0.03 ms a frame on the clouds in the dev client (the info texture, the map's uploads, the wakes' boxes), the wakes about 0.01 ms a client tick with the camera flying through the layer.

## Heat

Since 4.2.0, on Minecraft 1.20.1.

```properties
customTexture.scHeatInfo = shaderscompanion:heat_info
customTexture.scHeatField = shaderscompanion:heat_field
```

```glsl
uniform sampler2D scHeatInfo;
uniform sampler3D scHeatField;
```

Hot air, for a pack that bends the picture where it rises. The mod works out where it is and how hot; how it looks is the pack's.

**`heat_info`** (`RGBA32F`, 4 x 1, `texelFetch`):

- texel 0: `(4247, protocol 1, W, H)`: the field's width and height in blocks. Magic 0 while the heat isn't kept; without the mod the texture has another size: check it first.
- texel 1: `xyz` the lowest block of the box that holds hot air, counted from the camera's block (the floor of its position); `w` the strength of what is in the field, 0 while there is no hot block near: then don't read the field.
- texel 2: `xyz` the block past the box's highest, counted the same way; `w` how hot the ground under the open sky is, 0 to 1.
- texel 3: `xy` the wind along x and z in blocks a second, `z` how hot the air is everywhere (the Nether), 0 to 1, `w` a clock in seconds that runs with the world and starts over after 4096.

All three strengths carry Minecraft's Distortion Effects setting: at 0 nothing may be bent.

**`heat_field`** (`R16F`, `W x H x W`, linear, repeating): the heat of the air in the block at world position `(x, y, z)`, at texel `(x & (W - 1), y & (H - 1), z & (W - 1))`: 0 for air like the air around it, 1 right over lava. Sample it at `position / (W, H, W)`, only inside the box, and fade it out before the box ends and before about 47 blocks from the camera, where the window can end.

The field is simulated 20 times a second from the blocks in the [lattice](#lattice) (binding it keeps the lattice too): a block heats the air over it most, less the air beside and under it; hot air rises, mixes with the air beside it and cools. Walls, glass and closed doors stop it, so it gathers under ceilings and leaves by openings. The wind leans it and rain cools it under the open sky. The air over a lake of lava stays hot much higher than over one block. It needs OpenGL 4.4 and costs nothing while no hot block is near.

**Hot blocks.** Lava and other liquids by their temperature (from 340 kelvin on), fire, lit campfires and furnaces, magma, and running machines of Mekanism, Mekanism Generators, Cold Sweat, Ad Astra and Create. Mekanism's fission and fusion reactors and boiler heat the air around them while they run. Then the blocks Cold Sweat's settings call hot, and the user's `config/shaderscompanion/heat.txt`, whose lines win: how hot from 0 to 1, then block ids, ids with `*` or `#tags`, each with `[name=value]` for one state (`0.5 somemod:boiler[lit=true]`).

**Hot places.** The ground under the open sky is hot by Cold Sweat's temperature of the biome at this hour or the planet's of Ad Astra, whichever is higher (from 30 degrees Celsius on, fully from 45), else in hot biomes; by day, less after rain, not over the sea, and by night only from 55 degrees on. In a world with a ceiling (the Nether) the air is hot everywhere instead. There is none in Ad Astra's orbits, which have no air.

Config `heat` turns it off.

## Lamps

Since 4.5.0, on Minecraft 1.20.1.

```properties
customTexture.scLampsInfo = shaderscompanion:lamps_info
customTexture.scLampsShadow = shaderscompanion:lamps_shadow
```

```glsl
uniform sampler2D scLampsInfo;
uniform sampler2D scLampsShadow;
```

Up to four lights, each with a place, a direction and a shadow map, for a pack to light the world with: the beams of flashlights and gun lights in players' hands, the muzzle flashes of TaCZ's guns, which shine all round, and what [other mods hand over](#lights-from-other-mods). They are this frame's, not the last one's. While none shines nothing is drawn, and the shadow maps' memory is freed.

**`lamps_info`** (`RGBA32F`, 5 x 5, `texelFetch`). Row 0:

- texel 0: `(4248, protocol 1, lamps, N)`: how many lamps shine, 0 to 4, and the pixels along a side of a shadow map (1024). Magic 0 while the lamps aren't kept; without the mod the texture has another size: check it first.
- texel 1: `x` how many shadow maps lie side by side in `lamps_shadow`, 1 or 2; `y` 1 while the beams' maps come from the shadow pass (`lamps_through`, below), else 0; `z` 1 while `lamps_solid` (below) is there, else 0.

Row 1 to 4, a lamp each; the player's own come first:

- texel 0: `xyz` its place relative to the camera, in blocks; `w` its reach in blocks, past which it gives no light.
- texel 1: `xyz` the way it shines, one long; `w` the cosine of the angle from the beam's middle to its edge.
- texel 2: `rgb` its colour times its strength, linear; 1 is a normal lamp. It rises and falls over 0.2 seconds as a lamp comes in or gives way to another. `w` the cosine of the angle to where the beam begins to fade.
- texel 3: `xyz` the direction along the shadow map's x, divided by the tangent of the map's half angle; `w` 1 if the player holds it before their own eyes, else 0. What is drawn as their hand isn't where the hand is in the world, so such a lamp shouldn't light it.
- texel 4: `xyz` the same along the map's y; `w` that tangent.

A lamp that shines all round has no direction (texel 1 is `(0, 0, 0, -1)`) and -1 for the second cosine, so the arithmetic for a beam's edge gives 1 everywhere if it guards its division. Its texel 3 is `x` 1 for a flash, a light that is there for a moment alone and comes without a fade, and `w` as above; texel 4 has only `w`, the tangent for its shadow map's faces.

How bright a lamp is and how it fades with the distance is the pack's.

**`lamps_shadow`** (16-bit depth, nearest, no comparison): the depth of what each lamp's light meets first, as the distance along the lamp's direction over its reach; 1 where there is nothing. The map of lamp `i` (0 to 3) starts at texel `ivec2(i % side, i / side) * N`. For a point `p` relative to the lamp:

```glsl
float along = dot(p, way);                                          // texel 1
vec2 coord = vec2(dot(p, right), dot(p, up)) / along * 0.5 + 0.5;   // texels 3 and 4: 0 to 1 within the lamp's map
bool lit = along / reach <= texelFetch(scLampsShadow, tile + ivec2(coord * N), 0).r + bias;
```

The map of a lamp that shines all round holds six faces of 512 x 341 texels, which look along x, -x (beside it), y, -y (above them), z and -z. A point lies on the face of its largest coordinate; the other two are its place there, `z` and `y` on the first two, `x` and `z` on the next, `x` and `y` on the last. Each face shows 3 texels more than its share, for a filter:

```glsl
vec3 away = abs(p);
int axis = away.x >= away.y && away.x >= away.z ? 0 : away.y >= away.z ? 1 : 2;
float along = away[axis];
vec2 across = axis == 0 ? p.zy : axis == 1 ? p.xz : p.xy;
vec2 coord = across / (along * tangent) * 0.5 + 0.5;                // texel 4, w
ivec2 face = ivec2(p[axis] < 0.0 ? 512 : 0, axis * 341);
bool lit = along / reach <= texelFetch(scLampsShadow, tile + face + ivec2(coord * vec2(512, 341)), 0).r + bias;
```

Blocks, mobs, other players and block entities (those within `lightsBlockEntityDistance` of the camera, 64 blocks) are in it, but no water or glass, whose light passes. A mob too far away for the game to draw (its size and the video settings' Entity Distance say when) isn't. Mobs are a frame old and count from 0.8 blocks before the lamp, so that its holder and the gun beside it cast no shadow. What faces the lamp on a mob is put 0.3 blocks behind itself: a walking mob would shade its own front otherwise. Lift the point off its surface by about two texels (`2.0 * along * tangent / N` blocks each).

**`lamps_solid`** (format, size, tiles and values as `lamps_shadow`): the same maps without plants, since 4.6.0. In `lamps_shadow` plants find each other, so each bears the outlines of those before it. A pack that asks `lamps_solid` for the light on plants, and `lamps_shadow` for the light on all else, has the shadow of grass on the ground, on walls and on mobs, and none on other plants. The mod makes it only while a pack names it, for lamps that shine one way; the tile of one that shines all round holds nothing.

- The mod finds plants by itself, those of any mod, without a list: what is drawn cut out and has no collision, and what Minecraft's classes and tags say is a plant. What has collision and only sounds or is named like one counts if it is drawn cut out. That takes torches and rails too: thin things, which then neither shade grass nor are shaded by it.
- Leaves, azaleas, mangrove roots and blocks whose collision fills a whole side (cubes, slabs, layers) are no plants: they are in both maps.
- While a pack names `lamps_solid`, plants that its `block.properties` doesn't list come with the id **8211** in place of -1: in `mc_Entity.x`, `blockEntityId`, `currentRenderedItemId` (there in place of 0), and as 8212 in `cube_data.b` and `mirror_data.b`. It means "not listed, but a plant": treat it as -1 in all but the light and the shadows of the lamps, and list no block under it. The far terrain and the lattice have these blocks as not listed.
- Plants the pack lists keep their ids, and so do those a table or a rule gives a material class. A class that the mod worked out itself, and the id 16384 of blocks that give no light, give way to 8211.
- Where the mod draws the maps itself, whatever shares a listed id with a plant is left out too, unless a full cube has that id as well.

**`lamps_through`** (`RGBA16UI`, as large as `lamps_shadow`), for packs that want beams to behave like the sun. While a pack names it, the maps of lamps that shine one way are drawn on 1.20.1 in Oculus's shadow pass, by the pack's own shadow program, right before the sun's: plants sway in them, and glass, water and other mods' blocks are what they are in the sun's shadow map. Lamps that shine all round are drawn as before. The pack has to take part:

- `shadow.enabled = true` in shaders.properties, or there is no shadow pass in worlds where no program reads the shadow map. In a world without a sky the pass is left out while no beam shines, unless the shadow program writes images.
- The shadow program runs once for each beam and then for the sun. It knows a beam by its projection, which has a perspective: `gl_ProjectionMatrix[2][3]` is -1, and 0 for the sun. Every uniform holds the sun's throughout, `shadowModelView` too. `gl_ModelViewMatrix` and `gl_ProjectionMatrix` are the beam's, but the projection's last column has the camera's place as the lamp sees it in its `x`, `y` and `w`, so leave those out: `clip = vec4(P[0][0] * v.x, P[1][1] * v.y, P[2][2] * v.z + P[3][2], -v.z)`. Blocks come relative to the camera, as for the sun.
- It draws into the corner of the shadow map that is `min(resolution, 2048)` pixels wide, in this layout: what is solid in the upper right quarter, glass in the upper left, water in the lower right, and in the lower left plants, if it wants them left out of `lamps_solid`. In colour 0 it writes black for the player's own model and white for all else that is solid and for plants, the root of the light that comes through glass, and in red the root of the light that water's waves gather.
- For everything but blocks clip distance 0 is on: `gl_ClipDistance[0] = clip.w - 0.8` leaves out the holder's hand and the gun beside the lamp.

Then `lamps_solid` is the upper right quarter and `lamps_shadow` the nearer of that and the lower left one. Which blocks are plants is up to the pack here. Both have 0 in a beam's lowest bit where the player's own model stands, 1 elsewhere, and a texel of `lamps_through` is `x` the distance of the glass before it, as `lamps_shadow` has it (65535: none), `y` its red and green in 8 bits each, `z` the distance of the water, `w` the glass' blue and the water's red. Whom the camera looks through casts no shadow in the light they hold; in others' beams they do. If the pass doesn't run (shadow distance 0) or fails, the beams are drawn as without this texture, and texel 1 `y` of the head is 0: `lamps_through` holds nothing then.

Config `lights` turns the lamps off.

### The lights file

`config/shaderscompanion-lights.json` says which items and which of TaCZ's attachments shine while a player holds them, how, and what light the shots of TaCZ's guns give. The mod names no item and no attachment itself; every gun's shots shine with its built-in light `muzzle`. It is read again when it is saved; `config/shaderscompanion/lights-defaults.json` explains every setting.

```json
{
  "format": 1,
  "lights": {
    "handheld": { "shape": "cone", "angle": 25, "core": 12, "reach": 32, "color": "#FFF2BF", "strength": 1.0 },
    "small": { "shape": "point", "reach": 12, "color": "#FFC27A", "strength": 1.0 }
  },
  "items": { "somemod:flashlight": "handheld" },
  "taczAttachments": { "somepack:weapon_light": "weapon" },
  "taczMuzzleFlashes": { "somepack:pocket_pistol": "small", "somepack:air_rifle": "none" }
}
```

- An item shines in either hand, from the hand along the look.
- An attachment shines in the laser slot of the gun in the main hand, from the `laser_beam` bone of its model along the bone's -Z, or from the gun's muzzle if it shows none. With TaCZ 1.2 that holds for the gun before the player's own eyes and for lenses alone: guns seen from outside, and guns without a lens, shine from beside the hand.
- A shot shines for 0.08 seconds from the gun's muzzle, where TaCZ shows a muzzle flash: not from a silenced gun, nor from one whose display file has no `muzzle_flash`. The flash's `scale` makes the light stronger or weaker (0.6 to 1.6 times). `"*"` stands for every gun that isn't named. With TaCZ 1.2 the light comes from beside the hand instead of the muzzle.
- `point` shines all round, `cone` one way. A flash is always drawn all round, whatever its light's shape. A light with strength 0 is off.
- Every player's lamps are seen, as the game tells everyone what the others hold. The server needs nothing.

### Lights from other mods

`com.rinkynooble.shaderscompanion.api.ShadersCompanionLights`, on the client. Register a source once; it is asked each frame, on the render thread, before the world is drawn:

```java
ShadersCompanionLights.register("mymod:lamps", partialTick -> List.of(
        ShadersCompanionLights.cone("mymod:lamps/1", x, y, z, dirX, dirY, dirZ, 25, 12, 32, 0xFFF2BF, 1)));
```

The arguments of `cone`: an id that stays the same from frame to frame, the place in the world, the direction, the angle and the core in degrees, the reach in blocks, the colour and the strength. A light that isn't in the list is off. `point` makes a light that shines all round; its shadows are drawn to six sides, so keep its reach short (64 blocks at most). A source that throws is left out until the next world. Of more than four lamps the player's own come first, then the strongest and nearest.

What lights up for a moment, such as a shot or an explosion, is handed over once and fades by itself:

```java
ShadersCompanionLights.flash(x, y, z, 28, 0xFFC27A, 2, 0.08);
```

That is the place, the reach, the colour, the strength and the seconds until it is dark. At most two flashes are drawn at once, the player's own first; where four lamps shine already, the least of them make room, unless the flash is so far away that it counts less than a tenth of such a lamp.

## Versions

The protocols and textures are the same on every Minecraft version the mod runs on. The versions other than 1.20.1 went from 3.0.4 to 4.1.0 and have all that 3.1.0, 4.0.0 and 4.1.0 changed. The protocol number goes up whenever a texture's layout or meaning changes; a pack should check it. What a release changed for packs:

| Version | Change |
|---|---|
| 4.6.0 (1.20.1) | New: `lamps_through`, with the beams' maps from the shadow pass; `lamps_solid`, the beams' maps without plants, and with it the id 8211 for plants the pack doesn't list |
| 4.5.0 (1.20.1) | New: `lamps_*` |
| 4.3.0 (1.20.1) | New: `mirror_blocks`, material class 22 (`mirror`). The light in `far_data`, and that of the far terrain in the cube and mirror views, is the light the block's model is drawn with where that is more than the light in front of the face |
| 4.2.0 (1.20.1) | New: `heat_*` |
| 4.1.0 | New: `fog_*` (protocol 3; 1 and 2 were in test builds only), `clouds_*`, `scWorldClock`, `scRainHere`. `lattice_cells` has a second channel, the block colours, which `lattice_info` texel 5 names; the first channel and the protocol are as before. The mirror textures hold a tile for each plane mirrored now, not for each the pack asks for, so their size changes while the game runs; a plane's tile is where its info row says, as before. `rain_cover` is 1 x 1 while it isn't written. Hurt mobs' red and the white flash, and the patterns of banners and shields, are in the views' albedo |
| 4.0.0 (1.20.1) | `SC_LOD` in the reference functions is a reserved constant, so packs that name it still compile, and `sc_decode` has no `0xC000` branch. Textures the pack can't be reading go back to 1 x 1: the mirror view's while it is off or not bound, the far layers and the far shadow map after 10 frames in a row without far terrain drawn on screen, the lattice's while it is unlinked (magic 0) |
| 3.1.0 (1.20.1) | New: `fluid_table` |
| 3.0.0 | New: `far_*`. The cube and the mirror views hold the mod's far terrain in place of Distant Horizons' LODs: its texels are blocks (`cube_data.b` 1 to 32767), the `0xC000` range is no longer written, and texel 7 w of `cube_info` and `mirror_info` is that terrain's range in the views |
| 2.0.0 | New: `lattice_*`, `material_table`. Mirror view protocol 3: up to four planes at once, as many as the name `mirror_info` is bound under asks for, a tile per plane in the textures and a row per plane in `mirror_info`, with the tile's corner in texel 8 |
| 0.9.3 | `mirror_info` texel 8: how far a newly mirrored plane has faded in |
| 0.9.1 | New: `rain_cover` |
| 0.9.0 | New: `mirror_behind_*` |
| 0.7.0 | Mirror view protocol 2: only the mirror's part of the view is drawn, -1 in the distance texture elsewhere; the view's size can change (`mirrorLod`) |
| 0.4.0 | New: `mirror_*`, mirror view protocol 1 |
| 0.3.0 | Cube protocol 2: `cube_data.b` tells blocks and entities apart, `cube_data.a` marks glowing entity layers |
| 0.1.0 | Cube protocol 1: terrain only |

Everything else a release changed is in [the changelog](curseforge/changelog.md).
