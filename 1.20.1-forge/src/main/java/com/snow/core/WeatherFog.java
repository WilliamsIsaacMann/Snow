package com.snow.core;

/**
 * Real-world atmospheric fog model for the Snow weather tiers.
 *
 * <p>The model follows Koschmieder's law / Beer-Lambert extinction used by meteorology to
 * relate visibility to the extinction coefficient of the air:</p>
 *
 * <pre>
 *   contrast(d) = exp(-beta * d)                  (Beer-Lambert)
 *   V           = 3.912 / beta                    (Koschmieder, 2% contrast threshold)
 *   T(d)        = exp(-beta * d)                  (transmittance at distance d)
 *   fog(d)      = 1 - T(d)                        (raw fog amount at distance d)
 * </pre>
 *
 * <p>Instead of a flat two-ended linear band, fog therefore builds exponentially from the
 * camera: close objects are almost clear and distant objects dissolve gradually into the
 * horizon. The meteorological optical ranges (visibility V in world blocks, with the
 * Minecraft 1 block = 1 m scale) for the four weather types are:</p>
 *
 * <ul>
 *   <li>plain snow: 1024 m - light snow visibility (around the 1 km fog/mist boundary),
 *       extinction 0.00382 /m</li>
 *   <li>medium snow: 220 m - moderate snow visibility</li>
 *   <li>heavy snow: 88 m - heavy snow visibility</li>
 *   <li>blizzard: 24 m - severe blizzard whiteout, far inside the US National Weather
 *       Service blizzard criterion of visibility below 1/4 mile (402 m)</li>
 * </ul>
 *
 * <p>When no snow is falling ({@code snowfall = 0}, the clear weather state) the visibility
 * opens to a clean polar-air 20 km; snow transitions interpolate visibility smoothly between
 * the clear air and the snow tier (clouds/fog fade together with the snowfall).</p>
 *
 * <p>The vanilla terrain fog shader uses a linear smoothstep curve, so {@link #terrainRange}
 * approximates the exponential extinction with planes starting at the camera (near = 0, no
 * flat-band edge) and ending at {@link #TERRAIN_FAR_FRACTION} of the visibility; the custom
 * 3D shell fog and the snowflake fade use the exact exponential law. Fog color and sky
 * horizon are produced from the same atmospheric palette ({@code AtmosphereSky}) so the
 * horizon always blends seamlessly into the sky instead of showing a bright stripe.</p>
 */
public final class WeatherFog {
    /** Koschmieder constant for the 2% contrast threshold (-ln(0.02) = 3.912). */
    public static final float KOSCHMIEDER_CONSTANT = 3.912f;
    /** Harshness keyframes for plain snow, medium snow, heavy snow and blizzard. */
    private static final float[] HARSHNESS = {0.0f, 1.0f / 3.0f, 2.0f / 3.0f, 1.0f};

    /** Light snow (plain snow weather): visibility ~1 km (fog/mist boundary). */
    public static final float VISIBILITY_LIGHT_SNOW_BLOCKS = 1024.0f;
    /** Medium snow: moderate snow visibility. */
    public static final float VISIBILITY_MEDIUM_SNOW_BLOCKS = 220.0f;
    /** Heavy snow: heavy snow visibility. */
    public static final float VISIBILITY_HEAVY_SNOW_BLOCKS = 88.0f;
    /** Severe blizzard whiteout visibility in blocks/meters. */
    public static final float BLIZZARD_VISIBILITY_BLOCKS = 24.0f;
    /** Clean-air clear weather visibility (20 km) used when no snow is falling. */
    public static final float CLEAR_VISIBILITY_BLOCKS = 20_000.0f;
    private static final float[] VISIBILITY_BLOCKS = {
            VISIBILITY_LIGHT_SNOW_BLOCKS, VISIBILITY_MEDIUM_SNOW_BLOCKS,
            VISIBILITY_HEAVY_SNOW_BLOCKS, BLIZZARD_VISIBILITY_BLOCKS
    };

    /** Real-world NWS blizzard criterion: visibility below 1/4 mile (402 m). */
    public static final float NWS_BLIZZARD_VISIBILITY_BLOCKS = 402.0f;
    /**
     * Vanilla linear smoothstep fog approximation: fog starts at the camera (near = 0) and
     * reaches full strength at 72% of the Koschmieder visibility, which closely tracks the
     * exponential curve over the visible range and removes the old far-edge "white band".
     */
    public static final float TERRAIN_FAR_FRACTION = 0.72f;
    /** Fraction of the visibility distance where snowflakes begin fading. */
    public static final float SNOWFLAKE_FADE_START_FRACTION = 0.25f;
    /** Fraction of the visibility distance where snowflakes have completely faded out. */
    public static final float SNOWFLAKE_FADE_END_FRACTION = 0.80f;

    /** Fog near/far planes in world blocks. */
    public record Range(float nearBlocks, float farBlocks) {
    }

    /**
     * Atmospheric fog domain for the 3D volume shells: from the camera (0) to the effective
     * Koschmieder visibility in blocks. At {@code far} the raw exponential fog amount is
     * 1 - exp(-3.912) = 0.98.
     */
    public static Range range(float harshness, float snowfall) {
        return new Range(0.0f, effectiveVisibility(harshness, snowfall));
    }

    /** Same as {@link #range(float, float)} while snowing ({@code snowfall = 1}). */
    public static Range range(float harshness) {
        return range(harshness, 1.0f);
    }

    /**
     * Planes passed to the vanilla terrain fog shader (a linear smoothstep approximation of
     * the exponential extinction): near = 0 (so haze never starts at a hard band) and
     * far = {@link #TERRAIN_FAR_FRACTION} * effective visibility.
     */
    public static Range terrainRange(float harshness, float snowfall) {
        float far = effectiveVisibility(harshness, snowfall) * TERRAIN_FAR_FRACTION;
        return new Range(0.0f, Math.max(0.5f, far));
    }

    /** Meteorological optical range (visibility) in blocks for a snow harshness 0..1. */
    public static float visibilityBlocks(float harshness) {
        return interpolate(VISIBILITY_BLOCKS, clampHarshness(harshness));
    }

    /**
     * Effective extinction coefficient beta (1/blocks) including the clear/snow transition:
     * Beer-Lambert optical depth is proportional to the amount of snow in the air, so beta
     * interpolates LINEARLY with the snowfall amount from clean clear air
     * ({@link #CLEAR_VISIBILITY_BLOCKS} = 20 km) to the current weather tier's extinction.
     * Interpolating visibility directly between 20 km and 24 m would make the fog open up in
     * the first fraction of a second of a blizzard-&gt;clear transition (visibility would jump
     * from 24 m to hundreds of blocks almost immediately); interpolating extinction keeps the
     * whiteout dense until the snowfall has actually faded, so clear weather transitions and
     * the fade back into snow are smooth.
     */
    public static float effectiveExtinction(float harshness, float snowfall) {
        float snow = clampUnit(snowfall);
        float betaTier = extinctionForVisibility(visibilityBlocks(harshness));
        float betaClear = KOSCHMIEDER_CONSTANT / CLEAR_VISIBILITY_BLOCKS;
        return betaClear + (betaTier - betaClear) * snow;
    }

    /**
     * Effective meteorological visibility (Koschmieder 3.912 / beta) including the clear/snow
     * transition: {@code snowfall = 1} gives the weather tier visibility, {@code snowfall = 0}
     * gives clean clear-air visibility (20 km), values in between follow the linear extinction
     * blend of {@link #effectiveExtinction(float, float)}.
     */
    public static float effectiveVisibility(float harshness, float snowfall) {
        return KOSCHMIEDER_CONSTANT / Math.max(1.0e-6f, effectiveExtinction(harshness, snowfall));
    }

    /** Extinction coefficient beta in 1/blocks for a snow harshness (Koschmieder 3.912 / V). */
    public static float extinction(float harshness) {
        return extinctionForVisibility(visibilityBlocks(harshness));
    }

    /** Extinction coefficient beta in 1/blocks for snow harshness and snowfall amount. */
    public static float extinction(float harshness, float snowfall) {
        return effectiveExtinction(harshness, snowfall);
    }

    private static float extinctionForVisibility(float visibilityBlocks) {
        return KOSCHMIEDER_CONSTANT / Math.max(1.0f, visibilityBlocks);
    }

    /** Beer-Lambert transmittance exp(-beta * d) at a distance for a snow harshness. */
    public static float transmittance(float distanceBlocks, float harshness) {
        if (Float.isNaN(distanceBlocks) || distanceBlocks <= 0.0f) {
            return 1.0f;
        }
        if (distanceBlocks == Float.POSITIVE_INFINITY) {
            return 0.0f;
        }
        return (float) Math.exp(-(double) extinction(harshness) * (double) distanceBlocks);
    }

    /** Raw exponential fog amount 1 - exp(-beta * d) at a distance for a snow harshness. */
    public static float fogAmount(float distanceBlocks, float harshness) {
        if (Float.isNaN(distanceBlocks)) {
            return 0.0f;
        }
        return 1.0f - transmittance(distanceBlocks, harshness);
    }

    /** Distance in blocks where snowflakes begin fading into the fog (25% of visibility). */
    public static float snowflakeFadeStartBlocks(float harshness) {
        return visibilityBlocks(harshness) * SNOWFLAKE_FADE_START_FRACTION;
    }

    /** Distance in blocks where snowflakes have completely faded into the fog (80% of visibility). */
    public static float snowflakeFadeEndBlocks(float harshness) {
        return visibilityBlocks(harshness) * SNOWFLAKE_FADE_END_FRACTION;
    }

    /**
     * Alpha multiplier for a snowflake at {@code distanceBlocks} from the camera. Flakes stay
     * fully opaque until {@link #snowflakeFadeStartBlocks(float)}, then fade along the
     * normalized Beer-Lambert transmittance down to 0 at
     * {@link #snowflakeFadeEndBlocks(float)}. Using the exponential transmittance keeps the
     * flake fade physically consistent with the fog extinction (distant flakes dissolve faster
     * in the optical depth sense) while still keeping near/mid flakes strong pure white.
     * Non-finite distances fade to 0.
     */
    public static float snowflakeVisibility(float distanceBlocks, float harshness) {
        if (!Float.isFinite(distanceBlocks)) {
            return 0.0f;
        }
        float h = clampHarshness(harshness);
        float start = snowflakeFadeStartBlocks(h);
        float end = snowflakeFadeEndBlocks(h);
        if (distanceBlocks <= start) {
            return 1.0f;
        }
        if (distanceBlocks >= end) {
            return 0.0f;
        }
        float beta = extinction(h);
        float tStart = (float) Math.exp(-(double) beta * (double) start);
        float tEnd = (float) Math.exp(-(double) beta * (double) end);
        float denominator = tStart - tEnd;
        if (denominator <= 1.0e-6f) {
            return 0.0f;
        }
        float normalized = (float) ((Math.exp(-(double) beta * (double) distanceBlocks) - (double) tEnd)
                / (double) denominator);
        return Math.max(0.0f, Math.min(1.0f, normalized));
    }

    /**
     * Precomputed per-frame snowflake fade curve for one fog harshness: the same curve as
     * {@link #snowflakeVisibility(float, float)} sampled into a 256-entry distance lookup table,
     * so renderers can fade tens of thousands of snowflake vertices per frame with one array
     * lookup instead of three {@code Math.exp} calls per vertex. Render-thread friendly and
     * immutable; create once per frame/pass with {@link #snowflakeFade(float)}.
     */
    public static final class SnowflakeFade {
        private static final int LUT_SEGMENTS = 256;
        private final float start;
        private final float end;
        private final float invEnd;
        private final float[] lut;

        private SnowflakeFade(float harshness) {
            float h = clampHarshness(harshness);
            this.start = snowflakeFadeStartBlocks(h);
            this.end = snowflakeFadeEndBlocks(h);
            this.invEnd = end > 1.0e-4f ? 1.0f / end : 0.0f;
            float beta = extinction(h);
            float tStart = (float) Math.exp(-(double) beta * (double) start);
            float tEnd = (float) Math.exp(-(double) beta * (double) end);
            float denominator = tStart - tEnd;
            float[] table = new float[LUT_SEGMENTS + 1];
            for (int i = 0; i <= LUT_SEGMENTS; i++) {
                float distance = end * (float) i / (float) LUT_SEGMENTS;
                if (distance <= start || denominator <= 1.0e-6f) {
                    table[i] = 1.0f;
                } else if (distance >= end) {
                    table[i] = 0.0f;
                } else {
                    float normalized = (float) ((Math.exp(-(double) beta * (double) distance)
                            - (double) tEnd) / (double) denominator);
                    table[i] = Math.max(0.0f, Math.min(1.0f, normalized));
                }
            }
            this.lut = table;
        }

        /** Visibility multiplier 1 (opaque) .. 0 (swallowed by fog) at a camera distance. */
        public float visibility(float distanceBlocks) {
            if (!Float.isFinite(distanceBlocks) || distanceBlocks >= end || invEnd <= 0.0f) {
                return 0.0f;
            }
            if (distanceBlocks <= start) {
                return 1.0f;
            }
            float position = distanceBlocks * invEnd * (float) LUT_SEGMENTS;
            int index = (int) position;
            if (index >= LUT_SEGMENTS) {
                return 0.0f;
            }
            float fraction = position - (float) index;
            float low = lut[index];
            return low + (lut[index + 1] - low) * fraction;
        }
    }

    /** Builds the precomputed snowflake fade curve for a weather harshness (0..1). */
    public static SnowflakeFade snowflakeFade(float harshness) {
        return new SnowflakeFade(harshness);
    }

    private static float clampHarshness(float harshness) {
        if (!Float.isFinite(harshness)) {
            return 0.0f;
        }
        return Math.max(0.0f, Math.min(1.0f, harshness));
    }

    private static float clampUnit(float value) {
        if (!Float.isFinite(value)) {
            return 0.0f;
        }
        return Math.max(0.0f, Math.min(1.0f, value));
    }

    /** Piecewise-linear interpolation through the four tier keyframes. */
    private static float interpolate(float[] values, float h) {
        for (int i = 0; i + 1 < HARSHNESS.length; i++) {
            float low = HARSHNESS[i];
            float high = HARSHNESS[i + 1];
            if (h <= high) {
                float t = high <= low ? 1.0f : (h - low) / (high - low);
                t = Math.max(0.0f, Math.min(1.0f, t));
                return values[i] + (values[i + 1] - values[i]) * t;
            }
        }
        return values[values.length - 1];
    }

    private WeatherFog() {
    }
}
