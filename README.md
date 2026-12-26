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
  **Large-scale forests**: the `vegetation` noise `xz_scale` is **0.35** (was 0.9), making every
  field/forest patch roughly 2.5x larger in area; thresholds are fields < -0.20, forest
  -0.20..0.10 and dense old-growth core >= 0.10 with edge roughness 0.14. The middle of every
  forest patch is therefore a broad, contiguous old-growth area of tall extra-log spruces/pines
  and large mega spruces, instead of a narrow strip. It is a custom BiomeSource rather than a
  `multi_noise` explicit list because vanilla treats explicit multi-noise lists as experimental
  and shows the "Experimental Features" screen on world creation.
  - `snow:snow_fields` - open snow fields with rare lone spruces (`spruce_field_trees`).
  - `snow:spruce_forest` - mixed spruce/pine forest (`spruce_forest_trees`).
  - `snow:dense_spruce_forest` - old-growth spruce core, denser and with mega spruce
    (`dense_spruce_forest_trees`).
  **Trees spawn on the grass block and keep vanilla heights**, varied by forest density and
  randomness (extra logs inserted at the base; denser forest = taller average tree):
  - `snow:snow_fields` - original vanilla height (`snow:spruce_0`, extra 0 logs).
  - `snow:spruce_forest` - `snow:forest_trees`: random extra 0, 1 or 2 logs at the base
    (average +1; 2/3 spruce, 1/3 pine). Tree attempts per chunk: **8, 9 or 10** (weighted
    average 9, up from ~5).
  - `snow:dense_spruce_forest` - `snow:dense_forest_trees`: random extra 1, 2 or 3 logs at the
    base (average +2; 4/9 spruce, 2/9 pine, 1/3 mega spruce). The tallest is +3 extra spruce
    logs from the base. Tree attempts per chunk: **12, 13 or 14** (weighted average 13, up from
    ~9) for a denser old-growth core.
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
    accumulation **every 20 ticks** (128 column attempts per pass, radius 32).
  - **`heavy snow`** - **1.1x** speed, denser 3x sheet
    `assets/snow/textures/environment/snow_dense.png` (3x the flakes of vanilla `snow.png`),
    accumulation **every 10 ticks** (128 attempts per pass, radius 32).
  - **`blizzard`** - **1.2x** speed (only 20% faster than plain snow), densest 6x sheet
    `assets/snow/textures/environment/snow_blizzard.png`, accumulation **every 5 ticks** (128
    attempts per pass, radius 32), and
    **flow coherence 1**: both per-column `RandomSource.nextGaussian()` drift calls in vanilla
    `renderSnowAndRain` are blended towards fixed values so every snow column animates in the
    same flow direction (downward with the same sideways drift) instead of each column moving
    its own way; the canopy wind directions converge to one wind direction as well.
  **Overhead sky cover (`SnowCanopyRenderer`)**: vanilla `renderSnowAndRain` only draws vertical
  columns around the player, which end above/below the camera, so looking straight up showed
  empty sky. In every Snow world (all four types, including plain snow) a client-only canopy
  now fills the entire sky using the same snow-sheet renderer only: **three world-aligned
  horizontal planar snow sheets** above the eye at 0.90 (right overhead, inside the player's
  own block column), 3.2 and 10.0 blocks. UVs map directly to world X/Z (`u = worldX * uScale`,
  `v = worldZ * vScale`, 4:1 aspect like vanilla `snow.png`) so the cube/block overhead shows
  the real square 3x3-pixel flake sheet with no polar warp, center hole or circular disc: the
  sheet extends far beyond the view to the horizon (outer radius 60x height, alpha fading only
  in the last 1-2 degrees above the horizon) and layers drift with the wind with speeds that
  scale with height (near faster angularly, far slower), fanning slightly at coherence 0 and
  converging to one wind direction at blizzard coherence 1. Each sheet samples the **same
  active snow sheet** as the current weather pass (vanilla, `snow_dense` or `snow_blizzard`),
  the vanilla lightmap at the camera, is depth-tested against the world, and is skipped when
  the player cannot see the sky (`canSeeSky`) so it never snows through a roof. Planar
  layering follows the camera-centered layered scrolling-sheet approach used for real-time
  rain/snow volumes (Niniane Wang, "Rendering Falling Rain and Snow", SIGGRAPH 2004 sketches;
  Natalya Tatarchuk, "Artist-Directable Real-Time Rain Rendering in City Environments",
  Advances in Real-Time Rendering in Games) adapted to world-space sheets. Normal worlds and
  the menu world never receive Snow weather sync and stay completely untouched vanilla; inside
  a Snow world the client stays "managed" for every type so plain snow keeps its original
  columns/speed/no-accumulation but also gains the overhead canopy.
  **Smooth transitions**: every weather change eases over `weatherTransitionTicks` (default
  **200 ticks = 10 s**) with smoothstep easing. The client interpolates speed, flake density
  and flow coherence from its current visual snapshot to the new weather, so snow transforms
  into a blizzard instead of snapping. The visual clock is an **integrated accumulator**:
  each rendered frame advances `virtualTicks += realTickDelta * currentInterpolatedSpeed`
  (clamped against hitches, frozen while paused), so changing speed only changes the clock's
  slope and never rescales the whole world's tick phase - the old `(ticks + partial) *
  currentSpeed` formula multiplied the absolute tick count by a changing speed and made
  transitions race absurdly fast/jump phase. Density is cross-faded with two render passes
  between pre-baked sheets (vanilla 1x -> dense 3x -> blizzard 6x, each a superset of the
  previous pattern so common flakes stay aligned); the canopy draws once per pass with that
  pass's texture and opacity, so columns and sky cross-fade together. At rest a single pass is
  used. The server interpolates the accumulation rate with the same easing (accumulation
  credit accumulates passes at a fractional passes-per-tick rate), so weather also ramps
  naturally in gameplay. Normal vanilla rain/snow in other worlds and settled plain `snow`
  never accumulate. The speed change works by temporarily scaling the renderer's `ticks`
  field / fractional `partialTicks` inside the controlled vanilla pass(es) (restored
  afterwards). `/snowweather` shows the current type (including remaining transition ticks);
  `/snowweather <snow|medium|heavy|blizzard|next>` forces a type or advances the cycle
  immediately for testing.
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
  interpolated rate - medium snow settles at one pass every **20 ticks**, heavy snow every
  **10 ticks** and blizzard every **5 ticks**; plain snow's target rate is 0 (never
  accumulates) and normal vanilla rain/snow in other worlds never accumulates. Transitions
  ramp the rate with the weather, so accumulation eases in/out instead of snapping. Each pass
  makes **128 random single-column attempts within 32 blocks of the players**
  (`accumulationAttemptsPerInterval`, `accumulationRadiusBlocks`); failed/capped/tree-blocked
  columns are skipped and the remaining attempts continue, so one bad pick never wastes a
  pass. Any existing snow layer grows from **layer 1 onward** (`minLayersToGrow` default 1 -
  the old 3-layer minimum was what could leave layers stuck at 1-3), 8 layers become a snow
  block with fresh snow on top, and piles stack up to a maximum of **20 blocks** (160 layers);
  growth starts at each column's `WORLD_SURFACE` height instead of scanning from build limit.
- **Mob spawning blocked at the root** (`SnowWorldRules`): biome spawners empty +
  `creature_spawn_probability: 0`, noise settings `disable_mob_generation: true`,
  `doMobSpawning` false, plus `MobSpawnEvent.SpawnPlacementCheck`/`FinalizeSpawn` and
  `EntityJoinLevelEvent` reject every mob (natural, spawner, spawn egg, dispenser, command).
- **Pure white plants & ice-white tint**: `tools/make_white_textures.py` generates white
  RGBA copies of grass/plant/flower/leaf/sapling textures into
  `assets/minecraft/textures/block/`; `BlockColorsTintMixin` forces every block-colour
  provider to pure white, then applies the ice-white tint (`SnowIceTint`), only while a Snow
  world is active. Forcing white (rather than multiplying the vanilla colour) is required for
  spruce/birch leaves, whose vanilla providers return hardcoded green colours
  (`FoliageColor.getEvergreenColor` / `getBirchColor`).
- **Pale blocks** (`tools/make_pale_textures.py --client-jar /tmp/mc1201/client.jar`): every
  remaining vanilla block texture gets a **15% toward white** copy in
  `assets/minecraft/textures/block/` (alpha untouched, `.mcmeta` animated sidecars copied,
  the pure-white plant/leaf overrides skipped). Block colour tints can only multiply, so a
  texture pass is the only way to pale all stone/dirt/wood blocks. Like the white overrides,
  the pale textures are mod-wide assets.
- **Dense weather textures** (`tools/make_weather_textures.py --client-jar
  /tmp/mc1201/client.jar`): builds `snow_dense.png` (3x flakes, heavy snow) and
  `snow_blizzard.png` (6x flakes, blizzard; a pixel superset of the heavy sheet so the
  cross-fade keeps common flakes aligned) under `assets/snow/textures/environment/` from
  vanilla `assets/minecraft/textures/environment/snow.png` by overlaying wrapped shifted
  copies of its flakes. Snow and medium snow use the original vanilla sheet untouched. The
  overhead canopy reuses these exact sheets, so no separate sky texture is needed.
- **Config** `config/snow-world.json` (v7, written with defaults on first run; older configs
  are migrated and rewritten automatically) starts with `initialSnowLayers: 1`,
  `minLayersToGrow: 1`, `accumulationAttemptsPerInterval: 128` and
  `accumulationRadiusBlocks: 32`; it tunes the weather phases and accumulation cadences:
  `mediumSnowAccumulationIntervalTicks` (default 20), `heavySnowAccumulationIntervalTicks`
  (default 10), `blizzardAccumulationIntervalTicks` (default 5), each phase's min/max
  duration (`snowMinTicks`/`MaxTicks` 6000-12000, medium 3000-6000, heavy 3000-6000, blizzard
  1500-3000), `weatherTransitionTicks` (default 200; 0 disables smooth transitions), max snow
  blocks, dress radius and the ice tint channels. The old v5 extra snowflake particle fields
  (`stormSnowParticlesPerPulse`, `blizzardSnowParticlesPerPulse`, `stormSnowParticleRadius`)
  were removed in v6; v6 configs migrate to v7 with the faster accumulation defaults (128
  attempts, radius 32, minLayers 1, 20/10/5-tick passes). Plain snow never accumulates
  regardless of these values.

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
