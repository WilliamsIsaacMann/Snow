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

## Layout

- `1.20.1-forge/` - the Forge 1.20.1 variant (ForgeGradle 6.0.54, Forge 47.4.20,
  official mappings, Gradle 8.14.5, Java 17, MixinGradle 0.7.38).
- `.github/workflows/build.yml` - CI builds the variant on GitHub Actions.
- `tools/build_menu_loop.py` - turns ViewRecorder frames into a seamless menu loop.
- `tools/find_loop_pair.py` - intelligent loop search: position/velocity/shape seam streams over a
  +/-5 frame window, activity and anchor gates, ranked output (`--exact` keeps the binary 1% rule).

## Building

All builds run on GitHub Actions, never locally. Push to the repository and
download the jar from the workflow artifacts.

## License

MIT
