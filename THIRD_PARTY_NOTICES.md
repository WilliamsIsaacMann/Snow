# Third-party notices

Snow includes or adapts work from the open-source projects below. This file is also packaged
inside the mod jar (`THIRD_PARTY_NOTICES.md` in the jar root).

## Round 27 volumetric clouds — Cloudscape

- **Project:** Cloudscape — a WebGL2 volumetric sky / cloud simulator by Michael Cook
- **Source:** https://github.com/Fishypants/cloudscape
- **Pinned commit:** `3bd765e12016e016c66c17efe46278ca639da3a3`
- **License:** MIT (Copyright (c) 2026 Michael Cook)
- **What Snow adapts:** The baked 3D cloud noise recipes and the volumetric cloud density,
  erosion and lighting model. `tools/make_cloud_textures.py` reimplements Cloudscape's
  `FS_SHAPE` Perlin-Worley shape volume (128³, Worley FBM octaves in GBA), `FS_DETAIL`
  Alligator cell-noise detail volume (64³), `FS_WEATHER` weather map (R coverage, G cloud
  type) and `FS_CURL` signed curl-noise turbulence map, producing `clouds_shape3d.png`,
  `clouds_detail3d.png`, `clouds_weather.png` and `clouds_curl.png`.
  `CloudVolume.java` and `assets/snow/shaders/core/clouds.fsh` reimplement Cloudscape's
  weather coverage remap, stratus/stratocumulus/cumulus height profiles, Perlin-Worley base
  with coverage shrinking toward the top, two-stage detail erosion (mid/fine octaves, wispy
  near the base and billowy above), curl turbulence warp, adaptive raymarch and light march,
  dual-lobe Henyey-Greenstein phase, three-octave multi-scattering Beer approximation,
  powder term and Nubis-style crease in-scatter. Tile sizes, vertical compression for
  Minecraft's 158..298 block cloud lid, extinction calibration, tier presets and all tuned
  constants are Snow-specific adaptations. The algorithms were reimplemented in Python,
  Java and GLSL for Minecraft 1.20.1 Forge; no Cloudscape source file is copied verbatim.

```
MIT License

Copyright (c) 2026 Michael Cook

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

## Round 27 volumetric clouds — Sebastian Lague's Clouds

- **Project:** Clouds (Unity volumetric cloud raymarcher) by Sebastian Lague
- **Source:** https://github.com/SebLague/Clouds
- **Pinned commit:** `fcc997c40d36c7bedf95a294cd2136b8c5127009`
- **License:** MIT (Copyright (c) 2019 Sebastian Lague)
- **What Snow adapts:** Used as a corroborating primary reference for the same Schneider /
  Nubis volumetric cloud vocabulary as Cloudscape: Perlin-Worley and Worley FBM shape noise,
  Alligator/high-frequency detail erosion, a 2D coverage/weather map driving cloud density,
  ray-march sampling with sun light-march self-shadowing, multi-scatter Beer attenuation and
  powder/edge darkening. No file, shader, compute kernel or texture from this repository is
  copied into Snow; the shared techniques are reimplemented from the Cloudscape recipes above
  and standard published Nubis/Guerilla Games descriptions.

```
MIT License

Copyright (c) 2019 Sebastian Lague

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

## Other assets

- The 2D cloud tier sheets (`clouds_clear.png`, `clouds_stratus.png`,
  `clouds_medium.png`, `clouds_heavy.png`, `clouds_blizzard.png`, `clouds_scud.png` and
  their `*_mask.png` twins), the snow-weather sheets (`snow_*.png`) and `starmap.png`
  (derived from NASA SVS Deep Star Maps 2020, public domain) are generated by this project's
  own `tools/` scripts as documented in `README.md`.
