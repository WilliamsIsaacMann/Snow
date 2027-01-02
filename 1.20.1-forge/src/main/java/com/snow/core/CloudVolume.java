package com.snow.core;

/**
 * Pure geometry, noise and lighting math for the round-27 volumetric cloud shader
 * ({@code snow:clouds} in {@code clouds.fsh}), mirrored by the GLSL constants.
 *
 * <p><b>Research basis / attribution.</b> Round 26 clouds sampled one 2D cloud sheet per
 * weather tier, so they read as smooth painted blobs without real 3D structure or lighting.
 * Round 27 adapts the density and lighting model of <a
 * href="https://github.com/Fishypants/cloudscape">Cloudscape</a> (MIT License, Copyright
 * (c) 2026 Michael Cook, commit {@code 3bd765e12016e016c66c17efe46278ca639da3a3}), a
 * self-contained WebGL2 volumetric sky simulator explicitly built after Guerrilla Games /
 * Andrew Schneider's Nubis and Horizon Zero Dawn volumetric cloud work ("The Real-Time
 * Volumetric Cloudscapes of Horizon Zero Dawn", 2015; "Nubis", 2017). The same
 * Perlin-Worley shape + detail-erosion approach is also documented in Sebastian Lague's
 * MIT-licensed "Clouds" project ({@code SebLague/Clouds}). See
 * {@code THIRD_PARTY_NOTICES.md} for both licenses. No Cloudscape code is linked at runtime;
 * the plain 3D-noise, erosion and lighting math is translated to Java/GLSL 150 with
 * attribution.</p>
 *
 * <p>The noise volumes are baked offline by {@code tools/make_cloud_textures.py} with the
 * exact PCG hash, Perlin, Worley and Alligator formulas of Cloudscape's {@code FS_SHAPE},
 * {@code FS_DETAIL}, {@code FS_WEATHER} and {@code FS_CURL}:</p>
 * <ul>
 *   <li>shape volume 128^3 RGBA: R = Perlin-Worley, GBA = Worley FBM octave bands;</li>
 *   <li>detail volume 64^3 RGBA: Alligator cell-noise FBM bands;</li>
 *   <li>weather map 512^2: R = coverage noise, G = cloud-type variation;</li>
 *   <li>curl map 128^2: signed turbulence offset.</li>
 * </ul>
 *
 * <p><b>Minecraft-scale adaptation.</b> Cloudscape works in kilometres (cumulus 2.9 km thick
 * over a 2 km shape tile); Minecraft's cloud deck is a thin 140-block lid
 * ({@link #DECK_MIN_ALTITUDE}..{@link #DECK_MAX_ALTITUDE}). Horizontal tiles are therefore
 * taken 1:1 in blocks from Cloudscape (1 km = 1000 blocks: shape tile 2000 blocks, mid 1400,
 * fine 380, weather 3000, curl 1200), while the vertical sampling tiles are compressed
 * (shape 240 blocks, mid 170, fine 52) so the thin lid still spans most of a noise tile and
 * keeps true 3D cauliflower structure. Extinction per block is scaled by
 * {@link #extinctionPerBlock(float, float)} to keep Cloudscape's vertical optical depth for
 * the thinner deck. Weather/tier parameters interpolate through
 * {@link #presetFor(float, float)}, so clear &lt;-&gt; snow and snow &lt;-&gt; blizzard morph in
 * place (cloud clumps grow/shrink from their cores) instead of crossfading two flat sheets.
 * The accepted 2D flat-sheet mode and legacy CPU fallback are unchanged.</p>
 */
public final class CloudVolume {
    // ---- primary / light ray march (mirrored in clouds.fsh) ---------------------------
    /** Maximum primary raymarch samples per pixel inside one 3D cloud volume. */
    public static final int VOLUME_STEPS = 32;
    /** Primary samples shrink to this fraction for short (near-vertical) segments. */
    public static final float ADAPTIVE_STEP_MIN_FRACTION = 0.5f;
    /** Segment length (blocks) at which the adaptive march reaches full step count. */
    public static final float ADAPTIVE_STEP_FULL_SEGMENT_BLOCKS = 2400.0f;
    /** Light-march samples toward the sun per shaded cloud sample. */
    public static final int LIGHT_STEPS = 4;
    /** First light-march step length in blocks; each following step grows by the growth. */
    public static final float LIGHT_STEP_START_BLOCKS = 9.0f;
    public static final float LIGHT_STEP_GROWTH = 1.9f;
    /** Maximum distance a cloud ray can travel (blocks). */
    public static final float MAX_RAY_DISTANCE = 6000.0f;
    /** Once transmittance drops below this the ray is treated as opaque. */
    public static final float EARLY_OUT_TRANSMITTANCE = 0.01f;

    // ---- continuous sky-wide volume altitude ranges (world blocks) ---------------------
    public static final float DECK_MIN_ALTITUDE = 158.0f;
    public static final float DECK_MAX_ALTITUDE = 298.0f;
    public static final float SCUD_MIN_ALTITUDE = 132.0f;
    public static final float SCUD_MAX_ALTITUDE = 210.0f;

    // ---- baked 3D noise texture layout -------------------------------------------------
    public static final float SHAPE_TEXTURE_RESOLUTION = 128.0f;
    public static final float DETAIL_TEXTURE_RESOLUTION = 64.0f;
    /** Weather map tile in blocks (shared by the deck and scud volumes). */
    public static final float WEATHER_TILE_BLOCKS = 3000.0f;
    /** Weather map drifts at 0.6x wind speed, detail at 1.4x (Cloudscape). */
    public static final float WEATHER_DRIFT_FACTOR = 0.6f;
    public static final float DETAIL_DRIFT_FACTOR = 1.4f;
    public static final float WEATHER_PAN_U = 0.37f;
    public static final float WEATHER_PAN_V = 0.19f;
    public static final float CURL_UV_OFFSET = 0.5f;

    // ---- plane-parallel 3D noise tiles (horizontal blocks / vertical blocks) ----------
    public static final float DECK_SHAPE_TILE_H = 2000.0f;
    public static final float DECK_SHAPE_TILE_V = 240.0f;
    public static final float DECK_MID_TILE_H = 1400.0f;
    public static final float DECK_MID_TILE_V = 170.0f;
    public static final float DECK_FINE_TILE_H = 380.0f;
    public static final float DECK_FINE_TILE_V = 52.0f;
    public static final float SCUD_SHAPE_TILE_H = 1100.0f;
    public static final float SCUD_SHAPE_TILE_V = 180.0f;
    public static final float SCUD_MID_TILE_H = 650.0f;
    public static final float SCUD_MID_TILE_V = 120.0f;
    public static final float SCUD_FINE_TILE_H = 220.0f;
    public static final float SCUD_FINE_TILE_V = 40.0f;

    // ---- wind shear, curl turbulence and decorrelation offsets -------------------------
    public static final float DECK_SHEAR_BLOCKS = 28.0f;
    public static final float SCUD_SHEAR_BLOCKS = 14.0f;
    public static final float DECK_CURL_WARP_BLOCKS = 70.0f;
    public static final float DECK_CURL_WARP_VERTICAL_BLOCKS = 18.0f;
    public static final float DECK_CURL_TILE_BLOCKS = 1200.0f;
    public static final float SCUD_CURL_WARP_BLOCKS = 45.0f;
    public static final float SCUD_CURL_WARP_VERTICAL_BLOCKS = 12.0f;
    public static final float SCUD_CURL_TILE_BLOCKS = 800.0f;
    public static final float SHAPE_U_OFFSET = 0.13f;
    public static final float SHAPE_V_OFFSET = 0.27f;
    public static final float SHAPE_W_OFFSET = 0.41f;
    public static final float DETAIL_U_OFFSET = 0.53f;
    public static final float DETAIL_V_OFFSET = 0.31f;
    public static final float DETAIL_W_OFFSET = 0.17f;
    public static final float DETAIL_DECORRELATE_X = 137.0f;
    public static final float DETAIL_DECORRELATE_Y = 29.0f;
    public static final float DETAIL_DECORRELATE_Z = -83.0f;

    // ---- weather map → coverage / cloud type -------------------------------------------
    public static final float WEATHER_COVERAGE_THRESHOLD_SCALE = 1.3f;
    public static final float WEATHER_COVERAGE_SOFTNESS = 0.45f;
    public static final float WEATHER_TYPE_JITTER = 0.7f;
    /** Below this weather coverage a sample has no cloud (avoids 0/0 coverage remap). */
    public static final float WEATHER_MIN_COVERAGE = 0.001f;

    // ---- shape noise mixing and detail erosion (cloudscape cloudBase/cloudDetail) ------
    public static final float SHAPE_FBM_WEIGHT_G = 0.625f;
    public static final float SHAPE_FBM_WEIGHT_B = 0.25f;
    public static final float SHAPE_FBM_WEIGHT_A = 0.125f;
    /** Detail octave weights (1, k, k^2) normalized; Cloudscape roughness default 1.0 -> 1/3. */
    public static final float DETAIL_OCTAVE_WEIGHT = 1.0f / 3.0f;
    public static final float TOP_COVERAGE_SHRINK = 0.5f;
    public static final float PROFILE_MID_TYPE = 0.5f;
    public static final float PROFILE_MIN_WIDTH = 0.001f;
    public static final float MID_EROSION_AMOUNT = 0.11f;
    public static final float FINE_EROSION_AMOUNT = 0.78f;
    public static final float FINE_EROSION_SKIP_THRESHOLD = 0.003f;
    /** Height multiplier where detail flips from wispy (near base) to billowy (above). */
    public static final float DETAIL_WISPY_HEIGHT_SCALE = 8.0f;
    /** Density ramp cut for the accepted sharpness parameter (Cloudscape sharp). */
    public static final float SHARPNESS_CUT = 0.05f;
    public static final float SHARPNESS_MIN_WIDTH = 0.03f;
    public static final float SHARPNESS_WIDTH_EXPONENT = 0.6f;
    public static final float DENSITY_CUT = 0.002f;

    // ---- vertical cloud-type profiles: (bottomStart, bottomEnd, topStart, topEnd) ------
    public static final float[] STRATUS_PROFILE = {0.0f, 0.07f, 0.12f, 0.25f};
    public static final float[] STRATOCUMULUS_PROFILE = {0.0f, 0.12f, 0.35f, 0.55f};
    public static final float[] CUMULUS_PROFILE = {0.0f, 0.10f, 0.55f, 1.00f};

    // ---- extinction scaling ------------------------------------------------------------
    /** Cloudscape sigma at density 1 in km^-1 (sigma_km = 45 * density). */
    public static final float EXTINCTION_REFERENCE_PER_KM = 45.0f;
    /** Cloudscape cumulus thickness the optical-depth scale is calibrated against (km). */
    public static final float EXTINCTION_REFERENCE_THICKNESS_KM = 2.9f;

    // ---- lighting (Cloudscape / Nubis multi-scatter + crease shading) ------------------
    public static final float HG_FORWARD_G = 0.82f;
    public static final float HG_BACK_G = -0.25f;
    /** Dual-lobe Henyey-Greenstein mix weight (Cloudscape cloudPhase k=1). */
    public static final float PHASE_FORWARD_MIX = 0.72f;
    public static final float PHASE_STEP_SCALE_1 = 1.0f;
    public static final float PHASE_STEP_SCALE_2 = 0.5f;
    public static final float PHASE_STEP_SCALE_3 = 0.25f;
    public static final float MULTISCAT_WEIGHT_1 = 1.0f;
    public static final float MULTISCAT_WEIGHT_2 = 0.5f;
    public static final float MULTISCAT_WEIGHT_3 = 0.25f;
    public static final float MULTISCAT_EXTINCTION_2 = 0.5f;
    public static final float MULTISCAT_EXTINCTION_3 = 0.25f;
    public static final float POWDER_STRENGTH = 0.6f;
    public static final float POWDER_BASE = 0.2f;
    public static final float POWDER_SCALE = 0.15f;
    public static final float CREASE_DEPTH_BASE = 0.05f;
    public static final float CREASE_DEPTH_SCALE = 1.5f;
    public static final float CREASE_DEPTH_HEIGHT_LOW = 0.30f;
    public static final float CREASE_DEPTH_HEIGHT_HIGH = 0.85f;
    public static final float CREASE_DEPTH_EXP_LOW = 0.5f;
    public static final float CREASE_DEPTH_EXP_HIGH = 2.0f;
    public static final float CREASE_VERTICAL_HEIGHT_LOW = 0.07f;
    public static final float CREASE_VERTICAL_HEIGHT_HIGH = 0.14f;
    public static final float CREASE_VERTICAL_LOW = 0.1f;
    public static final float CREASE_VERTICAL_HIGH = 1.0f;
    public static final float CREASE_VERTICAL_POWER = 0.8f;
    public static final float CREASE_INSCT_SCALE = 1.6f;
    public static final float AMBIENT_INSCT_WEIGHT = 0.6f;
    /** Ambient/sun factors applied to the palette cloud tint in SnowCloudRenderer. */
    public static final float AMBIENT_TOP_SCALE = 0.90f;
    public static final float AMBIENT_BOTTOM_SCALE_R = 0.47f;
    public static final float AMBIENT_BOTTOM_SCALE_G = 0.50f;
    public static final float AMBIENT_BOTTOM_SCALE_B = 0.55f;
    public static final float SUN_SCALE = 0.42f;

    // ---- weather tier keyed presets (simulated/tuned with real baked noise) ------------
    public static final float TIER_MEDIUM = 1.0f / 3.0f;
    public static final float TIER_HEAVY = 2.0f / 3.0f;
    public static final float SCUD_FADE_START = 0.50f;
    public static final float SCUD_FADE_END = 0.95f;

    /**
     * Per-volume cloud parameters (Cloudscape coverage/cloudType/density/erosion/turbulence
     * plus crease strength, palette brightness and accepted sharpness).
     */
    public record CloudPreset(float coverage, float cloudType, float density, float erosion,
                              float turbulence, float crease, float brightness,
                              float sharpness) {
        public CloudPreset lerp(CloudPreset other, float t) {
            float f = clamp01(t);
            return new CloudPreset(
                    coverage + (other.coverage - coverage) * f,
                    cloudType + (other.cloudType - cloudType) * f,
                    density + (other.density - density) * f,
                    erosion + (other.erosion - erosion) * f,
                    turbulence + (other.turbulence - turbulence) * f,
                    crease + (other.crease - crease) * f,
                    brightness + (other.brightness - brightness) * f,
                    sharpness + (other.sharpness - sharpness) * f);
        }

        public CloudPreset withCoverage(float newCoverage) {
            return new CloudPreset(clamp01(newCoverage), cloudType, density, erosion,
                    turbulence, crease, brightness, sharpness);
        }
    }

    /** Sparse fair-weather stratocumulus/cumulus banks (clouds always present, gaps of blue). */
    public static final CloudPreset CLEAR = new CloudPreset(
            0.52f, 0.68f, 0.19f, 0.52f, 0.85f, 0.78f, 1.00f, 0.85f);
    /** Broken winter stratocumulus (plain snow): crisp billows, real open lanes. */
    public static final CloudPreset SNOW = new CloudPreset(
            0.58f, 0.45f, 0.20f, 0.46f, 0.85f, 0.82f, 0.98f, 0.85f);
    /** Altostratus / altocumulus veil (medium snow): wide thin deck, mostly closed sky. */
    public static final CloudPreset MEDIUM = new CloudPreset(
            0.80f, 0.16f, 0.12f, 0.38f, 0.65f, 0.72f, 0.94f, 0.78f);
    /** Nimbostratus (heavy snow): thick, darker, full overcast with bumpy underside. */
    public static final CloudPreset HEAVY = new CloudPreset(
            0.93f, 0.30f, 0.24f, 0.42f, 0.80f, 0.86f, 0.82f, 0.80f);
    /** Storm nimbostratus (blizzard): deepest, darkest, most turbulent deck. */
    public static final CloudPreset BLIZZARD = new CloudPreset(
            1.00f, 0.34f, 0.28f, 0.50f, 1.00f, 0.90f, 0.68f, 0.85f);
    /** Low ragged pannus / stratus fractus shreds under heavy snow and blizzard. */
    public static final CloudPreset SCUD = new CloudPreset(
            0.60f, 0.45f, 0.20f, 0.62f, 1.00f, 0.80f, 0.72f, 0.90f);

    /** True when this mode uses the raymarched 3D volumetric path. */
    public static boolean isThreeD(CloudRenderMode mode) {
        return mode == CloudRenderMode.THREE_D;
    }

    public static float minAltitude(CloudRenderMode mode, boolean scud) {
        if (!isThreeD(mode)) {
            return 0.0f;
        }
        return scud ? SCUD_MIN_ALTITUDE : DECK_MIN_ALTITUDE;
    }

    public static float maxAltitude(CloudRenderMode mode, boolean scud) {
        if (!isThreeD(mode)) {
            return 0.0f;
        }
        return scud ? SCUD_MAX_ALTITUDE : DECK_MAX_ALTITUDE;
    }

    public static float rangeBlocks(boolean scud) {
        return scud ? SCUD_MAX_ALTITUDE - SCUD_MIN_ALTITUDE : DECK_MAX_ALTITUDE - DECK_MIN_ALTITUDE;
    }

    public static float shapeTileH(boolean scud) {
        return scud ? SCUD_SHAPE_TILE_H : DECK_SHAPE_TILE_H;
    }

    public static float shapeTileV(boolean scud) {
        return scud ? SCUD_SHAPE_TILE_V : DECK_SHAPE_TILE_V;
    }

    public static float midTileH(boolean scud) {
        return scud ? SCUD_MID_TILE_H : DECK_MID_TILE_H;
    }

    public static float midTileV(boolean scud) {
        return scud ? SCUD_MID_TILE_V : DECK_MID_TILE_V;
    }

    public static float fineTileH(boolean scud) {
        return scud ? SCUD_FINE_TILE_H : DECK_FINE_TILE_H;
    }

    public static float fineTileV(boolean scud) {
        return scud ? SCUD_FINE_TILE_V : DECK_FINE_TILE_V;
    }

    public static float shearBlocks(boolean scud) {
        return scud ? SCUD_SHEAR_BLOCKS : DECK_SHEAR_BLOCKS;
    }

    public static float curlWarpBlocks(boolean scud) {
        return scud ? SCUD_CURL_WARP_BLOCKS : DECK_CURL_WARP_BLOCKS;
    }

    public static float curlWarpVerticalBlocks(boolean scud) {
        return scud ? SCUD_CURL_WARP_VERTICAL_BLOCKS : DECK_CURL_WARP_VERTICAL_BLOCKS;
    }

    public static float curlTileBlocks(boolean scud) {
        return scud ? SCUD_CURL_TILE_BLOCKS : DECK_CURL_TILE_BLOCKS;
    }

    /**
     * Interpolated 3D cloud preset for the current weather. At plain snow through blizzard
     * the keyed presets SNOW → MEDIUM → HEAVY → BLIZZARD are piecewise-linearly blended by
     * harshness; clear weather ({@code fairWeather = 1}) and clear&lt;-&gt;snow transitions
     * blend between that deck and {@link #CLEAR} (same weather map, so cloud clumps grow or
     * shrink in place instead of crossfading unrelated sheets).
     */
    public static CloudPreset presetFor(float harshness, float fairWeather) {
        float h = clamp01(harshness);
        CloudPreset snow;
        if (h <= TIER_MEDIUM) {
            snow = SNOW.lerp(MEDIUM, h / TIER_MEDIUM);
        } else if (h <= TIER_HEAVY) {
            snow = MEDIUM.lerp(HEAVY, (h - TIER_MEDIUM) / (TIER_HEAVY - TIER_MEDIUM));
        } else {
            snow = HEAVY.lerp(BLIZZARD, (h - TIER_HEAVY) / (1.0f - TIER_HEAVY));
        }
        return snow.lerp(CLEAR, clamp01(fairWeather));
    }

    /** Fade weight of the low scud volume (0 below heavy snow, 1 at blizzard). */
    public static float scudWeight(float harshness) {
        return smoothstep(SCUD_FADE_START, SCUD_FADE_END, clamp01(harshness));
    }

    /**
     * Scud preset with its coverage scaled by the fade weight, so low shreds grow from their
     * cores during heavy snow and cover more sky in blizzard.
     */
    public static CloudPreset scudPresetFor(float harshness) {
        return SCUD.withCoverage(SCUD.coverage() * scudWeight(harshness));
    }

    /** Cloudscape weather coverage: smoothstep threshold of the weather-map R channel. */
    public static float weatherCoverage(float weatherR, float coverage) {
        float cov = clamp01(coverage);
        float threshold = 1.0f - cov * WEATHER_COVERAGE_THRESHOLD_SCALE;
        return smoothstep(threshold, threshold + WEATHER_COVERAGE_SOFTNESS, clamp01(weatherR));
    }

    /** Local cloud type from the base tier type and weather-map G jitter. */
    public static float weatherCloudType(float weatherG, float cloudType) {
        return clamp01(cloudType + (clamp01(weatherG) - 0.5f) * WEATHER_TYPE_JITTER);
    }

    /**
     * Cloudscape vertical profile for cloud type 0 (stratus) → 0.5 (stratocumulus) → 1
     * (cumulus): {bottomFadeStart, bottomFadeEnd, topFadeStart, topFadeEnd} in height
     * fraction 0..1. Mirrored by {@code cloudProfile} in clouds.fsh.
     */
    public static float[] cloudProfile(float cloudType) {
        float t = clamp01(cloudType);
        if (t < PROFILE_MID_TYPE) {
            return mixProfile(STRATUS_PROFILE, STRATOCUMULUS_PROFILE, t * 2.0f);
        }
        return mixProfile(STRATOCUMULUS_PROFILE, CUMULUS_PROFILE, t * 2.0f - 1.0f);
    }

    private static float[] mixProfile(float[] a, float[] b, float t) {
        float f = clamp01(t);
        return new float[]{
                a[0] + (b[0] - a[0]) * f,
                a[1] + (b[1] - a[1]) * f,
                a[2] + (b[2] - a[2]) * f,
                a[3] + (b[3] - a[3]) * f};
    }

    /** Vertical density window of the cloud type: soft base rise and soft top falloff. */
    public static float heightWindow(float heightFraction, float cloudType) {
        float h = clamp01(heightFraction);
        float[] g = cloudProfile(cloudType);
        return smoothstep(g[0], g[1], h) * (1.0f - smoothstep(g[2], g[3], h));
    }

    /** Coverage shrinks toward the top of the profile so clouds dome/taper. */
    public static float topCoverageShrink(float heightFraction, float cloudType) {
        float h = clamp01(heightFraction);
        float[] g = cloudProfile(cloudType);
        float hn = clamp01((h - g[1]) / Math.max(g[3] - g[1], PROFILE_MIN_WIDTH));
        return 1.0f + (TOP_COVERAGE_SHRINK - 1.0f) * (hn * hn);
    }

    /** Worley FBM base from shape texture channels G, B, A (Cloudscape shape FBM). */
    public static float shapeFbm(float shapeG, float shapeB, float shapeA) {
        return shapeG * SHAPE_FBM_WEIGHT_G + shapeB * SHAPE_FBM_WEIGHT_B
                + shapeA * SHAPE_FBM_WEIGHT_A;
    }

    /**
     * Cloudscape Perlin-Worley remap {@code remap(shapeR, fbm - 1, 1, 0, 1)}: Perlin noise
     * pushed into the gaps between the Worley cells.
     */
    public static float perlinWorleyBase(float shapeR, float fbm) {
        float low = fbm - 1.0f;
        float span = 1.0f - low;
        if (span <= 1.0e-5f) {
            return 0.0f;
        }
        return clamp01((clamp01(shapeR) - low) / span);
    }

    /**
     * Full Cloudscape cloud-base shape for one sample: Perlin-Worley base × cloud-type
     * height window × coverage remap (with the top-of-profile coverage shrink). Returns
     * density shape in [0, 1]; 0 means no cloud at this location.
     */
    public static float cloudBase(float shapeR, float shapeG, float shapeB, float shapeA,
                                  float heightFraction, float coverage, float cloudType) {
        float cov = clamp01(coverage);
        if (cov <= WEATHER_MIN_COVERAGE) {
            return 0.0f;
        }
        float h = clamp01(heightFraction);
        float base = perlinWorleyBase(shapeR, shapeFbm(shapeG, shapeB, shapeA));
        base *= heightWindow(h, cloudType);
        float localCov = cov * topCoverageShrink(h, cloudType);
        if (localCov <= WEATHER_MIN_COVERAGE) {
            return 0.0f;
        }
        return clamp01(clamp01((base - (1.0f - localCov)) / Math.max(localCov, 1.0e-4f))
                * localCov);
    }

    /**
     * One detail erosion stage (Cloudscape {@code erodeOctave}): the detail FBM carves cloud
     * away, more strongly at edges/creases than in dense cores; near the cloud base the
     * detail is flipped to wispy, above it is billowy.
     *
     * @param base          current cloud density shape 0..1
     * @param detailWeights dot of the detail texture RGB with the octave weights
     * @param erosion       tier detail amount (0..1)
     * @param amount        mid (0.11) or fine (0.78) erosion stage amount
     * @param heightFraction local cloud height fraction 0..1
     */
    public static float erodeOctave(float base, float detailWeights, float erosion,
                                    float amount, float heightFraction) {
        float n = clamp01(detailWeights);
        float h = clamp01(heightFraction);
        float wisp = clamp01(h * DETAIL_WISPY_HEIGHT_SCALE);
        float m = n + ((1.0f - n) - n) * wisp;
        float threshold = m * clamp01(erosion) * Math.max(0.0f, amount);
        float span = Math.max(1.0f - threshold, 1.0e-4f);
        return clamp01((clamp01(base) - threshold) / span);
    }

    /** Sharpness density-ramp width: 1.0 soft (0..1) down to 0.03 crisp (Cloudscape). */
    public static float sharpnessWidth(float sharpness) {
        float s = clamp01(sharpness);
        double power = Math.pow((double) s, (double) SHARPNESS_WIDTH_EXPONENT);
        return (float) (1.0d + ((double) SHARPNESS_MIN_WIDTH - 1.0d) * power);
    }

    /** Sharpness cut of the faint outer density fringe (Cloudscape sharpness slider). */
    public static float sharpenDensity(float density, float sharpness) {
        float s = clamp01(sharpness);
        float width = Math.max(sharpnessWidth(s), 1.0e-4f);
        return clamp01((clamp01(density) - s * SHARPNESS_CUT) / width);
    }

    /**
     * Extinction per block for a density preset, calibrated so the thinner Minecraft lid
     * keeps Cloudscape's vertical optical depth for a 2.9 km reference cloud:
     * {@code sigma = 45 * density * 2.9 / rangeBlocks}.
     */
    public static float extinctionPerBlock(float density, float rangeBlocks) {
        float range = Math.max(rangeBlocks, 1.0f);
        float d = Math.max(0.0f, finiteOrZero(density));
        return EXTINCTION_REFERENCE_PER_KM * d * EXTINCTION_REFERENCE_THICKNESS_KM / range;
    }

    /** Beer-Lambert step opacity for one primary sample. */
    public static float stepAlpha(float density, float sigmaPerBlock, float stepBlocks) {
        double opticalDepth = (double) Math.max(0.0f, finiteOrZero(density))
                * (double) Math.max(0.0f, finiteOrZero(sigmaPerBlock))
                * (double) Math.max(0.0f, finiteOrZero(stepBlocks));
        return (float) (1.0d - Math.exp(-opticalDepth));
    }

    /** Number of primary steps for a ray segment (Cloudscape adaptive step count). */
    public static int adaptiveStepCount(float segmentBlocks) {
        float seg = Math.max(0.0f, finiteOrZero(segmentBlocks));
        float t = clamp01(seg / ADAPTIVE_STEP_FULL_SEGMENT_BLOCKS);
        float steps = VOLUME_STEPS * (ADAPTIVE_STEP_MIN_FRACTION
                + (1.0f - ADAPTIVE_STEP_MIN_FRACTION) * t);
        return Math.max(1, Math.min(VOLUME_STEPS, (int) (steps + 0.5f)));
    }

    /**
     * Log2 texture mip bias for the per-pixel footprint: {@code lod = log2(t * pixelAngle) +
     * log2(resolution / tileBlocks)}. {@code pixelAngle} is radians per screen pixel
     * (2 * tan(fovY/2) / screenHeight). Mirrored by ShapeLodBias/MidLodBias/FineLodBias.
     */
    public static float lodBias(float pixelAngle, float resolution, float tileBlocks) {
        float angle = finiteOrZero(pixelAngle);
        float tile = Math.max(finiteOrZero(tileBlocks), 1.0f);
        if (angle <= 1.0e-9f) {
            return 0.0f;
        }
        return (float) (Math.log((double) angle * (double) resolution / (double) tile)
                / Math.log(2.0d));
    }

    // ---- Cloudscape / Nubis lighting ---------------------------------------------------

    /** Henyey-Greenstein phase function (g positive = forward scattering lobe). */
    public static float phaseHG(float cosAngle, float g) {
        float c = Math.max(-1.0f, Math.min(1.0f, finiteOrZero(cosAngle)));
        double g2 = (double) g * (double) g;
        double denominator = 1.0d + g2 - 2.0d * (double) g * (double) c;
        double base = Math.max(denominator, 1.0e-4d);
        return (float) ((1.0d - g2) / (4.0d * Math.PI * Math.pow(base, 1.5d)));
    }

    /** Dual-lobe cloud phase: predominantly forward scattering (0.82) + back lobe (-0.25). */
    public static float cloudPhase(float cosAngle, float scale) {
        return phaseHG(cosAngle, HG_BACK_G * scale) * (1.0f - PHASE_FORWARD_MIX)
                + phaseHG(cosAngle, HG_FORWARD_G * scale) * PHASE_FORWARD_MIX;
    }

    /**
     * Multi-scattering Beer approximation: three octaves at 1x, 0.5x and 0.25x optical depth
     * weighted 1.0, 0.5 and 0.25 (Cloudscape {@code beer}).
     */
    public static float multiScatterBeer(float ph0, float ph1, float ph2, float opticalDepth) {
        double od = Math.max(0.0d, finiteOrZero(opticalDepth));
        return (float) ((double) ph0 * Math.exp(-od)
                + (double) MULTISCAT_WEIGHT_2 * (double) ph1 * Math.exp(-od * MULTISCAT_EXTINCTION_2)
                + (double) MULTISCAT_WEIGHT_3 * (double) ph2 * Math.exp(-od * MULTISCAT_EXTINCTION_3));
    }

    /** Directional powder factor weight: stronger looking away from the sun. */
    public static float powderWeight(float cosSun) {
        float c = Math.max(-1.0f, Math.min(1.0f, finiteOrZero(cosSun)));
        return POWDER_STRENGTH * clamp01(0.5f - 0.5f * c) + POWDER_BASE;
    }

    /** Powder dimming of thin cloud edges (Cloudscape powder). */
    public static float powder(float stepOpticalScalar, float powderWeight) {
        double s = Math.max(0.0d, finiteOrZero(stepOpticalScalar));
        float edge = (float) (1.0d - Math.exp(-s * (double) POWDER_SCALE));
        float w = clamp01(powderWeight);
        return clamp01(1.0f + (edge - 1.0f) * w);
    }

    /**
     * Nubis in-scatter probability (Cloudscape crease shading): thin outer density and cloud
     * bases receive less in-scattered light, producing dark creases between billows and
     * bright rounded rims.
     */
    public static float inScatter(float unscaledDensity, float heightFraction, float crease) {
        float h = clamp01(heightFraction);
        float dens = clamp01(unscaledDensity * CREASE_DEPTH_SCALE);
        float exponentRaw = remap(h, CREASE_DEPTH_HEIGHT_LOW, CREASE_DEPTH_HEIGHT_HIGH,
                CREASE_DEPTH_EXP_LOW, CREASE_DEPTH_EXP_HIGH);
        if (!Float.isFinite(exponentRaw)) {
            exponentRaw = 1.0f;
        }
        float exponent = Math.max(CREASE_DEPTH_EXP_LOW,
                Math.min(CREASE_DEPTH_EXP_HIGH, exponentRaw));
        float depthP = CREASE_DEPTH_BASE + (float) Math.pow((double) dens, (double) exponent);
        float vertRaw = remap(h, CREASE_VERTICAL_HEIGHT_LOW,
                CREASE_VERTICAL_HEIGHT_HIGH, CREASE_VERTICAL_LOW, CREASE_VERTICAL_HIGH);
        if (!Float.isFinite(vertRaw)) {
            vertRaw = CREASE_VERTICAL_LOW;
        }
        float vertBase = Math.max(CREASE_VERTICAL_LOW,
                Math.min(CREASE_VERTICAL_HIGH, vertRaw));
        float vertP = (float) Math.pow((double) vertBase, (double) CREASE_VERTICAL_POWER);
        float combined = clamp01(depthP * vertP * CREASE_INSCT_SCALE);
        return clamp01(1.0f + (combined - 1.0f) * clamp01(crease));
    }

    /** Blend weight between ambient bottom and top colors at height fraction h. */
    public static float ambientMix(float heightFraction) {
        return clamp01(heightFraction);
    }

    // ---- helpers -----------------------------------------------------------------------

    private static float remap(float value, float inLow, float inHigh, float outLow,
                               float outHigh) {
        if (inHigh <= inLow + 1.0e-7f) {
            return outLow;
        }
        float t = (value - inLow) / (inHigh - inLow);
        return outLow + (outHigh - outLow) * t;
    }

    private static float smoothstep(float edge0, float edge1, float x) {
        if (edge1 <= edge0) {
            return x >= edge1 ? 1.0f : 0.0f;
        }
        float t = clamp01((x - edge0) / (edge1 - edge0));
        return t * t * (3.0f - 2.0f * t);
    }

    private static float finiteOrZero(float value) {
        return Float.isFinite(value) ? value : 0.0f;
    }

    private static float clamp01(float value) {
        if (!Float.isFinite(value)) {
            return 0.0f;
        }
        return Math.max(0.0f, Math.min(1.0f, value));
    }

    private CloudVolume() {
    }
}
