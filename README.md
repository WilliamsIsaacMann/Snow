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

## Installed footage

The home screen plays a raw, unmodified 126-frame loop (6.3 s, 20 fps, 854x480):
original frames 599-724 of the ViewRecorder recording `recording-20261222-091232`,
copied byte for byte - no crossfade, no reverse, no re-encode. Frame 725 is the
closest match to frame 599 in that recording: about 81% of pixels within +/-8,
87% within +/-12 (even adjacent frames only match ~87% within +/-8 because
rain changes pixels every frame; the shortest best pair, frames 666-725, reaches
82% but lasts only 3 s).

```bash
python3 tools/build_menu_loop.py <frames dir> --mode raw --start 599 \
    --length 126 --fps 20 --variant 1.20.1-forge
```

Modes: `raw` copies the segment unchanged, `match` crossfades a matched pair,
`pingpong` plays forward then backward.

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
- `tools/find_loop_pair.py` - exhaustive exact-pixel start/end search (records a pair only when
  notMatching/matching < 1%).

## Building

All builds run on GitHub Actions, never locally. Push to the repository and
download the jar from the workflow artifacts.

## License

MIT
