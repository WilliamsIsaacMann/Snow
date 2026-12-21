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

The home screen currently plays a 93-frame loop (4.65 s, 20 fps, 854x480) cut
from a 1.12.2 recording made with ViewRecorder. The loop was picked for its
seam and crossfaded:

```bash
python3 tools/build_menu_loop.py <frames dir> --mode pingpong --start 20 \
    --length 60 --fps 20 --quality 85 --variant 1.20.1-forge
```

`--mode pingpong` plays the segment forward and then backward, so the loop is
seamless by construction (the wrap is a single ordinary frame step). `--mode
match` crossfades a matched pair instead, but the seam then depends on how
well the footage returns to its start.

## Layout

- `1.20.1-forge/` - the Forge 1.20.1 variant (ForgeGradle 6.0.54, Forge 47.4.20,
  official mappings, Gradle 8.14.5, Java 17, MixinGradle 0.7.38).
- `.github/workflows/build.yml` - CI builds the variant on GitHub Actions.
- `tools/build_menu_loop.py` - turns ViewRecorder frames into a seamless menu loop.

## Building

All builds run on GitHub Actions, never locally. Push to the repository and
download the jar from the workflow artifacts.

## License

MIT
