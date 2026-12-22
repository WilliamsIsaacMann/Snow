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

The home screen plays a raw, unmodified 63-frame loop (3.15 s, 20 fps, 854x480):
original frames 9-71 of the ViewRecorder recording `recording-20261222-091232`,
copied byte for byte - no crossfade, no reverse, no re-encode. The pair was
ranked by `tools/find_loop_pair.py` (multi-stream seam scoring adapted from
looplab / bbc video-loop-finder): frame 72 is one of the closest matches to
frame 9 - ~82% of pixels within +/-8, ~12% exactly identical.

```bash
python3 tools/find_loop_pair.py <frames dir> --min-loop 1 --max-loop 25
python3 tools/build_menu_loop.py <frames dir> --mode raw --start 9 \
    --length 63 --fps 20 --variant 1.20.1-forge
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
- `tools/find_loop_pair.py` - intelligent loop search: position/velocity/shape seam streams over a
  +/-5 frame window, activity and anchor gates, ranked output (`--exact` keeps the binary 1% rule).

## Building

All builds run on GitHub Actions, never locally. Push to the repository and
download the jar from the workflow artifacts.

## License

MIT
