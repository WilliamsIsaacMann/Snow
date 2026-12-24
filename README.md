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

Normal worlds are completely vanilla: Create New World opens the normal Create
World screen and generates a normal world. Nothing in the mod touches a real
world's time, weather, biomes or blocks.

The **day counter** (`Day N`, first day = day 1) renders in the top right corner
in-game.

Diagnostic: `WorldTimeTraceMixin` logs any `ServerLevel.setDayTime` or
`setWeatherParameters` call with its caller and a count (first hit, then every
100th) so a day/night flicker can be traced in `logs/latest.log`; remove it once
confirmed unnecessary.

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
