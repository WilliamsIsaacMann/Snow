# Agent rules for the Snow repository (MUST READ FIRST)

1. **NEVER build, compile, test or launch Minecraft locally** (`./gradlew`, `javac`, game runs).
   All builds/tests run on GitHub Actions in the public repo `WilliamsIsaacMann/Snow`.
   Allowed local checks only: `python3` asset/tool scripts, `python3 -m json.tool` on JSON,
   read-only inspection of downloaded CI jars (`unzip -l`, `javap -p -c`, sha256).
2. Verify with `gh run list -R WilliamsIsaacMann/Snow -L 3` / `gh run view <id> --log`.
   Download jar: `gh run download <id> -R WilliamsIsaacMann/Snow -n snow-1.20.1-forge -D Snow-jars/snow-build-1.20.1-forge`.
3. Install to Prism `1.20.1 forge` only (`~/Library/Application Support/PrismLauncher/instances/
   1.20.1 forge/minecraft/mods/snow-1.20.1-forge-1.0.0.jar`), backing up the old jar in
   `minecraft/snow-jar-backups/`; copy the jar to `Snow-jars/snow-build-1.20.1-forge/`.
4. Keep `README.md` round docs current and record CI run id, test count, jar sha256, verified
   jar contents/refmap and PENDING USER RETEST notes after every change.
5. Logging convention (mandatory): log activation, transitions, explaining failures and every
   caught exception; throttle repeats; never speculate when the user's `latest.log` can answer.
6. No local game verification is possible from CI; any visual change ends with PENDING USER
   RETEST and the exact `latest.log` lines to check.

## Layout

- Single variant `1.20.1-forge/` (ForgeGradle 6.0.54 + MixinGradle 0.7.38, Forge 47.4.20,
  official Mojang mappings, Gradle 8.14.5, Java 17).
- Pure logic in `com.snow.core` with JUnit tests in `1.20.1-forge/src/test/java/com/snow/core/`
  (CI has no GL context: shader/asset correctness is guarded by tests reading resources and
  source files).
- Client/render code in `com.snow.client`; mixins in `com.snow.mixin`; menu world in
  `com.snow.menu`; worldgen in `com.snow.worldgen`.
- Asset generators live in `tools/` (run from the repo root; they write directly into
  `1.20.1-forge/src/main/resources/assets/snow/`).

## Round 27 cloud system (default 3D mode)

- Source of truth for volumetric math is `CloudVolume.java`; `clouds.fsh` mirrors its
  constants. `CloudShaderSyncTest` asserts every GLSL constant/uniform matches Java/JSON.
  Change Java, GLSL and `clouds.json` together.
- 3D noise assets are baked deterministically by `python3 tools/make_cloud_textures.py
  --skip-legacy` (~13 s): `clouds_shape3d.png` (1536x1408, 128³ 12x11 atlas),
  `clouds_detail3d.png` (512x512, 64³ 8x8 atlas), `clouds_weather.png` (512x512),
  `clouds_curl.png` (128x128). Re-running must reproduce identical sha256; legacy 2D sheets
  are only regenerated without `--skip-legacy` and must stay unchanged for 2D mode/fallback.
- **1.20.1 sampler3D gotcha (durable):** `ShaderInstance.apply()` binds JSON `samplers`
  entries via `RenderSystem.bindTexture` -> `GL_TEXTURE_2D` only. `NoiseShape`/`NoiseDetail`
  are therefore NOT in `clouds.json`; `CloudNoiseTextures.bind(shader)` calls `shader.apply()`,
  sets both uniforms to units 2/3 with `GL20.glUniform1i`, binds `GL_TEXTURE_3D` textures
  with `GL12.GL_TEXTURE_3D`, and restores active unit 0. `Sampler0` = weather map,
  `Sampler1` = curl map. `CloudNoiseTextures` uploads RGBA8 3D textures via
  `GL12.glTexImage3D` + `GL30.glGenerateMipmap` from `NativeImage` atlas slices in a direct
  `BufferUtils` buffer. Do not list sampler3D entries in `clouds.json`.
- Custom core shaders MUST declare `"blend"` in `clouds.json`; `ShaderInstance.apply()`
  enforces the JSON blend state on every draw (default when absent is blending disabled).
  `clouds.json` uses normal alpha blend (`srcalpha`, `1-srcalpha`).
- `Volume3D < 0.5` keeps the accepted 2D flat multi-altitude sheet branch + mask passes
  byte-for-byte; default is `Volume3D = 1` with the single raymarched continuous volume per
  deck (+ optional low scud 132..210). Legacy CPU fallback is untouched.
- 3D geometry: deck 158..298, scud 132..210; horizontal tiles 1:1 with Cloudscape km (deck
  shape 2000/mid 1400/fine 380/weather 3000/curl 1200, scud 1100/650/220/curl 800) but
  vertical tiles compressed (240/170/52, scud 180/120/40); extinction
  `sigma = 45 * density * 2.9 / rangeBlocks`; shear 28/14; curl warp 70/18 (scud 45/12).
  Tier presets `CLEAR/SNOW/MEDIUM/HEAVY/BLIZZARD/SCUD` are interpolated in place via
  `presetFor(harshness, fairWeather)` / `scudPresetFor(harshness)`.
- Attribution: `THIRD_PARTY_NOTICES.md` at repo root and packaged copy in
  `1.20.1-forge/src/main/resources/THIRD_PARTY_NOTICES.md` (Cloudscape MIT (c) 2026 Michael
  Cook, commit 3bd765e12016e016c66c17efe46278ca639da3a3; SebLague/Clouds MIT (c) 2019
  Sebastian Lague, commit fcc997c40d36c7bedf95a294cd2136b8c5127009). Keep both copies in sync
  and keep attribution in the README/`mods.toml` credits when touching cloud code.
- Activation logs: `[snow] 3D cloud noise volumes uploaded`, `[snow] 3D cloud samplers
  configured on snow:clouds`, `realistic cloud deck active ... cloudGeometry=
  3D_PERLIN_WORLEY_VOLUME ...`. Fallback warning: `[snow] 3D cloud noise volumes/shader
  unavailable - falling back to the accepted 2D cloud sheet path`.
- Current state: round 27 implementation committed; CI verification recorded in
  `README.md` Round 27 section (update the run id/jar sha there after each push).
