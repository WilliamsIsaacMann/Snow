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

## Snowy world rules (1.20.1-forge)

Worlds created with Snow are marked in `data/snow_world.dat` (overworld) and then get:

- **No mob spawns** - `MobSpawnEvent.SpawnPlacementCheck` is denied and
  `MobSpawnEvent.FinalizeSpawn` is cancelled for everything except spawn eggs, commands,
  dispensers and buckets.
- **Permanent snowfall** - the server forces rain (with an occasional thunder storm) whenever
  the weather clears.
- **Snowy biomes only** - every loaded chunk's biome cells are replaced with
  `minecraft:snowy_plains`.
- **Snow accumulation** - snow layers fill up, become snow blocks and stack up to 20 blocks
  above the ground.
- **Harder digging with depth** - below the surface, mining speed is divided by
  `1 + depth * 0.03` (floor 5%), so every block down takes longer than the one above.

The **day counter** (`Day N`, first day = day 1) renders in the top right corner in-game.

Not implemented: the pale/white winter tint. A block colour tint can only MULTIPLY the
texture colour (it can darken, never whiten), so a pale winter look needs a shader or a
resource-pack style texture override rather than vanilla tinting.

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
