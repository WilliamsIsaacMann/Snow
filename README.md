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

The home screen plays a raw, unmodified 191-frame loop (3.18 s, 60 fps, 854x480):
original frames 589-779 of the ViewRecorder recording `recording-20261222-102904`,
copied byte for byte - no crossfade, no reverse, no re-encode. The pair was
ranked by `tools/find_loop_pair.py` (multi-stream seam scoring adapted from
looplab / bbc video-loop-finder): frame 780 is the closest match to frame 589 -
~82.5% of pixels within +/-8, ~10.6% exactly identical. At 60 fps even adjacent
frames match only ~37.6% exactly (rain + JPEG), so a 99% exact loop does not
exist in this footage; this is the best-ranked pair.

```bash
python3 tools/find_loop_pair.py <frames dir> --fps 60 --min-loop 1 --max-loop 15
python3 tools/build_menu_loop.py <frames dir> --mode raw --start 589 \
    --length 191 --fps 60 --variant 1.20.1-forge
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
