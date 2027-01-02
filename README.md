# Snow

A quiet Minecraft mood mod built to invoke sadness. Snow does not add content;
it changes how the game feels around you.

## First feature: a snowy home screen

The main menu's panorama is replaced by a real-time winter scene: white
undulating terrain, a lone leafless tree in the fog, and heavy falling snow,
with a slow camera sway instead of the vanilla spin. The vanilla logo, splash
text and buttons stay exactly as they are.

The scene is not an image or a video: it is generated geometry, projected on the
CPU into the GUI and drawn back-to-front each frame. No OpenGL projection,
depth or culling state is modified, so nothing can leak into the rest of the
menu.

## Home screen

The title screen shows the real Minecraft world: a copy of the world is opened
in the background through the normal singleplayer loader (`saves/snow-menu-world`)
and the title screen is put back on top, so the game's own renderer draws the
real terrain, weather, time of day and trees at the saved player position -
forever, with nothing to loop. The player stands where the save left him and
the HUD is hidden.

One-time setup: open `snow-menu-world` once in Singleplayer so 1.20.1 upgrades
the 1.12.2-format copy (the original world is never touched). After that the
menu opens it automatically on every launch.

If the world is missing or fails to load, Snow falls back to a terrain map
(height + colour per column, extracted from the same world by
`tools/extract_menu_world.py`, parsed by `core/WorldMap`) drawn with the CPU
projection, and finally to the procedural winter scene.

## Installed jars

Base: `~/Library/Application Support/PrismLauncher/instances/`

| Instance | Jar |
|---|---|
| `1.20.1 forge` | `minecraft/mods/snow-1.20.1-forge-1.0.0.jar` (this mod) |
| `1.12.2(4)` | `minecraft/mods/viewrecorder-1.12.2-forge-1.0.0.jar` (ViewRecorder, captures the footage) |

## Menu world rules (1.20.1-forge)

The menu world is a separate disposable copy of a saved world
(`saves/snow-menu-world`, reset from `config/snow-client.json`'s
`menuWorldSource` on every title screen). It has exactly one rule of its own,
applied only to that save on this client's integrated server:

- **Snow weather only** (`com.snow.menu.MenuWorldRules`): rain is kept on so it
  snows in the cold-biome copy, without thunder. Nothing else is changed - no
  time of day, biomes, blocks, mobs or snow layers/blocks are touched, and no
  snow accumulation exists.

Existing saves (and the menu world) are untouched: they keep their own generator and
rules. Newly created worlds default to the Snow world preset described below; the vanilla
`minecraft:normal` preset is not replaced, so switching the world type on the Create World
screen still gives a normal vanilla world.

The **day counter** (`Day N`, first day = day 1) renders in the top right corner
in-game.

Diagnostic: `MenuWorldRules` (menu world only) keeps rain on. `WorldTimeTraceMixin` logs any `ServerLevel.setDayTime` or
`setWeatherParameters` call with its caller and a count (first hit, then every
100th) so a day/night flicker can be traced in `logs/latest.log`; remove it once
confirmed unnecessary.

## Custom world generation (1.20.1-forge)

A new world created from **Create New World** defaults to our own world preset
(`snow:snowy_wilderness`), marked per world in `data/snow_world.dat`. Everything in this
section only runs for worlds carrying that marker - the menu world and existing saves are
never affected.

### Terrain (`data/snow/worldgen/`)

Regenerate the JSON files with `python3 tools/make_snow_worldgen.py`.

- **World preset** `snow:snowy_wilderness`: custom overworld generator + vanilla nether/end.
  Selected as the default for fresh Create World screens by `CreateWorldScreenMixin` (redirects
  the preset key passed by `openFresh`; on `init` it re-applies the UI state's world type so
  the preset's dimensions are used). Also added to the normal world-type list via
  `data/minecraft/tags/worldgen/world_preset/normal.json` (`replace: false`).
- **Noise settings** `snow:snowy_wilderness`: gentle big fields (2D noise + vertical gradient,
  surface around y 65-82), **no caves** (no 3D noise, no carvers, no cave features), **no open
  water** (`default_fluid: air`, `aquifers_enabled: false`), ore veins off, mob generation off.
  Surface rule: bedrock floor, grass block top, 2-4 dirt below, then stone; a **vanilla
  deepslate layer** replaces stone with `deepslate` below y=0 with the random deepslate/stone
  transition from y=0..8 (same `vertical_gradient` rule as vanilla overworld).
- **Underground ores**: every Snow biome lists the standard vanilla overworld
  `UNDERGROUND_ORES` placed features at feature step 6: dirt, gravel, granite, diorite,
  andesite, tuff, coal (upper/lower), iron (upper/middle/small), gold, redstone, diamond
  (normal/large/buried), lapis, copper, plus emerald ore. Their vanilla configured features
  already target both `stone_ore_replaceables` and `deepslate_ore_replaceables`, so
  deepslate coal/iron/copper/gold/redstone/lapis/diamond/emerald ores generate in the
  deepslate layer automatically. All three biomes use the identical ore list and order.
- **Biomes** (only these three; placed by our own `snow:forest_patch` BiomeSource
  `SnowForestBiomeSource`, which reads the humidity `vegetation` noise nudged by the `weirdness`
  noise so fields, forest and a dense old-growth spruce core form large organic patches).
  **Small forest islands in broad open snow plains**: the `vegetation` noise `xz_scale` is
  **0.45** (was 0.20), so forest patches are ~2.25x smaller across (~5x smaller in area) than
  the previous pass; thresholds are fields **< 0.20**, forest **0.20..0.42** and dense
  old-growth **> 0.42** with edge roughness 0.13. Open snow fields are now the connected
  majority of the world, with smaller scattered spruce/pine forest islands and smaller dense
  old-growth cores. Height noise scales stay broad (continentalness 0.45, erosion 0.8, ridge 1.3). It is a
  custom BiomeSource rather than a `multi_noise` explicit list because vanilla treats explicit
  multi-noise lists as experimental and shows the "Experimental Features" screen on world
  creation.
  - `snow:snow_fields` - broad connected open snow fields (majority of the world) with rare lone
    spruces (`spruce_field_trees`, 90% empty chunks, 10% one vanilla-height spruce).
  - `snow:spruce_forest` - smaller scattered mixed spruce/pine forest patches
    (`spruce_forest_trees`, reduced to 5/6/7 attempts per chunk, weighted average 6).
  - `snow:dense_spruce_forest` - smaller dense old-growth cores with mega spruce
    (`dense_spruce_forest_trees`, reduced to 8/9/10 attempts per chunk, weighted average 9).
  **Trees spawn on the grass block and keep vanilla heights**, varied by forest density and
  randomness (extra logs inserted at the base; denser forest = taller average tree):
  - `snow:snow_fields` - original vanilla height (`snow:spruce_0`, extra 0 logs).
  - `snow:spruce_forest` - `snow:forest_trees`: random extra 0, 1 or 2 logs at the base
    (average +1; 2/3 spruce, 1/3 pine). Tree attempts per chunk: **5, 6 or 7** (weighted
    average 6, reduced from 9 so forests are sparser and plains stay open).
  - `snow:dense_spruce_forest` - `snow:dense_forest_trees`: random extra 1, 2 or 3 logs at the
    base (average +2; 4/9 spruce, 2/9 pine, 1/3 mega spruce). The tallest is +3 extra spruce
    logs from the base. Tree attempts per chunk: **8, 9 or 10** (weighted average 9, reduced
    from 13) for the small old-growth core.
  Every species/height variant in the selectors keeps the spruce-sapling `would_survive`
  placement check, so all spruce, pine and mega spruce trees spawn correctly on the grass
  surface (before the ground snow cover is placed).
  Each species/extra combination (`snow:spruce_0..3`, `snow:pine_0..3`,
  `snow:mega_spruce_0..3`) is a copy of the vanilla 1.20.1 tree config with `base_height`
  raised by the extra amount; the spruce foliage `trunk_height` is raised by the same amount
  so its crown height stays vanilla and the whole tree shifts up by those extra base logs.
  Pine and mega spruce have fixed crown heights and shift up automatically. Mega spruce no
  longer alters the ground to podzol, so every tree stands on grass.
  **Snow burying + tree snow**:
  - Every biome lists the worldgen placed feature `snow:snow_cover` at step 10
    (`TOP_LAYER_MODIFICATION`, after trees). `SnowCoverFeature` finds the grass block of each
    column and fills the **first 5 blocks above the grass block unconditionally with full
    `snow_block`s** (`SNOW_BLOCK_HEIGHT = 5`), plus **one snow layer** (`layers=1`) on top when
    that position is open. Tree logs/leaves/plants inside those bottom 5 blocks are overwritten
    and buried in snow; the grass block itself stays untouched underneath (snow is on top of
    grass).
  - The top-leaf snow rule does **not** apply below/inside that snow layer, because everything
    there is fully covered by snow blocks. Above the snow layer, the custom tree decorator
    `snow:top_leaf_snow` (`TopLeafSnowDecorator`) puts exactly **1 snow block + 1 snow layer**
    on every **top leaf** (highest leaf in its horizontal column, with open air above and no
    leaf above it in that column), across all canopy tiers. Leaves with another leaf above
    them stay bare.
  **Trees are the only decidous feature**: the grass/fern/flower features (`patch_grass_taiga_2`,
  `patch_large_fern`, `flower_default`) were removed from every biome so no plants spawn at
  all, and `SnowAccumulator` additionally removes any plant left in an already-generated chunk.
  All three have empty `spawners`/`carvers`, `creature_spawn_probability: 0`, temperature
  -0.5 and white `grass_color`/`foliage_color` so grass and tinted plants render pure white.
  The sky is clear blue (`sky_color: 0x87CEEB`, `fog_color: 0xC9DDFF`) and
  `LevelRendererCloudsMixin` cancels `LevelRenderer.renderClouds` while a Snow world is active
  (no clouds).

### Gameplay rules (`com.snow.worldgen`)

- `SnowWorldRules` - event hub. On `LevelEvent.CreateSpawnPosition` a new world whose generator
  settings are `snow:snowy_wilderness` is marked in `SnowWorldData`; on `ServerStartedEvent`
  the marker activates everything; on `PlayerLoggedInEvent` weather is forced and the spawn
  area is dressed.
- **Snow weather** (`SnowWeather` + `ClientSnowWeather` + `LevelRendererWeatherMixin` +
  `SnowCanopyRenderer`): always snowing - rain kept on (never thunder) and cycling through four
  weather types (`SnowWeather.Kind`: `snow` -> `medium snow` -> `heavy snow` -> `blizzard` ->
  `snow`), synced server-to-client by `SnowWeatherNet`/`WeatherStatePacket` (kind + transition
  ticks). **No weather particles are used at all** - there is no server `sendParticles` call
  and no particle-based snowfall; every type is rendered purely by snow sheets
  (`LevelRenderer.renderSnowAndRain` + the overhead canopy). Speeds are intentionally gentle:
  - **`snow`** - original vanilla snow sheets/texture at **1.0x**, **no snow accumulation**.
  - **`medium snow`** - original vanilla snow texture, slightly faster clock (**1.05x**),
    accumulation **every 40 ticks** (1024 column attempts per interval, paced every tick across all loaded chunks).
  - **`heavy snow`** - **1.1x** speed, denser 3x sheet
    `assets/snow/textures/environment/snow_dense.png` (3x the flakes of vanilla `snow.png`),
    accumulation **every 20 ticks** (1024 attempts per interval, paced every tick across all loaded chunks).
  - **`blizzard`** - **1.2x** speed (only 20% faster than plain snow), densest 6x sheet
    `assets/snow/textures/environment/snow_blizzard.png`, and its own **fast accumulation tier**:
    accumulation **every 10 ticks** with **4096 attempts per interval** (= 409.6 attempts/tick,
    **8192 single-layer updates/s** across all loaded chunks - 4x the old 1024-attempt blizzard
    rate and 8x heavy snow), one fast tier above normal snow, and
    **flow coherence 1**: both per-column `RandomSource.nextGaussian()` drift coefficients in
    vanilla `renderSnowAndRain` are blended toward fixed values so every snow column animates
    in the same flow direction (downward with the same sideways drift) instead of each column
    moving its own way. The blend is **phase-continuous** (`com.snow.core.CoherencePhase`):
    the redirect uses the integral of coherence over virtual ticks (`Q = integral(c dT)`),
    returning `original + (uniform - original) * Q / T`. That makes the actual UV equal
    `base + T*original + (uniform-original)*Q`, whose velocity smoothly lerps from random to
    uniform. It never computes `T * lerp(original, uniform, c)` directly, which would shift
    every column by `T * (uniform-original) * c` at world age ~10,000 ticks and cause the
    super-fast mid-transition snow slide until coherence settled. The overhead layered snow
    volume deliberately keeps its own independent per-layer drift directions even in blizzard,
    so it never slides as one same-direction sheet.
  **Weather fog (`ViewportEvent.RenderFog` + `ViewportEvent.ComputeFogColor` +
  `com.snow.core.WeatherFog`)**: each harsher Snow weather pulls both terrain fog planes to
  fixed real-world sight distances in blocks (1 block = 1 m, independent of render distance;
  the hook only pulls vanilla planes closer, so a shorter view distance still caps them). Fog
  harshness is a fourth interpolated weather field - plain snow 0, medium snow 1/3, heavy snow
  2/3, blizzard 1 - so fog thickens and clears smoothly over the same 10 s linear weather
  transition as speed and flake density:
  - plain snow: **768..1024 blocks** (light-snow visibility &gt; 1 km, beyond the 32-chunk view,
    so plain snow keeps vanilla fog unchanged);
  - medium snow: **64..220 blocks** (moderate snow visibility ~220 m);
  - heavy snow: **16..88 blocks** (heavy snow visibility ~88 m);
  - blizzard: **2..24 blocks** - haze starts 2 blocks from the player and everything is fully
    whited out by **24 m (~79 ft, ~1/67 mile)**, a severe real-world blizzard whiteout well
    inside the US National Weather Service blizzard criterion (visibility below 1/4 mile /
    402 m).
  Fog color is **pure white (RGB 1,1,1) at every weather tier and every time of day** - plain
  snow's vanilla distance fog is white too, not pale blue, and blizzard is a dense white haze
  (the 3D volume itself stays translucent so the sky still has depth).
  **Fog covers the snow particles at distance while flakes stay strong pure white up close**:
  `WeatherFog.snowflakeVisibility(distance, harshness)` returns an alpha multiplier that stays
  at 1 from the fog near plane until 25% of the fog span (`snowflakeFadeStartBlocks`), then
  smoothsteps down to 0 at 80% of the span (`snowflakeFadeEndBlocks`). In blizzard (2..24) this
  means flakes stay fully opaque until **7.5 blocks** and fade out by **19.6 blocks** (was
  1..13 blocks); `SnowCanopyRenderer` multiplies every canopy vertex alpha by it and caps the
  mesh radius to the fade end. Both canopy sheets and vanilla weather columns use a
  **full-bright lightmap (240,240)** so snow particles render strong pure white (never gray from
  night/block light) at any time of day; vanilla columns get this via an optional `uv2`
  redirect in `LevelRendererWeatherMixin` alongside the vertex/color fade redirects. The
  applied log now includes `snowflakeFadeEnd=...m`.
  **Custom 3D volumetric fog all around the player** (`SnowFogVolumeRenderer` +
  `com.snow.core.VolumeFog` + new `LevelRendererFogVolumeMixin`): vanilla distance fog only
  fades terrain/particle fragments and never fills the air or sky around the camera, which still
  read as vanilla fog in a white snow biome. At the tail of `LevelRenderer.renderLevel` (after
  terrain, entities, translucent blocks, particles and weather; before the first-person hand
  and HUD) the mod now draws a stack of **32 concentric translucent white sphere shells**
  around the camera with depth testing against the rendered scene and depth writes off. Pixels
  whose scene depth is farther than a shell get that shell's white haze, covering ground,
  horizon, sky, falling snow and other particles in every direction. The stack is
  **translucent**: the outermost shell's opacity is capped at `VolumeFog.MAX_VOLUME_OPACITY`
  (**55%** in blizzard), so the sky gets a soft white veil instead of snapping to a solid white
  wall, and the volume builds **linearly** across the whole weather transition (opacity = 55% x
  harshness: 0% plain snow, ~18% medium, ~37% heavy, 55% blizzard) instead of reaching full
  strength in the first 1/6 of the transition. Shell radii are evenly spaced from the effective
  fog near to far planes and `VolumeFog.shellAlphas` picks each alpha from the smoothstep
  transmittance curve scaled by that opacity (`opacity * fogAmount`, blizzard 2..24 blocks ->
  32 translucent shells, medium 64..220, heavy 16..88); terrain fog shape is also set to
  spherical (`FogShape.SPHERE`) to match. All shells go into one `position_color` buffer/draw
  call (~49k vertices, 1.4 MB) and GL/modelview state is restored in a finally block. Normal
  worlds, the menu world, other dimensions, underwater cameras (non-air fog) and the HUD/hand
  are untouched. Logs: `3D volume fog shells active: shells=32 near=...m far=...m strength=...
  opacity=... translucent=true shape=SPHERE depthTested=true ... outerShellAlpha=...` and
  `3D volume fog settled: weather=BLIZZARD ... opacity=0.55 translucent=true
  outerShellAlpha=... sphereFogShape=true` (opacity is the cumulative stacked veil; the
  outermost shell's own alpha is only the final increment).
  `onRenderFog` MUST call `event.setCanceled(true)` after changing the planes: in Forge 1.20.1
  `ViewportEvent.RenderFog` is `@Cancelable` and `ForgeHooksClient.onFogRender` only copies the
  modified near/far distances into `RenderSystem.setShaderFogStart/End` when `post(event)`
  returns true (the event is canceled); without cancellation the shader keeps vanilla fog only
  at the loaded-chunk border. Only the overworld of a Snow world is affected (`managed` weather
  sync); existing tighter fog effects (blindness, darkness), water fog, other dimensions, normal
  worlds and the menu world stay untouched.
  **Layered world snow-sheet volume (`SnowCanopyRenderer`)**: vanilla `renderSnowAndRain`
  only draws vertical columns around the player, which end above/below the camera, so looking
  straight up showed empty sky. In every Snow world (all four types, including plain snow) a
  client-only volume now uses the same snow-sheet renderer only: **slanted, parallel,
  world-anchored snow sheets at every world block layer** in a vertical band from **8 blocks
  below the player's block to 14 blocks above** (layer index + 0.5 keeps every sheet grid
  aligned; layers anchored within 0.6 blocks of the eye are omitted for near-plane comfort).
  Every sheet shares one fixed tilt: **24 degrees from horizontal** (`CanopySlant.SLOPE =
  0.445`) rising along the world +X/+Z diagonal (45 degree azimuth), and planes satisfy
  `worldY = layerIndex + 0.5 + SLOPE * (worldX*cos45 + worldZ*sin45)`. Because all sheets are
  parallel and world-anchored, adjacent layers stay exactly **1 vertical block apart in every
  block column of the world** (no longer only near the camera column) and remain fixed in world
  space as the player moves - the same evenly spaced layered volume as the old horizontal
  sheets, tilted uniformly everywhere. This includes layers at the player's level and below,
  not just overhead, filling the air around the player with layered snowfall texture. Every layer spans **all rendered areas**:
  its horizontal radius follows the client render distance
  (`renderDistanceChunks * 16 * 1.5`, clamped 128-1024 blocks, covering the loaded square's
  corners) and only alpha-fades over the outermost 20% near the horizon, so there is no
  circle/disc edge overhead. UVs map directly to world block X/Z (`U = worldX`,
  `V = worldZ * 0.25`, vanilla `64x256` 4:1 aspect) so every block layer shows the real
  square 3x3-pixel flake sheet on the world grid, with no polar warp/center hole. Every layer
  moves at the **exact speed of vanilla's vertical snow animation**: vanilla scrolls the sheet
  1/512 texture-V UV per tick (= 4/512 = 1/128 blocks/tick with V = 0.25 UV/block), and the
  canopy's planar U/V mapping is 64 px per block on both axes, so 1/128 blocks/tick = the same
  0.5 texture pixels/tick as vanilla snow (unit-tested in `CanopyDriftTest`); the 24-degree
  slant turns that drift into a diagonal fall with a small downward vertical component
  (`CanopySlantTest`). The previous
  0.6-1.4x speed variation around 0.0065 blocks/tick made several overhead layers visibly too
  slow; speed is now constant across all layers. Per-layer hashed phase offsets and wind
  headings spread **+/-70 degrees around the downhill slant direction** (`CanopySlant.
  driftAngle`) make every layer fall diagonally down the tilted sheet in a different horizontal
  heading, so the overhead volume never reads as one sheet sliding the same way and no flake
  ever slides uphill or flat; layers never form vertical repeated columns.
  Every layer is **opaque pure-white flakes (layer opacity 1.0)** using the exact binary
  white/transparent flake texture of vanilla `snow.png`, not a faint transparent haze - only
  the outermost horizon mesh ring alpha-fades to hide the circle edge. The volume uses the
  **same active snow sheet** as the current weather pass (vanilla, dense, blizzard sheets or
  their extra-flake overlays during a transition), the same integrated virtual clock and pass
  opacity, a full-bright (240,240) lightmap, depth testing without depth writes, and is
  skipped when `canSeeSky(eye)` is false so it never snows through a roof or cave ceiling.
  World-anchored slanted layer heights keep the stack fixed in world space as the player moves
  (the integer layer index selects the planes in the -8..+14 band at the camera), while the
  world-grid UVs keep texture flakes anchored to the terrain grid horizontally. The
  layered-sheet approach follows the
  camera-centered scrolling-sheet volume technique (Niniane Wang, "Rendering Falling Rain
  and Snow", SIGGRAPH 2004 sketches; Natalya Tatarchuk, "Artist-Directable Real-Time Rain
  Rendering in City Environments", Advances in Real-Time Rendering in Games) extended into a
  world-block-layered volume for all heights and areas. Normal worlds and the menu world never
  receive Snow weather sync and stay completely untouched vanilla; inside a Snow world the
  client stays "managed" for every type so plain snow keeps its original columns/speed/no
  accumulation but also gains the layered snow volume.
  **Smooth transitions**: every weather change ramps **linearly** over `weatherTransitionTicks`
  (default **200 ticks = 10 s**), constant change per tick like vanilla's rain/snow strength
  step - no smoothstep acceleration peak in the middle (the old curve changed 1.5x faster
  halfway through, which read as a speed burst). The client interpolates speed, flake density
  and flow coherence from its current visual snapshot to the new weather, so snow transforms
  into a blizzard instead of snapping. The visual clock is an **integrated accumulator**:
  each rendered frame advances `virtualTicks += realTickDelta * currentInterpolatedSpeed`
  (clamped against hitches, frozen while paused), so changing speed only changes the clock's
  slope and never rescales the whole world's tick phase - the old `(ticks + partial) *
  currentSpeed` formula multiplied the absolute tick count by a changing speed and made
  transitions race absurdly fast/jump phase. Flow-coherence transitions are phase-continuous:
  `ClientSnowWeather` integrates coherence over virtual ticks and the column drift redirects
  (`CoherencePhase.phaseContinuousGaussian`) divide that integral by the absolute virtual tick
  count, removing the old `ticks * changing_coherence` UV shift that made snow columns slide
  super fast through many texture repeats at the start of a transition to blizzard and then
  abruptly return to normal speed once coherence reached 1 (unit-tested in `CoherencePhaseTest`).
  Density transitions keep the current base sheet
  **opaque at full alpha** and fade in only the *newly added* flakes as an overlay above it:
  `snow_dense_extra.png` (the 2 shifted copies heavy adds beyond vanilla) over vanilla for
  1x -> 3x, and `snow_blizzard_extra.png` (the 3 shifted copies blizzard adds beyond heavy)
  over the dense sheet for 3x -> 6x. Existing flakes never dim, duplicate or become
  translucent during a transition; each tier boundary is seamless (base + extra at full alpha
  is exactly the next base sheet) and settled weather renders a single opaque sheet. The
  canopy draws once per pass with that pass's texture and opacity, so columns and sky gain
  the new flakes together. The server interpolates the accumulation rate with the same linear
  ramp (accumulation credit accumulates attempts at a fractional attempts-per-tick rate), so
  weather also ramps naturally in gameplay. Normal vanilla rain/snow in other worlds and settled plain `snow`
  never accumulate. The speed change works by temporarily scaling the renderer's `ticks`
  field / fractional `partialTicks` inside the controlled vanilla pass(es) (restored
  afterwards). `/snowweather` shows the current type (including remaining transition ticks);
  `/snowweather <snow|medium|heavy|blizzard|clear|next>` forces a type (aliases
  `medium_snow`, `heavy_snow`, `clear_day`) or advances the cycle immediately for testing.
  `/snowweather clear` gives a clear day: no snowfall, no fog volume, clean 20 km
  visibility, blue sky and the full Milky Way at night, **with sparse fair-weather clouds
  still drifting past** (fewer clouds, never an empty sky; clouds thin/grow around the same
  clumps instead of popping out); the clear phase lasts `clearMinTicks..clearMaxTicks`
  (default 6000-12000 ticks) and then returns to plain snow.
  Every `/snowweather` option is listed in the command's tab completion.
- **Static snow cover** (`TopLeafSnowDecorator` + `SnowCoverFeature` at worldgen, plus
  `SnowAccumulator` dressing pass): the first 5 blocks above every grass block are filled
  unconditionally with snow blocks (burying any tree parts inside that band) plus one snow
  layer on top. Above the snow layer, every top leaf (highest leaf per column, no leaf above
  it) gets exactly 1 snow block + 1 snow layer. For chunks that already existed, the dressing
  pass applies the same ground burying rule top-down (removing plants, overwriting tree parts
  in the bottom 5 blocks with snow blocks, keeping the grass block underneath) and never adds
  snow to visible trees. Tree heights and the new cover only apply to newly generated chunks -
  create a new Snow world (or explore new terrain) to see them.
- **Weather-driven accumulation** (`SnowAccumulator`): driven by `SnowWeather` at a smoothly
  interpolated rate - medium snow uses a **40-tick** interval with **1024** attempts, heavy snow
  **20 ticks** with **1024** attempts, and blizzard uses its own fast tier: **10 ticks** with
  **4096** attempts; plain snow's target rate is 0 (never accumulates) and normal vanilla
  rain/snow in other worlds never accumulates. Transitions ramp the rate with the weather, so
  accumulation eases in/out instead of snapping. Attempts are **random single-column attempts
  spread across all loaded/rendered chunks around the players** (the server view-distance square,
  not a small bubble around the player): a random player, random chunk across the full
  view-distance square and random column in that chunk. The attempts are paced evenly across the
  ticks of the interval (about 25.6 / 51.2 / 409.6 attempts per tick), i.e. about **512 / 1024 /
  8192 single-layer column updates per second across the entire loaded area** for
  medium/heavy/blizzard. Medium and heavy stay gentle and global; blizzard is the fast tier
  above normal snow, so by the end of a typical blizzard (75-150 s) roughly one extra layer has
  been added per loaded column on average while still spreading uniformly (no towers next to the
  player). At render distance 32 each column is hit about every 29 / 15 / 2 minutes for
  medium/heavy/blizzard; failed/capped/unloaded/tree-blocked columns are skipped and the
  remaining attempts continue. Any existing snow layer grows from **layer 1 onward** (`minLayersToGrow` default
  1 - the old 3-layer minimum could leave 1-2 layer columns stuck), 8 layers become a snow
  block with fresh snow on top, and piles stack up to **20 blocks** (160 layers); growth
  starts at each column's `WORLD_SURFACE` height instead of scanning from build limit.
- **Mob spawning blocked at the root** (`SnowWorldRules`): biome spawners empty +
  `creature_spawn_probability: 0`, noise settings `disable_mob_generation: true`,
  `doMobSpawning` false, plus `MobSpawnEvent.SpawnPlacementCheck`/`FinalizeSpawn` and
  `EntityJoinLevelEvent` reject every mob (natural, spawner, spawn egg, dispenser, command).
- **White plants, shaded white leaves & tint**: `tools/make_white_textures.py` generates
  `assets/minecraft/textures/block/` overrides: grass/plant/flower/mushroom/sapling textures
  become pure white RGB 255 (alpha preserved). **Leaves** are first desaturated to black-and-
  white using Rec.709 luminance, then blended **90% toward white**
  (`value = gray + (255 - gray) * 0.90`), keeping ~10% of the original leaf's dark/light texture
  shading; the vanilla leaf cutout alpha (transparent holes) is preserved and transparent
  texels are filled white to avoid dark mipmap fringes. `BlockColorsTintMixin` forces every
  tint provider to white while a Snow world is active: leaves (`LeavesBlock`) get a neutral
  white `0xFFFFFF` tint so the grayscale leaf detail stays neutral white, while other tinted
  blocks (grass, plants) get the ice-white tint (`SnowIceTint`). Forcing white is required for
  spruce/birch leaves, whose vanilla providers return hardcoded green colours
  (`FoliageColor.getEvergreenColor` / `getBirchColor`).
- **Pale blocks** (`tools/make_pale_textures.py --client-jar /tmp/mc1201/client.jar`): every
  remaining vanilla block texture gets a **15% toward white** copy in
  `assets/minecraft/textures/block/` (alpha untouched, `.mcmeta` animated sidecars copied,
  the processed plant/leaf overrides skipped). Block colour tints can only multiply, so a
  texture pass is the only way to pale all stone/dirt/wood blocks. Like the white overrides,
  the pale textures are mod-wide assets.
- **Dense weather textures** (`tools/make_weather_textures.py --client-jar
  /tmp/mc1201/client.jar`): builds `snow_dense.png` (3x flakes, heavy snow) and
  `snow_blizzard.png` (6x flakes, blizzard; a pixel superset of the heavy sheet so the
  transitions keep common flakes aligned) plus the overlay-only `snow_dense_extra.png` (heavy's
  2 added shifts) and `snow_blizzard_extra.png` (blizzard's 3 added shifts) under
  `assets/snow/textures/environment/` from vanilla `assets/minecraft/textures/environment/snow.png`
  by overlaying wrapped shifted copies of its flakes. Snow and medium snow use the original
  vanilla sheet untouched. The layered snow volume reuses these exact sheets, so no separate
  sky texture is needed.
- **Config** `config/snow-world.json` (v9, written with defaults on first run; older configs
  are migrated/rewritten automatically) starts with `initialSnowLayers: 1`,
  `minLayersToGrow: 1`, `accumulationAttemptsPerInterval: 1024`,
  `blizzardAccumulationAttemptsPerInterval: 4096`; it tunes the weather phases and
  accumulation cadences: `mediumSnowAccumulationIntervalTicks` (default 40),
  `heavySnowAccumulationIntervalTicks` (default 20), `blizzardAccumulationIntervalTicks`
  (default 10; with 4096 blizzard attempts = the fast tier), each phase's min/max duration
  (`snowMinTicks`/`MaxTicks` 6000-12000, medium 3000-6000, heavy 3000-6000, blizzard
  1500-3000), `weatherTransitionTicks` (default 200; 0 disables smooth transitions), max snow
  blocks, dress radius and the ice tint channels. v8 configs migrate to v9, adding/forcing the
  fast blizzard tier (interval 10, blizzard attempts 4096) while keeping the gentle global
  medium/heavy cadence; v7 configs drop `accumulationRadiusBlocks` and reset the global
  defaults (intervals 40/20/10, minLayers 1); old v5 particle fields were removed in v6. Plain
  snow never accumulates regardless of these values. Runtime attempt pacing is capped at 1024
  attempts/tick.

## Realistic sky, weather fog and clouds (round 16)

The weird white horizon line came from forcing a pure-white fog colour (`1,1,1`) while the sky
horizon sat at vanilla blue/grey and the terrain fog planes started at `near = 460.8` and ended
at `far = 512`: a detached white band appeared near the loaded-chunk border. Round 16 replaces
the entire atmosphere with one physically consistent model shared by the sky dome, terrain fog,
3D fog shells and clouds:

- **Real-world fog** (`core/WeatherFog`, `core/VolumeFog`): Koschmieder / Beer-Lambert
  extinction `beta = 3.912 / V`, transmittance `T(d) = exp(-beta * d)`. Meteorological
  visibility `V` is 1024 m (plain/light snow), 220 m (medium), 88 m (heavy) and 24 m
  (blizzard); clear air opens to 20 km. Terrain fog planes are `near = 0` (haze starts at the
  camera, never a detached band) and `far = 0.72 * V`, with `FogShape.SPHERE`; the 3D volume
  shells use the same beta and cap linearly from a 10% light-snow veil to the accepted 55%
  blizzard veil (never an opaque white wall). Snowflakes stay pure white (`0xF0` lightmap)
  through 25% of visibility and fade to zero by 80% (blizzard 6..19.2 blocks).
- **Coherent atmospheric palette** (`core/AtmosphereSky`, `client/SnowPalette`): one horizon
  colour drives `ViewportEvent.ComputeFogColor`, the sky dome horizon, the 3D fog shells and
  the cloud fade, so terrain fog, clouds and sky converge with no line. Clear day = Rayleigh
  blue zenith / pale blue haze; clear night = dark navy with full stars; snow day = neutral
  near-white fog (`0.87,0.89,0.92` light snow .. `0.89,0.90,0.92` blizzard) whose brightness
  follows the cloud deck of the tier under a darker overcast zenith; snow night = neutral dim
  grey fog (`0.13..0.22`) close to the dark night cloud deck, never a glowing white band.
  Normal overworlds keep their vanilla fog colour and fog distances; the sky renderer uses
  their current shader fog colour as the horizon so their sky and fog match too.
- **Real Milky Way night sky** (`core/CelestialSky`, `client/SnowSkyRenderer`,
  `mixin/LevelRendererSkyMixin`): replaces vanilla's sky, sun, moon and stars in gameplay
  overworlds. `assets/snow/textures/environment/starmap.png` is NASA SVS Deep Star Maps 2020
  (`starmap_2020_4k.exr`, public domain visualisation 4851), tone-mapped to 2048x1024
  (gamma 0.45, gain 1.60) by `tools/make_starmap_texture.py --exr /path/to/starmap_2020_4k.exr`
  (the generated PNG is committed, so CI needs no 34 MB EXR or ffmpeg). NASA plate-carree
  orientation is preserved
  (`RA = (0.5-u)*2pi`, `Dec = (0.5-v)*pi`), mapped onto the celestial sphere at infinity for a
  45 degrees north observer and rotated by the local sidereal angle
  (`1.0027379` rotations per 24000-tick Minecraft solar day). Moving the player causes no
  parallax; looking around and world time move the real Milky Way, constellations, sun and moon
  exactly like the real sky. The sun rises due east at dayTime 0, culminates due south at 45
  degrees at noon, sets west at 12000; the moon is opposite. Stars fade with daylight and cloud
  cover (`snowStarTransmission`: 90% transmission at plain snow down to 8% in blizzard) and
  the real cloud deck alpha hides or reveals it (the broken plain-snow stratocumulus deck has
  large real gaps that reveal the bright Milky Way; heavy nimbostratus and blizzard hide it).
- **Realistic weather-matched cloud deck** (`client/SnowCloudRenderer`,
  `mixin/LevelRendererCloudsMixin`): vanilla blocky clouds are cancelled in gameplay overworlds.
  Clear weather draws **no clouds at all**. Snowfall draws procedural tileable 1024x1024 RGBA
  multi-band fractal cloud sheets (`tools/make_cloud_textures.py`: four band-limited noise
  scales plus two warp levels so no single giant blob dominates) on a camera-centered dome
  inside the projection far plane, with world-anchored planar UVs and wind drift: plain snow =
  **broken** stratocumulus / altostratus with real open-sky gaps, medium = thicker altostratus /
  stratus opacus, heavy = nimbostratus, blizzard = dark turbulent storm nimbostratus plus
  darker, faster stratus fractus/pannus scud. **No visible repeating grid:** every deck is
  composited from three copies of its sheet rotated to different azimuths (0, 49, 113 degrees),
  scaled to different world tiles (1080, 1860, 3180 blocks - the domes are smaller than the
  largest tile) and drifting at different speeds (0.82x, 1.00x, 1.16x); the scud adds two
  rotated layers (720, 1310 blocks). Adjacent tiers crossfade continuously. **No horizon line:**
  cloud vertex alpha fades smoothly to zero over the lowest 33 degrees of elevation
  (`AtmosphereSky.cloudHorizonFade`, `CLOUD_HAZE_END_ELEVATION = 0.58 rad`) while the vertex
  colour stays the pure cloud tint, so distant clouds dissolve gradually into the sky-dome
  horizon/fog colour with no bright horizon-coloured fringe, no horizon-parallel edge and no
  cloud shader fog (1.20.1 `position_tex_color` has no fog include).
- **Menu world isolation while loading** (`menu/MenuWorldController.menuWorldBackground()`):
  the realistic sky/cloud/palette renderers also stay off during the menu world's LOADING state
  (not only ACTIVE), closing the ~12 s first-launch window where the menu world had been drawn
  with the gameplay sky.
- **Isolation**: the title-screen menu world, other dimensions and underwater/lava views keep
  vanilla sky, clouds, fog, snow and particles. Normal overworlds get the real sky/cloud/Milky
  Way but keep their vanilla fog distances, weather particles and no 3D fog volume.
- **Sources**: Koschmieder / Beer-Lambert extinction and the 2% contrast criterion come from
  the [Wikipedia visibility derivation](https://en.wikipedia.org/wiki/Visibility) (`xV = 3.912/bext`,
  fog < 1 km, low stratus accompanying snow); the NWS blizzard visibility bound (400 m /
  0.25 mi = 402 m) from [Wikipedia's blizzard definition](https://en.wikipedia.org/wiki/Blizzard)
  citing the NWS glossary; snow cloud genera (stratus/altostratus, nimbostratus, pannus/stratus
  fractus) follow the [WMO International Cloud Atlas](https://cloudatlas.wmo.int/en/home.html);
  the star map is [NASA SVS Deep Star Maps 2020](https://science.nasa.gov/svs/deep-star-maps-2020/).
  Forge `ViewportEvent` and 1.20.1 vanilla `LevelRenderer`/`FogRenderer`/core shaders were read
  from the decompiled client/Forge jars; no third-party shader pack's source was compared.
- **Log markers**: `[snow] realistic sky renderer active: ...`, `[snow] realistic cloud deck
  active: ... compositeLayers=3 tiles=[3180, 1860, 1080] rotationsDeg=[112.9, 49.3, 0.0]
  hazeFadeDegrees=33.2 ...`, `[snow] weather fog applied (RenderFog canceled for Forge): ...
  shape=SPHERE`, `[snow] weather fog color active: ... horizonMatchesSky=true`,
  `[snow] 3D volume fog settled: ...`.

### Round 17 feedback fixes (2026-12-28)

User feedback on round 16: "The line in the sky is still present, i dont see teh stars, and
also, the clouds are too pattern like, like its just a grid, real clouds are not this
organized."

- **Sky line**: the round-16 cloud deck dissolved into the bright horizon colour within only
  ~9 degrees of elevation and the fog was much brighter than the cloud deck above (heavy day
  fog `0.95` vs nimbostratus reflectance `~0.65`; night fog `0.24-0.32` vs cloud tint
  `0.085-0.13`), so the sky showed a pale horizon-parallel band with a visible upper edge at
  ~9-13 degrees. Round 17 widens the fade to a 33-degree smoothstep alpha ramp with pure cloud
  colour (no horizon tinting of the sheet) and keeps the fog/horizon brightness within ~1.3x
  of the tier's cloud deck at day and night.
- **Stars**: plain snow had 89% sheet coverage (near-total overcast) plus a dim star map
  (mean luminance 0.10), so no night sky showed in Snow worlds. The plain-snow sheet is now a
  broken stratocumulus deck (alpha>0.1 on ~51% of the sheet, combined gaps across the three
  layers), star transmission is 90% at plain snow / 8% at blizzard, the star map is re-toned
  brighter (mean 0.20, Milky Way clearly visible, verified in a simulated 70-degree night view)
  and the stars remain real NASA Deep Star Maps 2020 rotated by sidereal time.
- **Grid clouds**: the old generator produced one giant blob per 512 px tile (alpha>0.5 on
  83.5% of stratus; 100% heavy/blizzard) tiled every 320 blocks across a 1884-block dome ->
  visible repeating blobs. The generator now builds four band-limited multi-scale fractal
  bands with warp + edge erosion, and the renderer composites three rotated, differently
  scaled, differently drifting copies so no periodic pattern can form in the dome (largest
  tile 3180 blocks > dome radius 1884 at RD32; verified with composite preview renders and a
  full-sky simulation showing no horizon band day or night).

### Round 19 feedback fixes (2026-12-29)

User feedback after round 18: "hmm sky line still present, cloud movement too fast during
transitions or too fast for blizzard, and also, the clouds still feel like randomly generated
rather than real clouds, also add a command for snowweather clear for clear day."

- **Sky line at night was a bright starry horizon band**: with the 33-degree alpha-only cloud
  fade, the lowest sky revealed the sky-dome horizon colour plus the full additive star field
  unoccluded; at night that band was ~2x brighter than the cloud deck above it (simulated
  lower-sky luminance ~80 vs ~40) with a visible upper edge where the clouds began. Round 19
  fixes it on three fronts:
  1. **Star horizon extinction** (`AtmosphereSky.starHorizonExtinction`,
     `STAR_EXTINCTION_START_Y = 0.02`, `STAR_EXTINCTION_FULL_Y = 0.30`): star vertex brightness
     (additive RGB, not alpha - the core shader discards alpha < 0.1, which would make a hard
     star cut-off line) fades smoothly to 0 at the horizon, so stars/Milky Way never pile up
     into a bright band; below the horizon they vanish. Stars remain full strength above
     ~17.5 degrees elevation and the Milky Way still shows in the real cloud gaps.
  2. **Aerial-perspective haze mask pass** (new `clouds_*_mask.png` white-RGB twins carrying
     only the coverage alpha): after the shaded cloud pass, `SnowCloudRenderer` draws the same
     wind-aligned cloud coverage in the exact horizon/fog colour with alpha rising toward the
     horizon (`AtmosphereSky.cloudHorizonFade`, now `CLOUD_HAZE_END_ELEVATION = 0.42 rad`
     ~24 degrees). Distant clouds therefore dissolve into haze colour while still covering the
     sky - they no longer vanish into a cloud-free band, so there is no horizon-parallel edge
     or bright fringe at day or night.
  3. The previously accepted sky/fog palette and 3D fog volume are unchanged.
- **Cloud speed / transition race fixed**: cloud drift was `gameTimeTicks * speed(h)`; with a
  real world age any weather transition changed phase by `gameTime * deltaSpeed` (hundreds to
  thousands of blocks), so clouds visibly raced and then stopped. New pure
  `core/CloudDrift` accumulates wind travel incrementally (`realTickDelta * currentSpeed`,
  clamped to 20 ticks/frame, reseeded on tick restart) so transitions only change the slope.
  Speeds are gentler: plain snow 0.022 blocks/tick (about vanilla's 0.03), blizzard 0.038
  (was 0.088 = 3.1x plain, now 1.7x), scud 0.032-0.040 (was 0.100). Unit tests in
  `CloudDriftTest`.
- **Real cloud morphology instead of noise**: `tools/make_cloud_textures.py` was rewritten to
  build periodic Worley cellular fields and type-specific structure:
  - plain snow: broken **stratocumulus** - rounded cellular clumps in banks with genuine
    clear-sky lanes;
  - medium: **altostratus** continuous soft gray veil with broad rolling billows;
  - heavy: **nimbostratus** ragged dark cloud-base billows;
  - blizzard: darker turbulent storm nimbostratus deck;
  - scud: wind-stretched tattered stratus fractus / pannus shreds.
  Lighting is baked from a blurred cloud-top height field (sun from upper-left: bright
  billows, grey thick bases, white thin edges). The renderer now aligns every deck layer's
  texture U axis with the wind (`-WIND_ANGLE + small variation` instead of 0/49/113 degrees),
  decorrelates overlapping layers with UV offsets, and keeps the scale/tile anti-repetition
  (3180/1860/1080 blocks, dome smaller than the largest tile). Also fixed `band_noise`'s
  anisotropy convention (`stretch_x > 1` now stretches features along X).
- **`/snowweather clear`** (also `clear_day`, `sunny`, `sun`): new command-only
  `SnowWeather.Kind.CLEAR` (never in the automatic cycle; after `clearMinTicks..clearMaxTicks`,
  new config v10 fields 6000-12000, the cycle resumes at plain snow). The server forces
  vanilla `setWeatherParameters(lock, 0, false, false)` while clear (and clears vanilla rain
  if it drifts back); client visuals are driven by a new interpolated `View.snowfall()`
  (1 for snow types, 0 for clear) instead of vanilla's 100-tick binary rainLevel, so the sky
  palette, clouds, snow sheets, slanted canopy, terrain fog visibility (clear/snow blend is now
  linear in Beer-Lambert extinction, not visibility, so fog stays dense until snow has faded),
  3D fog volume and fog colour all fade smoothly over the configured 200-tick transition.
  Weather network protocol bumped to v2.
- **Verification**: `AtmosphereSkyTest` (star extinction + haze), `WeatherFogTest` (extinction
  blend), new `CloudDriftTest`, plus all existing suites green in CI. Simulated 70-degree
  day/night sky views (dome + haze mask + star extinction + flat fogged terrain) show smooth
  horizon convergence with no line and cloud shapes reading as stratocumulus / altostratus /
  nimbostratus / blizzard decks.

### Round 19 follow-up: clear weather keeps sparse drifting clouds (2026-12-29)

User request: "can u ensure that even when weather clear, clouds still remain, maybe less,
but like when clouds are there they dont disappear until they fly past."

- Round 19's `/snowweather clear` hid the whole cloud deck (`snowfall = 0` gated the cloud
  renderer and multiplied every deck weight). Now clouds are **always present** in a Snow
  world: `SnowWeather.Kind.fairWeather()` (CLEAR 1, snow kinds 0) is carried in the client
  `View` and interpolated over transitions; cloud deck weights no longer depend on snowfall.
- **Sparse fair-weather sheet**: `tools/make_cloud_textures.py` now also writes
  `clouds_clear.png` (+ `_mask.png`) from the SAME shared `_stratus_fields()` density field as
  `clouds_stratus.png`, just with a higher alpha threshold (sheet coverage 16% vs 36%). Clear
  sky clouds are therefore literally the dense cores of the same cloud banks.
- **Same clumps persist**: `AtmosphereSky.cloudSheetWeights(fairWeather, harshness)` always
  returns weights summing to 1 (`clearWeight`, `stratusWeight`, `mediumWeight`). In the light
  tier (harshness 0..1/3) clear weather renders `clouds_clear` and plain snow renders
  `clouds_stratus` at the same `DECK_LAYERS`/UVs/drift, so a clear<->snow transition grows or
  shrinks the fringes of the same cloud clumps in place - they never teleport or vanish - and
  they keep drifting with the wind until they pass out through the horizon haze. Medium,
  heavy and blizzard crossfade as before and every deck weight stays non-zero.
- Sky palette, stars (full Milky Way in clear weather gaps), fog visibility, snow passes,
  slanted snow canopy and 3D fog volume are still driven by the precipitation `snowfall`
  profile: clear keeps blue day sky, 20 km air, no snow and no volumetric fog.
- Normal (non-Snow) overworlds keep the previous behavior: clear vanilla weather = cloudless
  sky; rainfall brings the cloud deck. Logs add `fairWeather=`, `cloudSheet=`
  (`FAIR_WEATHER_SPARSE` / `SNOW_DECK` / `CLEAR_TO_SNOW_BLEND`) and `cloudsAlwaysPresent=true`
  to the `realistic cloud deck active` line; `AtmosphereSkyTest` covers the cloud weights.

### Round 21: sky line from the slanted snow ceiling + static star sphere + render optimization (2026-12-30)

User request: "i still see a line in the sky, i think its from the side ways snow, something
about it is wrong, and then also its a bit laggy, with the stars, so make sure that star pic
is more like a saved big image rather than rendered in real time, and optimize the snow render
and cloud renders too."

- **Sky line root cause (slanted canopy density step):** a raycast simulation of the slanted
  canopy showed the old asymmetric layer band (`-8..+14`, 23 sheets) draws a visible flake
  density step along the plane-parallel sky curve: rays just above the curve cross only the
  above-eye sheets (14), rays just below only the below-eye sheets (8) - a ~1.75x density
  jump reads as a diagonal/curved line across the snow sky in every weather tier. The band is
  now **symmetric** (`-12..+12`, 25 world block layers, thin `0.15` block eye clearance):
  above/below counts differ by at most one layer (~8%), and the simulation shows a continuous
  volume with no line in plain, medium, heavy and blizzard snow. The slant itself is
  unchanged (24 degrees along the fixed world diagonal, parallel across every block column,
  world-anchored, per-layer downhill drift headings).
- **Stars are a saved image on a static GPU sphere:** `SnowSkyRenderer` no longer rebuilds a
  4608-vertex star mesh with trigonometry every frame. The NASA Deep Star Maps 2020 2048x1024
  `starmap.png` asset is mapped once onto a static `VertexBuffer` (`VertexBuffer.Usage.STATIC`,
  48x24 equatorial sphere, `POSITION_TEX`). Each frame only computes the sidereal rotation
  matrix, the equatorial world-up vector and two uniforms, then issues one
  `VertexBuffer.drawWithShader` call. The new registered core shader `snow:starfield`
  (`SnowShaders` + `assets/snow/shaders/core/starfield.{json,vsh,fsh}`) evaluates the horizon
  extinction on the GPU (`smoothstep(0.02, 0.30, dot(normalize(Position), UpDir))`, identical
  to `AtmosphereSky.starHorizonExtinction`) and scales by `StarVisibility`, preserving the
  smooth horizon fade with zero per-vertex CPU math.
- **Snow canopies:** the radial ring table (7 rings x 25 columns) is built once per pass, each
  layer computes its 175 unique vertex positions/UVs/alphas once and quads reference them
  (no trig/slant/UV math per corner), 24 segments instead of 32, and the fog fade for every
  vertex is a 256-entry precomputed `WeatherFog.SnowflakeFade` lookup instead of three
  `Math.exp` calls. 14,400 emitted vertices per pass with no `Math.exp`/`Math.sqrt` per corner;
  `LevelRendererWeatherMixin` uses the same fade table for the vanilla snow columns.
- **Cloud decks:** 11 precomputed elevation rows (10 bands instead of 13), 28 segments instead
  of 40, `CloudLayer` rotations computed once at class init, and normal/haze profiles plus a
  unique per-layer vertex table (11 x 29 = 319 vertices) computed once and reused by every
  quad (no per-corner sin/cos/division). UV projection, crossfade weights and horizon haze
  are unchanged.
- **Sky dome:** 12 rings x 24 segments (down from 18 x 36) and the gradient color is evaluated
  once per ring per frame (12 `skyColor` calls instead of per corner), 1152 vertices.
- **3D fog volume:** `SnowFogVolumeRenderer` now uploads one white unit-sphere VBO (10 rings x
  20 segments, 800 quad vertices) once and draws each of the 32 translucent shells with a
  scale matrix and shader-color `(fog RGB, shell alpha)` - zero per-frame sphere vertex
  generation or upload (previously ~49k vertices / 1.2 MB every frame). Shell radii and
  extinction alphas are unchanged.
- **Tests:** `WeatherFogTest.precomputedSnowflakeFadeLutMatchesAnalyticCurve` checks the LUT
  against the analytic curve for all four tiers (tolerance 0.005). Logs add
  `symmetricLayers=true precomputedFadeLut=true uniqueVertexPass=true` (canopy),
  `starRenderMode=STATIC_GPU_BUFFER+GPU_EXTINCTION_SHADER perFrameStarMeshBuilds=0` and
  `skyDome=12x24` (sky), `elevationBands=10 segments=28 cachedLayerRotations=true` (clouds),
  and `staticVbo=true drawCalls=32 perFrameSphereMeshBuilds=0` (volume fog).

### Round 22: remove sideways snow (vertical columns only), additive sun/moon shader, 2D cloud planes with depth (2026-12-30)

User report: "1. Remove the sideways snow, only vertical snow layers 2. the moon is weird, like
there is balck background behin the moon, make sure its just the moon and in the gallazy sky
3. make sure clouds are 2D and have depth".

- **Sideways snow removed - vertical snow columns only:** the slanted/overhead
  `SnowCanopyRenderer` (plus the now-unused `CanopySlant`/`CanopyDrift` helpers and their
  tests) is deleted and no longer called from `LevelRendererWeatherMixin`. Snow is rendered
  only by the vanilla vertical snow-column renderer (`LevelRenderer.renderSnowAndRain`),
  keeping the dense/blizzard/extra snow sheets, 1.0x-1.2x virtual speed, blizzard flow
  coherence, per-vertex fog fade lookup and full-bright pure-white flakes. This removes the
  tilted sheet surface behind the sky line for good.
- **Moon (and sun) black square fixed:** root cause was `ShaderInstance.apply()` applying the
  shader JSON's `"blend"` block on every draw. Vanilla `position_tex.json` declares normal
  alpha blending, so it overwrote our additive GL blend and rendered the opaque black
  background of the RGB `moon_phases.png` / `sun.png` textures as a black square around the
  moon. Added `snow:celestial` (`assets/snow/shaders/core/celestial.{json,vsh,fsh}`), a
  `position_tex` equivalent whose JSON explicitly declares additive blending
  (`srcrgb=srcalpha, dstrgb=one, srcalpha=one, dstalpha=zero`); registered in `SnowShaders`
  and used for both sun and moon billboards. Also gave `snow:starfield` an explicit additive
  `"blend"` block (previously missing -> its default state disabled blending, letting the
  opaque starmap background overwrite the sky dome). The moon now draws as just the moon (and
  its soft vanilla glow) floating in the additive Milky Way sky.
- **Clouds are 2D sheets with depth:** every cloud compositing layer is a flat 2D cloud plane
  projected by ray-plane UVs, now at its own altitude: main deck layers at 236 / 216 / 200
  blocks (`altitudeOffsetBlocks` 36 / 16 / 0) and low scud layers at 184 / 170 blocks
  (`SCUD_BASE_HEIGHT` 170 + 14 / 0). Higher/farther sheets are drawn first with lower alpha;
  lower/nearer sheets are denser, giving real multi-altitude depth and parallax while each
  layer stays a 2D plane. UV projection, wind-aligned layers, crossfades and horizon haze
  are unchanged. Logs add `cloudGeometry=2D_PLANAR_SHEETS multiAltitudeDepth=true
  deckAltitudes=[236.0, 216.0, 200.0] scudAltitudes=[184.0, 170.0]` and the sky log adds
  `celestialShader=ADDITIVE_NO_BLACK_BOX`; client weather logs now say
  `overheadCanopy=false verticalSnowOnly=true`.

### Round 23: smooth realistic cloud sheets, default 3D volumetric clouds, Video Settings 3D/2D toggle (2026-12-30)

User report: "the clouds are also too blcky, they should be smooth, and they are too scattered
right now, make sure we use real cloud lookings and from there we implement" plus "i dont want
2d, make a configuration in video settings or somewhere so we can turn it to 3d or 2d, default
is 3D with depth".

- **Smooth realistic cloud morphology:** `tools/make_cloud_textures.py` was rewritten and all
  `clouds_*.png` + `*_mask.png` regenerated (1024x1024, tileable). The old cellular Worley
  clumps were replaced by large wind-elongated domain-warped cloud banks combined with
  heavily Gaussian-blurred low-frequency soft billows (no hard cellular grid, no ragged
  speckles), wide smoothstep thresholds and a final periodic blur for soft anti-aliased
  edges. Fair-weather clouds (`clouds_clear.png`) are the dense cores of the SAME stratus field
  after an extra wide periodic blur (radius 22) that dissolves isolated small puffs, so clear
  weather has large coherent clouds (23% coverage) instead of scatter; plain snow stratus is
  49% coverage; medium/heavy/blizzard are smooth altostratus / nimbostratus / wind-streaked
  storm decks (no golf-ball cells); scud is soft wind-stretched shreds.
- **Default cloud mode is 3D with real depth:** new pure `core/CloudRenderMode` (default
  `THREE_D`, parses `2D`), `core/CloudVolume` (3D deck slab = 5 slices across 16 blocks,
  scud = 4 slices across 8 blocks; slice spacing = thickness/count; bell-shaped
  `sin(pi*t)` per-slice weights normalized by `weightNorm` with total optical depth
  1.45 deck / 1.25 scud; per-slice vertical shade 0.82..1.0 in round 23, upgraded to 0.80..1.0 with a cool underside tint in round 24). Every cloud compositing layer
  (`236/216/200` blocks main deck, `184/170` scud) is now a true vertical cloud slab instead
  of a single flat plane: slices overlap in altitude with soft top/bottom fade, slight
  per-layer shading and depth/parallax. 2D mode is the same renderer with one slice
  (`sliceCount=1`, spacing 0, weightNorm 1) at the layer's own altitude - the old flat
  multi-altitude 2D planes.
- **Per-fragment GPU cloud shader (`snow:clouds`):** registered in `SnowShaders` as
  `assets/snow/shaders/core/clouds.{json,vsh,fsh}`. A static camera-centered unit-direction
  dome VBO (18 elevation rows x 40 segments, built once, `DefaultVertexFormat.POSITION`) is
  drawn through `VertexBuffer.drawWithShader(poseStack.last().pose(), projectionMatrix,
  shader)`. The vertex shader scales the unit direction by the `DomeRadius` uniform; the
  fragment shader normalizes the interpolated ray per pixel, intersects it with every slice
  plane of the layer's slab, computes world-anchored rotated planar UVs and samples the cloud
  sheet per slice, composites front-to-back with the bell alpha profile and vertical shading,
  and applies the exact horizon haze fade (`1 - smoothstep(0, 0.42, asin(dir.y))`) for normal
  and haze passes. No coarse polygon UV projection and zero per-frame vertex generation, so
  cloud edges are mathematically smooth at every screen resolution. `clouds.json` declares
  normal alpha blend (`srcalpha`, `1-srcalpha`) because `ShaderInstance.apply()` enforces JSON
  blend on every draw (same gotcha as round 22). The old CPU flat-plane path is kept only as
  an automatic fallback if the shader or dome VBO fails to load.
- **Video Settings toggle + config:** `client/SnowVideoSettings` subscribes to
  `ScreenEvent.Init.Post` and adds a `SnowButton` labeled `Snow clouds: 3D` (cycles
  `3D <-> 2D`) beside vanilla Done on `VideoSettingsScreen` (`x = width/2 + 100 + 8`,
  `y = height - 27`, width <= 136). `client/SnowClientConfig` owns
  `config/snow-client.json` (`cloudMode`: "3D" default / "2D", plus existing `resetMenuWorld`
  and `menuWorldSource` keys, preserving unknown keys); `MenuWorldController` now reads its
  menu-world keys through it. Clicking saves immediately and `SnowCloudRenderer` picks up the
  mode next frame. Older configs get `"cloudMode": "3D"` added on first load.
- **Logs:** client config `[snow] client config loaded ... (cloudMode=THREE_D)` /
  `created client config` / `client config upgraded with cloudMode=...`; toggle
  `[snow] Video Settings cloud toggle added ... initialMode=... defaultMode=3D` and
  `[snow] cloud render mode set to ... and saved to ...`; renderer activation
  `cloudMode=THREE_D cloudGeometry=3D_VOLUMETRIC_SLAB shaderPath=true staticDomeVbo=true
  perFrameVertexBuilds=0 elevationBands=18 segments=40 sliceCountDeck=5 sliceCountScud=4
  deckThicknessBlocks=16.0 scudThicknessBlocks=8.0 sliceSpacingDeck=3.2 ... deckWeightNorm=...
  scudWeightNorm=...`; 2D mode logs `cloudGeometry=2D_PLANAR_SHEETS` with
  `sliceCountDeck=1 sliceCountScud=1 deckThicknessBlocks=0.0`; shader unavailable logs a
  one-time WARN and `2D_PLANAR_SHEETS_LEGACY_FALLBACK`. Static dome upload logs
  `[snow] static cloud dome uploaded once: vertices=2880 (18 elevation rows x 40 segments)
  mode=STATIC_GPU_BUFFER perFrameCloudMeshBuilds=0`.
- **CI / jar:** round 23 green on run **52666771130** (84 tests incl. new `CloudVolumeTest` 6
  tests; `BUILD SUCCESSFUL`). Jar sha256
  `efb8fc942a860708eea110f18092984d656d5e8955f04e4bb40cb02598df97fa` (6,438,928 B) installed
  in Prism `1.20.1 forge`; previous `1f8cda45...` backed up as
  `snow-jar-backups/snow-1.20.1-forge-1.0.0-1f8cda45.jar`. Jar verified to contain all 12
  cloud PNGs, `clouds.{json,vsh,fsh}`, `SnowClientConfig`, `SnowVideoSettings`,
  `CloudRenderMode`, `CloudVolume`; bytecode confirms `snow:clouds` registration and all
  uniform names; refmap still maps `renderClouds` -> `m_253054_`. PENDING USER RETEST:
  clouds should look smooth and coherent (no blocky cells/scatter); default 3D shows
  volumetric clouds with depth; Video Settings has `Snow clouds: 3D` button that switches to
  `2D` and persists across restarts; `/snowweather` unchanged; check `latest.log` for
  `cloudMode=THREE_D cloudGeometry=3D_VOLUMETRIC_SLAB`, `static cloud dome uploaded once`,
  no `snow:clouds shader/dome unavailable` warning and no `Mixin apply failed`.

### Round 24: realistic Alaska cloud morphology + wind-sheared rounded volumetric clouds (2026-12-30)

User report after round 23 shipped: "its great! But the clouds still feel fake, make them more
realistic and feel like real clouds in alaska".

- **Root cause of the remaining "fake" look:** round-23 sheets were large smooth blurred
  blobs (few huge low-frequency billows), and the 3D shader sampled the identical 2D
  texture at every slice, so a cloud was effectively a soft 2D silhouette extruded
  vertically with only a linear brightness ramp. At Minecraft's world scale those giant
  smooth forms read as soft painted blobs rather than layered, billowing clouds.
- **Reference basis (Alaska cloud regimes + rendering technique):** cloud types and lighting
  are grounded in the [NOAA NESDIS cloud types guide](https://www.nesdis.noaa.gov/about/k-12-education/atmosphere/types-of-clouds)
  and the [WMO International Cloud Atlas](https://cloudatlas.wmo.int/en/home.html) (low
  stratocumulus/cumulus, straightfied pannus/scud shreds, middle altocumulus/altostratus with
  lenticular lens/almond forms, thick nimbostratus), and in
  [NASA Earth Observatory, "Clouds Hover Over the Alaska Peninsula"](https://science.nasa.gov/earth/earth-observatory/clouds-hover-over-the-alaska-peninsula-154162/)
  (April 14, 2025; image April 7, 2025): winds crossing the Alaska Peninsula's mountainous
  terrain produced long, sharp-edged standing-wave clouds - the inspiration for the
  wind-stretched wave-roll field in the broken and medium layers and the wind-aligned layer
  rotations/drift. For the layered-slab rendering approach (low-altitude stratus-style cloud
  decks traded against cost) we referenced Guerrilla Games,
  ["The Real-Time Volumetric Cloudscapes of Horizon Zero Dawn"](https://www.guerrilla-games.com/read/the-real-time-volumetric-cloudscapes-of-horizon-zero-dawn)
  (2015); our implementation is a lightweight homogeneous ray-plane slice stack (static dome
  VBO + front-to-back per-pixel slice compositing + automatic flat fallback), not a
  noise-volumetric raymarcher. Before commit, a Python perspective simulator using the exact
  shipped geometry (deck shear 12 blocks, scud shear 7 blocks, wind angle 0.60 rad) was used
  to check the 3D look alongside the 2D sheet previews.
- **Multi-scale Alaska cloud morphology (`tools/make_cloud_textures.py`):** all six cloud
  sheets and their white-RGB mask twins were regenerated (1024x1024, tileable). Each sheet
  now combines large wind-elongated coverage banks with widely Gaussian-blurred and
  domain-warped soft billows at FOUR scales (5x4, 11x8, 23x17 and 46x34 cells), warped
  fine fBM detail and a broad wind-stretched lenticular wave field (weights: 0.40 cover,
  0.18/0.14/0.12/0.04 billows, 0.075/0.025/0.005 fBM, 0.035 waves for the broken decks).
  No cellular grid survives the blur/warp, and no hard blocky cells or speckle scatter are
  reintroduced, but the extra medium/small billows give puffy three-dimensional detail at
  in-game scale. Shared field seed 3301: `clouds_stratus.png` is broken stratocumulus
  (alpha>0.1 coverage 49%) and `clouds_clear.png` is the higher-threshold core of the SAME
  field plus a large-scale coverage gate (smoothstep on the coverage bank, so isolated
  fair-weather specks are removed) at 23% coverage - coherent fair-weather cumulus banks on
  the same positions that grow during clear<->snow transitions. `clouds_medium.png` is a
  layered wavy altocumulus/altostratus veil (wave 0.36 + billows + fine detail),
  `clouds_heavy.png` a thick textured nimbostratus deck (darker, stronger billows),
  `clouds_blizzard.png` a dark wind-stretched storm deck (stretch 1.8, strongest waves) and
  `clouds_scud.png` sparse ragged low pannus shreds (29% coverage).
- **Photographic baked lighting (`shaded_rgb`):** three blurred-density height levels
  (radii ~11 / 4.8 / 2.0 px) are lit with upper-left Lambert terms (46 / 85 / 130 slopes,
  mixed 0.44/0.35/0.21), plus thick-core darkening, broad and fine mottling, low-weight
  grain, bright rim lift on thin cloud edges and a cool blue-grey shadow tint (shadows pull
  red down, blue slightly up) - bright billowing ridges, soft cool bases, no flat grey blobs.
- **Volumetric 3D cloud shader upgrades (`snow:clouds`):** `clouds.fsh` now (1) shears 3D
  slices downwind by `SliceShearBlocks` (12 blocks for the main deck, 7 for scud, applied as
  `(t-0.5)` along `WindDirX/Z` - upper slices shift downwind so the cloud leans and shows
  real parallax instead of stacking identical silhouettes); (2) rounds the 3D silhouette by
  raising the alpha threshold on outer slices (`0.04 + 0.16*|2t-1|` through a smoothstep to
  0.92), so top/bottom slices shed faint wisps while the center stays full and the cloud
  bulges like a billowing volume; (3) adds a cool underside tint to the vertical volume
  lighting (`mix(0.80,1.0,t)` shade and `mix(vec3(0.78,0.83,0.91), vec3(1), t)` tint). 2D
  mode (`sliceCount=1`) skips shear, rounding and tint so it remains the exact flat textured
  sheet. New `clouds.json` uniforms `SliceShearBlocks`, `WindDirX`, `WindDirZ` (normal alpha
  blend retained; legacy CPU fallback retained). `CloudVolume` adds
  `DECK/SCUD_SLICE_SHEAR_BLOCKS`, `SLICE_EDGE_CENTER_THRESHOLD` /
  `SLICE_EDGE_OUTER_THRESHOLD_DELTA`, `sliceShearBlocks(...)`, `sliceEdgeThreshold(t)` and
  updates `sliceShade` to 0.80..1.0 - mirrored in the GLSL constants and unit-tested.
- **Logs:** renderer activation line now adds `sliceShearDeck=12.0 sliceShearScud=7.0`
  (0.0 in 2D) and `roundedVolumeEdges=true coolUndersideTint=true` alongside the existing
  `cloudMode=... cloudGeometry=... sliceCountDeck=5 sliceCountScud=4 ...`; toggle/config/
  dome logs unchanged.
- **CI / jar:** round 24 green on run **52728171567** (`BUILD SUCCESSFUL`, 86 JUnit tests
  incl. `CloudVolumeTest` 8 with new shear/rounded-edge tests). Follow-up commit `c45cc77`
  added `CloudShaderSyncTest` (2 tests, CI run **52733535782** green, 88 JUnit tests total)
  which reads the shipped `clouds.fsh` / `clouds.vsh` / `clouds.json` resources on the test
  classpath and asserts the GLSL rounded-edge/shade/tint literals and every uniform
  declaration still match `CloudVolume` and the renderer interface - CI has no GL context,
  so this is the compile-time guard against shader/Java drift. Jar sha256
  `830dc3439c8d31adcbfb3837df81a1b3d1dc1b84bc4f2ec46f332327b05374b8` (9,609,727 B) verified
  to contain all 12 regenerated cloud PNGs, the updated `clouds.{json,vsh,fsh}` and new
  `CloudVolume` methods; `javap` confirms `SliceShearBlocks`, `WindDirX`, `WindDirZ` uniform
  sets, shear constants 12/7, edge threshold 0.04/0.16, shade 0.80..1.0; refmap still maps
  `renderClouds` -> `m_253054_`. Installed in Prism `1.20.1 forge`; previous
  `efb8fc94...` backed up as `snow-jar-backups/snow-1.20.1-forge-1.0.0-efb8fc94.jar`.
  PENDING USER RETEST: clouds should read as detailed, layered Alaska-style clouds (puffy
  lobed stratocumulus/cumulus banks, dramatic textured overcast, no giant smooth blobs and
  no blocky/scattered cells); default 3D shows wind-sheared, rounded volume edges with cool
  blue-grey undersides; Video Settings `Snow clouds` 2D toggle still flat/persisted; clouds
  still drift in clear weather; `/snowweather` and snow/moon/galaxy/fog unchanged. Check
  `latest.log` for `sliceShearDeck=12.0 sliceShearScud=7.0 roundedVolumeEdges=true
  coolUndersideTint=true`, `cloudMode=THREE_D`, `static cloud dome uploaded once`, no
  `snow:clouds shader/dome unavailable` and no `Mixin apply failed`.

### Round 25 - large non-patterny Alaska clouds + thick warped 3D volumes

User feedback after round 24: *"it does not feel 3D, also clouds too small and too patterny"*.
Round 25 replaces the small multi-scale pebbles with huge coherent cloud masses and makes the
3D volume far deeper and visibly shaped at every altitude:

- **Large cloud masses, no small repeated cells (`tools/make_cloud_textures.py`):** the old
  23x17 / 46x34 / 45x33 cellular billows and 30..80 frequency grain are deleted. Cloud
  structure now comes only from broad wind-stretched FFT fBM coverage banks, three LARGE
  blurred/domain-warped rounded billow scales (3x2, 6x4, 10x7 cells) and broad lenticular
  waves. Shared seed 3401: `clouds_clear.png` is giant isolated cumulus banks (alpha>0.1
  coverage 23%, mean 0.17) and `clouds_stratus.png` the same field opened into giant broken
  banks (coverage 50%, mean 0.44); `clouds_scud.png` is large low shreds (coverage 24%).
  `clouds_medium.png` / `clouds_heavy.png` / `clouds_blizzard.png` are full rolling decks
  with broad billows (no pebble grid) and VARIABLE alpha (medium 0.46..0.97, heavy
  0.52..0.985, blizzard 0.58..0.995; mean 0.78 / 0.73 / 0.81) so the volume shader can carve
  real rounded lobes. Baked lighting (`shaded_rgb`) still uses three blurred density height
  levels but weighted to the large body (radii 18-24 / 6.5-8.0 / 3.0-3.4 px, slopes
  46-62 / 78-100 / 114-138, mixed 0.58/0.30/0.12) for strong sunlit white tops versus
  shaded cool blue-grey undersides. All 12 cloud PNG + mask files regenerated.
- **Much bigger in-world scale and real multi-altitude depth (`SnowCloudRenderer`):** the
  three deck layers now sit 82 / 40 / 0 blocks above base 200 (centres **282, 240 and 200**
  blocks, non-overlapping 34-block slabs) with distinct tile scales **3400 / 2200 / 1400**
  blocks (was 3180/1860/1080), distinct rotations (-WIND+0.22 / -WIND-0.17 / -WIND+0.04),
  distinct UV offsets, alpha scales **0.50 / 0.68 / 0.90** and drift scales 1.20 / 0.86 /
  1.00. High clouds are a thinner far veil, low clouds are nearer and heavier - overlapping
  cloud masses visibly live at different depths and shift with parallax when moving. Scud
  base 166 (layers at 180 and 166 blocks, tiles 1300/800, 12-block slabs). The reachable
  cloud dome radius is `min(3072, 0.92 * renderDistanceChunks * 64)` = **1884 blocks at 32
  chunks**, smaller than both the 3400 and 2200 tiles, so the far and middle decks never
  repeat inside the visible dome (the nearer 1400 tile repeats but is mixed with those two).
- **Thicker, warped, visibly shaped 3D volumes (`CloudVolume` + `clouds.fsh`):** deck slabs
  are now **34 blocks thick with 8 slices** (was 16/5), scud **12 blocks / 5 slices** (was
  8/4). Slice weights use a broad square-root bell `sqrt(sin(pi*t))` (weight scales 1.55 /
  1.45) so outer slices carry real silhouette mass instead of hairline fringes. New uniform
  `SliceWarpBlocks` (34 deck / 14 scud) slides upper slices sideways perpendicular to the
  wind in addition to the 28/12-block downwind shear, so every altitude samples different
  cloud structure (lumpy evolving sides, not an extruded cutout). Outer-slice edge alpha
  carving is much stronger: threshold `0.06 + 0.42*|2t-1|` (outer 0.48) through smoothstep to
  0.92, which trims variable-density overcast into rounded billowing pockets. Vertical
  volume shade is `mix(0.78, 1.0, t)` with cool underside tint `mix(vec3(0.82, 0.88, 0.97),
  vec3(1.0), t)`. 2D mode (`count == 1`) skips shear, warp, rounding and tint and remains
  the exact flat multi-altitude sheet; legacy CPU fallback and normal alpha blend in
  `clouds.json` are unchanged.
- **Preview / simulation evidence:** regenerated with
  `python3 tools/make_cloud_textures.py --preview /tmp/snow-r25/actual_preview` on 2026-12-31
  (outputs: clear `alpha>0.1=0.23 mean=0.17 rgbVis=0.929`; stratus `0.50/0.44/0.899`;
  medium `1.00/0.78/0.893`; heavy `1.00/0.73/0.784`; blizzard `1.00/0.81/0.572`; scud
  `0.24/0.21/0.746`; 12 PNG/mask files written). Sheet previews (`/tmp/snow-r25/final_sheet.png`)
  show large smooth cumulus/stratus masses with strong sunlit tops and shaded bases, broad
  rolling overcast billows and no pebble grid. A Python perspective simulator
  (`/tmp/snow-r25/persp_final.py`) uses the exact shipped Round-25 textures and constants
  (8 slices / 34 blocks, scud 5/12, sqrt bell, shear 28/12, warp 34/14, edge 0.06/0.42,
  shade 0.78, layers 282/240/200 + scud 180/166, tiles 3400/2200/1400) to sanity-check
  layered depth/coverage before commit; like Round 24, CI has no GL context, so the final 3D
  look is confirmed by the user's in-game retest.
- **Tests / CI:** code commits `7c51b4c` + `d3eefe9`; code run **52757791246** green (all
  JUnit suites incl. updated `CloudVolumeTest` broad sqrt bell / cross-wind warp and
  `CloudShaderSyncTest` constants/sqrt/warp/`SliceWarpBlocks` uniform; first run 52756506423
  failed only on an even-slice middle-slice symmetry assertion, fixed in `d3eefe9`). Docs
  runs **52759693796** (`b1b5310`) and **52869154120** (`c1a0d37`, current HEAD with reference
  basis + reachable dome-radius docs) also green. Built jar size 8,029,120 B; code-run jar
  (d3eefe9) sha256 `76d464a13601a868469db91966ed03ece26ed460ee63bd218b7870636f674609`,
  final HEAD jar (c1a0d37, same bytecode except Javadoc line-number shifts in the 3
  SnowCloudRenderer classes + manifest) sha256
  `e33329c7e0a23bbe4679f474beb7a3888ae5ba48459018e3b2a157b3bb931b13`. Verified on the
  artifact: all 12 new cloud PNGs/masks, `clouds.{json,vsh,fsh}` with `SliceWarpBlocks`
  default 34.0, `CloudVolume` bytecode calling `Math.sqrt` and new `sliceWarpBlocks` method,
  renderer setting `SliceWarpBlocks`, refmap `renderClouds -> m_253054_` intact. Final jar
  installed in Prism `1.20.1 forge` (installed hash re-checked `e33329c7...`) and copied to
  `Snow-jars/snow-build-1.20.1-forge/snow-1.20.1-forge-1.0.0.jar` (+ legacy
  `Snow/Snow-jars/...`); previous round-24 jar `830dc343...` backed up as
  `snow-jar-backups/snow-1.20.1-forge-1.0.0-830dc343.jar`.
  PENDING USER RETEST: clouds should look much larger, smoother and non-patterny (few giant
  Alaska-style cumulus/stratus banks, broad rolling overcast rather than pebbles), and default
  3D should read as thick billowing layers at visibly different heights with strong shaded
  bases and bright tops; Video Settings `Snow clouds: 2D` toggle still flat/persisted, clouds
  still drift in clear weather, moon/galaxy/fog/snow/weather unchanged. Check `latest.log`
  for `sliceCountDeck=8 sliceCountScud=5 sliceShearDeck=28.0 sliceWarpDeck=34.0
  roundedVolumeEdges=true deckThicknessBlocks=34.0`, `deckAltitudes=[282.0, 240.0, 200.0]`,
  `cloudMode=THREE_D`, no `snow:clouds shader/dome unavailable`, no `Mixin apply failed`.

**Reference basis (Round 25):** the Round-23/24 primary sources remain NOAA NESDIS cloud
types, the WMO International Cloud Atlas, NASA Earth Observatory's "Clouds Hover Over the
Alaska Peninsula" (2025-04-14) and Guerrilla Games' "The Real-Time Volumetric Cloudscapes of
Horizon Zero Dawn" (13 May 2015, article page re-read 2026-12-31), which describes a
volumetric cloud shader that models, animates and lights thick billowy cumulus with
directable shapes. Round 25's per-height shape evolution (wind shear + cross-wind slice
warp), broad square-root slice weighting and outer-slice alpha erosion follow that
volumetric shape/erosion idea, adapted to this sliced-sheet shader and tuned with local
Python previews/statistics; the specific constants (34/14 warp blocks, 0.06/0.42 edge
thresholds, 34-block slabs, sqrt bell) are our own tuned choices rather than copied values
from the article.

### Round 26 - continuous sky-wide 3D cloud volume + 10-second render lag profiler (2026-12-31)

User feedback after round 25: *"THe clouds seem to still be 2D despite in 3D, this is because they
only have one specific height, like it looks like one layer from down below, instead, a better
design is to actually make the entire sky a cloud, but the cloud is thin, like its there but its
not that heavy, and other places it is heavy and then its thick with real height increases too.
Then i noticed an issue with fps, its really laggy for some reason, add lag meters to log and
figure out what things are taking the most time to process in a frame, like every 10 seconds we
do a log of each render process to see what items are taking the longest to render to figure out
teh lag"*.

- **One continuous 3D cloud field (default 3D mode):** the round-25 fixed-height slabs
  (3 deck layers at 282/240/200 blocks, 8 slices each + 2 scud layers, normal + mask passes)
  are gone. The whole sky between `CloudVolume.DECK_MIN_ALTITUDE` **158** and
  `DECK_MAX_ALTITUDE` **298** blocks is one continuous raymarched cloud volume per active deck
  (`clouds.fsh`, 18 samples, one draw call, horizon haze merged into the same fragment pass).
  Each sample reads the cloud sheet's alpha and baked luminance and computes a local `shape`
  (`smoothstep(0.12, 0.88, alpha) * (0.55 + 0.45 * relief)`): low-alpha/dim locations remain
  thin, light, short cloud near the middle altitude (23.8 blocks thick near 198.6..222.4),
  while dense bright cloud cores grow thick towers **23.8..135.8 blocks thick**, extending both
  downward (base drops from 198.6 to 160.8) and upward (top rises from 222.4 to 296.6). A smooth
  vertical profile (rise 0.14, fall from 0.58), Beer-Lambert extinction 0.06/block, height shear
  (36 blocks) + cross-wind warp (40 blocks), vertical shading (0.62..1.0, cool underside
  `(0.80, 0.86, 0.97)` to white top) and the shared atmosphere cloud tint make the mass read as
  real height variation from below and from the side instead of one flat height. Scud uses its
  own low continuous volume (132..210, shear 20/warp 22, tile 900) when heavy/blizzard is active;
  the main deck uses a single 2000-block world tile (larger than the 1884-block reachable dome
  at 32 chunks, so it never repeats).
- **2D mode unchanged:** `Volume3D < 0.5` keeps the accepted flat multi-altitude sheets with
  normal + mask passes, exact flat alpha/color, Video Settings `Snow clouds: 3D / 2D` toggle and
  persisted `config/snow-client.json` `cloudMode`; legacy CPU fallback and explicit normal alpha
  blend in `clouds.json` are unchanged.
- **Performance:** the old 3D path could submit up to ~10 normal+haze draws per frame
  (3 layers + 2 scud layers × both passes during blizzard/transitions) and up to 48 weighted
  slice texture samples per pixel (8 slices × 3 layers × 2 passes). Round 26 draws **1 volume
  per active deck** (settled: 1 draw; blizzard/blizzard transition: 2 draws incl. scud) with
  **18 samples** and early-outs/discards for non-cloud rays and opaque accumulation; the fog
  renderer reuses one scale matrix instead of allocating one per shell per frame. The leftover
  actual in-game bottleneck is measured by the profiler below.
- **10-second render lag profiler (`com.snow.core.FrameProfile` + `client.FrameProfiler`):**
  every 10 seconds of rendered frames logs one compact line through slf4j (`latest.log`):
  `[snow] lag profile: window=10.0s frames=600 avgFps=60.0 frameGapAvg=16.67ms frameGapMax=...
  | renderLevelAvg=... renderLevelMax=... (x% of gap) | sky=... [dome=... stars=... celestial=...]
  clouds=... [draw=...] snowWeather=... fogVolume=... other=... | outsideRenderLevel=... |
  top=<stage>(...) | perFrame: cloudDeckDraws=... cloudDrawCalls=... fogShells=... |
  cloudMode=THREE_D`. `LevelRendererFogVolumeMixin` starts/ends the frame around
  `renderLevel`; `SnowSkyRenderer` times sky total and dome/stars/sun+moon; `SnowCloudRenderer`
  times cloud total and draw calls + per-frame deck/volume/draw counts; `LevelRendererWeatherMixin`
  times our vertical snow pass; `SnowFogVolumeRenderer` times the 3D fog shells and counts them;
  `other` is the remainder of `renderLevel`, and `outsideRenderLevel` is frame gap minus
  `renderLevel` (HUD/swap/GPU wait). Timing hooks use only `System.nanoTime()` and primitive
  counters; formatting happens once per 10 s window (report format covered by `FrameProfileTest`).
- **Preview / test evidence:** local Python perspective previews of the shipped constants
  (`/tmp/snow-r26_fwd_tuneC.png`, `/tmp/snow-r26_up_tuneC.png`; exact 0.12/0.88 shape, 0.55/0.45
  relief floor, 0.06 extinction, 18 steps, 36/40 shear/warp, deck ranges) show a continuous
  volume with thin light veils, dense large cloud bodies and overhead height variation; CI has
  no GL context, so final shader look is confirmed in-game. Code commit `e8d8b7a` + test fix
  `c89bca2`; CI run **52884256838** green (94 tests; includes updated `CloudVolumeTest` 11
  tests, `CloudShaderSyncTest` constants/structure/uniform checks and new `FrameProfileTest` 4
  tests). Built artifact `snow-1.20.1-forge-1.0.0.jar` **8,037,889 B**, sha256
  `d4cdb42bf8264ee33bcf539aae9e79f4e8f49808395a93bae36f4bec84f78d4b`; verified contents
  (`FrameProfile`, `FrameProfiler`, updated `clouds.{json,fsh,vsh}`, `CloudVolume` constants,
  `Volume3D`/`VolumeMinAltitude` uniforms), refmap (`renderLevel -> m_109599_`, weather/cloud/sky
  mappings intact) and javap (profiler hooks, volume strings, log format). Installed in Prism
  `1.20.1 forge` with round-25 `e33329c7...` backed up as
  `snow-jar-backups/snow-1.20.1-forge-1.0.0-e33329c7.jar`; copied to
  `Snow-jars/snow-build-1.20.1-forge/`.
  PENDING USER RETEST: 3D clouds should show thin, wispy regions and thick raised cloud towers
  across the whole sky (not one flat height), 2D toggle still flat; after ~10 s in a Snow world
  attach the `latest.log` `[snow] lag profile:` lines (and `realistic cloud deck active ...
  cloudGeometry=3D_CONTINUOUS_VOLUME_FIELD skyWideContinuousVolume=true raymarchSteps=18 ...`)
  plus a small screenshot. `top=clouds` would point at the cloud shader/deck work,
  `fogVolume` at the 32 fog shells, `sky`/`snowWeather` at their stages, `other` at vanilla
  terrain/entities/particles, and high `outsideRenderLevel` at HUD/swap/GPU wait - the profiler
  report will identify which one to optimize next if lag remains.

### Round 27 - realistic volumetric winter clouds from a researched cloud simulator (Cloudscape / Nubis port, 2027-01-02)

User request: *"i want to work on its clouds. Currently the clouds feel too smooth and
unrealistic, i want you to research online to find the most realistic winter cloud or cloud
simulator, and use its code or logic or visuals to make ours more correct and well looking"*.

- **Research and source choice:** compared the open-source volumetric cloud projects and
  picked **Fishypants/cloudscape** (MIT, (c) 2026 Michael Cook, commit
  `3bd765e12016e016c66c17efe46278ca639da3a3`, https://github.com/Fishypants/cloudscape) as
  the primary source: a WebGL2 volumetric sky simulator implementing the Schneider / Nubis
  (Horizon Zero Dawn) cloud model with baked 3D Perlin-Worley + Alligator noise, a weather
  map, curl turbulence and multi-scatter lighting. **SebLague/Clouds** (MIT, (c) 2019
  Sebastian Lague, commit `fcc997c40d36c7bedf95a294cd2136b8c5127009`,
  https://github.com/SebLague/Clouds) was used as the corroborating primary reference for
  the same noise/erosion/light-march recipes. Rejected: Inigo Quilez's Shadertoy clouds
  (CC BY-NC-SA, non-commercial), Better Clouds (MPL-2.0, blocky look), the Nubis asset pack
  (no license). Attribution and full MIT texts: `THIRD_PARTY_NOTICES.md` (also packaged in
  the jar root). Algorithms were reimplemented in Python/Java/GLSL for 1.20.1 Forge; no
  Cloudscape/SebLague source file is copied verbatim.
- **Baked 3D cloud noise (`tools/make_cloud_textures.py`, deterministic):**
  `clouds_shape3d.png` **1536x1408** (12x11 atlas of 128x128 slices = 128³ RGBA: R
  Perlin-Worley, G/B/A three Worley FBM octaves), `clouds_detail3d.png` **512x512** (8x8
  atlas of 64x64 slices = 64³ RGBA Alligator cell detail), `clouds_weather.png` **512x512**
  (R weather coverage clumps, G cloud-type jitter centered on 0.5, B unused) and
  `clouds_curl.png` **128x128** (horizontal/vertical curl noise signed around 0.5, decoded
  `rgb*2-1`). Re-running with `--skip-legacy` reproduces identical sha256 hashes
  (`4055d45c...` shape, `00601e67...` detail, `6b760200...` weather, `88695e02...` curl).
  The accepted 2D tier sheets are untouched.
- **True 3D volume in default 3D mode (`CloudVolume` + `clouds.fsh`):** the round-26
  single-sheet alpha/relief `shape` hack is gone. The whole deck `158..298` blocks is one
  continuous raymarched volume (optional low scud volume `132..210` during heavy/blizzard)
  with 3D noise: weather coverage remap (`threshold = 1 - coverage*1.3`, smoothness 0.45),
  cloud type 0 stratus -> 0.5 stratocumulus -> 1 cumulus vertical profiles, cloud type
  jitter from the weather G channel, Perlin-Worley base (`remap(shapeR, fbm-1, 1, 0, 1)`,
  FBM weights 0.625/0.25/0.125), coverage shrink toward the cloud top, two-stage Alligator
  detail erosion (mid 0.11 + fine 0.78, ~0.11 threshold skip, wispy near base via
  `h*8` flip, billowy above), curl turbulence warp (tier turbulence, 0.7 fade with height),
  sharpness ramp (width 1.0 -> 0.03, cut 0.05) and density cut 0.002.
- **Minecraft-calibrated geometry and extinction:** horizontal noise tiles follow
  Cloudscape's km-to-blocks 1:1 (shape 2000, mid 1400, fine 380, weather 3000, curl 1200;
  scud shape 1100, mid 650, fine 220, curl 800) while vertical tiles are compressed for the
  140-block lid (shape 240, mid 170, fine 52; scud 180/120/40). Extinction is calibrated so
  the thinner lid keeps Cloudscape's vertical optical depth:
  `sigma = 45 * density * 2.9 / rangeBlocks` (deck range 140; e.g. snow density 0.20 ->
  0.1864/block, blizzard 0.28 -> 0.261/block; scud range 78). Shear 28/14 blocks, curl warp
  70/18 deck and 45/12 scud.
- **Lighting (Cloudscape/Nubis recipe):** dual-lobe Henyey-Greenstein phase (g 0.82 forward
  + -0.25 back, forward mix 0.72; octave scales 1.0/0.5/0.25), three-octave multi-scatter
  Beer (weights 1/0.5/0.25, extinction scales 1/0.5/0.25), directional powder
  (`0.6*clamp(0.5-0.5*cos)+0.2`, `1-exp(-sE*0.15)`), Nubis crease in-scatter (density-depth
  + height powers, crease strength per tier) applied to both sun and ambient light,
  ambient top `cloudTint*brightness*0.90` / bottom `*(0.47,0.50,0.55)` and sun
  `cloudTint*brightness*0.42`. Up to 32 primary steps (adaptive 0.5..1 over 2400 blocks,
  interleaved gradient noise jitter, 2x empty-space skip, early-out below 0.01
  transmittance), 4 light-march steps (start 9 blocks, growth 1.9; detail erosion for the
  first two steps, base shape after). Horizon haze merges into the same fragment pass.
- **Weather tier presets (`CloudVolume.CLEAR/SNOW/MEDIUM/HEAVY/BLIZZARD/SCUD`), interpolated in
  place across transitions:** CLEAR (.52/.68/.19/.52/.85/.78/1.00/.85), SNOW
  (.58/.45/.20/.46/.85/.82/.98/.85), MEDIUM (.80/.16/.12/.38/.65/.72/.94/.78), HEAVY
  (.93/.30/.24/.42/.80/.86/.82/.80), BLIZZARD (1.00/.34/.28/.50/1.00/.90/.68/.85), SCUD
  (.60/.45/.20/.62/1.00/.80/.72/.90) = coverage/cloudType/density/erosion/turbulence/crease/
  brightness/sharpness. Scud coverage fades in from harshness 0.50 to 0.95. CPU simulator
  (view distance 30 chunks) confirms calm clear 0.31 / snow 0.46 / medium 0.87 / heavy 0.90 /
  blizzard 0.90 mean opacity and luminance ordering clear > snow > medium > heavy > blizzard,
  with detail contrast rising through the storm tiers.
- **GPU 3D texture upload and sampler binding (`client/CloudNoiseTextures`):** slices each PNG
  atlas into a direct `ByteBuffer` via `NativeImage.getRedOrLuminance/...`, uploads
  `GL_TEXTURE_3D` RGBA8 with `GL12.glTexImage3D` + `GL30.glGenerateMipmap`
  (`LINEAR_MIPMAP_LINEAR`, `REPEAT` on S/T/R) to 128³ and 64³. **1.20.1 gotcha:** JSON
  sampler entries are bound by `ShaderInstance.apply()` through `RenderSystem.bindTexture`
  (`GL_TEXTURE_2D` only), so `NoiseShape`/`NoiseDetail` are deliberately NOT in `clouds.json`;
  `CloudNoiseTextures.bind(shader)` calls `shader.apply()`, sets the `sampler3D` uniforms to
  texture units **2** and **3** with `GL20.glUniform1i`, binds the 3D textures on units 2/3
  with `GL12.GL_TEXTURE_3D` and restores active unit 0. `Sampler0` = weather map, `Sampler1`
  = curl map via the normal JSON samplers. Failures log once and fall back to the accepted 2D
  sheet path. Mip LOD biases per volume come from `pixelAngle = 2*tan(fovY/2)/screenHeight`
  (`CloudVolume.lodBias`), so distant clouds stay smooth and close clouds keep crisp detail.
- **Renderer (`SnowCloudRenderer`):** `drawDeckVolume3D` replaces the round-26 slab draw,
  sets every new uniform, binds weather/curl and draws one static dome VBO per deck (plus
  optional scud); `CloudVolume.presetFor(harshness, fairWeather)` morphs clumps in place.
  The activation log now reports `cloudGeometry=3D_PERLIN_WORLEY_VOLUME` with preset/noise/
  tile/step/lighting details; `CloudNoiseTextures` logs `[snow] 3D cloud noise volumes
  uploaded` and `[snow] 3D cloud samplers configured on snow:clouds`.
- **2D mode and legacy fallback unchanged:** Video Settings `Snow clouds: 3D / 2D` (persisted
  in `config/snow-client.json`) still switches to `Volume3D < 0.5` flat multi-altitude sheets
  with the exact accepted normal + haze mask passes, and the legacy CPU flat-plane path and
  normal alpha blend in `clouds.json` remain intact.
- **Tests:** `CloudVolumeTest` (12 tests: render mode, ranges/tiles, weather coverage/type,
  profiles, Perlin-Worley + coverage, two-stage erosion/sharpen, extinction/Beer step,
  adaptive steps/LOD, dual-lobe phase/multi-scatter Beer/powder, crease in-scatter, preset
  interpolation, scud fade), `CloudShaderSyncTest` (3 tests: every GLSL constant matches
  `CloudVolume`, 3D helper/march/lighting structure + untouched 2D branch, JSON uniforms and
  exactly two 2D samplers with no `NoiseShape`/`NoiseDetail`), and new
  `CloudNoiseAssetsTest` (7 tests: PNG dimensions/channel statistics/atlas slices for shape,
  detail, weather and curl maps, accepted 2D sheets present, `CloudNoiseTextures` upload and
  manual sampler-3D binding source guards, renderer 3D/2D/fallback guards).
- **Verification:** CI run pending - see the follow-up commit for the green run, jar sha256,
  jar entry checks and Prism install.
  PENDING USER RETEST: in a Snow world with default 3D mode the sky should show thick, ragged,
  multi-height winter clouds with crisp billowy tops, dark bases/creases and soft sunlit
  edges instead of one smooth sheet; `/snowweather` transitions should morph the same cloud
  mass smoothly; Video Settings 2D toggle and normal overworlds must stay as before. Check
  `latest.log` for `[snow] 3D cloud noise volumes uploaded`, `[snow] 3D cloud samplers
  configured on snow:clouds` and `realistic cloud deck active ... cloudGeometry=
  3D_PERLIN_WORLEY_VOLUME skyWideVolumetric=true noiseModel=PERLIN_WORLEY_SHAPE_128+
  ALLIGATOR_DETAIL_64 ...`; a `[snow] 3D cloud noise volumes/shader unavailable - falling
  back to the accepted 2D cloud sheet path` warning means the 3D upload/binding failed (send
  the log) and the clouds would remain the old 2D sheets.

## Logging (mandatory convention)

Logging is how this project is debugged - the agent cannot run the game, so the log is the
only witness. Every feature logs enough that a failure can be located from `logs/latest.log`
alone, without guessing:

- **Every step**: log activation, state transitions, early returns that explain a failure
  (missing world data, unresolved registry entry, cancelled event, wrong screen class, ...)
  and every caught exception WITH the exception (`LOGGER.error("...", failure)`).
- **Every risky hook** (worldgen, chunk, render, event handlers) is wrapped in
  `try/catch (Throwable)` that logs - a hook must never die silently.
- **Throttle repeats** (log once per key with a `Set`), never spam per frame.
- **Diagnostics for stalls**: `ClientWatchdog` (a daemon thread) notices when the client
  stops ticking or a loading screen stays up and dumps ALL thread stacks into the log -
  repeated every 10 s, so a force-quit still leaves a dump.
- **Temporary traces are fine**: e.g. a mixin logging every unique (screen, texture, caller)
  blit pair found the dirt backdrop that hid behind three "obvious" fixes. Remove them once
  the cause is understood.

What was actually done here, as examples:

| Symptom | Log evidence that found it |
| --- | --- |
| Buttons looked vanilla | `Mixin apply failed ... ButtonMixin ... renderWidget in Button` - one WARN, whole config aborted |
| Copyright line stayed | widget list re-rendered a Button widget created in init (bytecode scan, then removed by message prefix) |
| Dirt backdrop on the world list | `[snow] blit screen=SelectWorldScreen texture=.../options_background.png caller=AbstractSelectionList.m_88315_` |
| Black screen on world create | Watchdog dump: Render thread stuck in native `glfwSwapBuffers` in the `doWorldLoad` tick loop |

Read the instance log (`.../instances/<name>/minecraft/logs/latest.log`) after every user
report - never speculate when the log can answer.
