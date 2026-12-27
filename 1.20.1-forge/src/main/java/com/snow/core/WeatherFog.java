package com.snow.core;

/**
 * Pure weather-fog math shared by the client fog hooks and unit tests.
 *
 * <p>The Snow weather tiers raise a single fog harshness value from 0 (plain snow) through 1/3
 * (medium snow) and 2/3 (heavy snow) to 1 (blizzard). The client interpolates that scalar
 * linearly over weather transitions and maps it through this class to fixed fog planes in
 * world blocks. At the 1 block = 1 meter Minecraft scale these are real-world sight distances,
 * independent of render distance (the fog hook only ever pulls the vanilla planes closer, so a
 * shorter render distance naturally caps them):</p>
 *
 * <ul>
 *   <li>plain snow: 768..1024 blocks - light-snow visibility (&gt;1 km) is beyond the normal
 *       32-chunk view, so plain snow keeps vanilla fog untouched</li>
 *   <li>medium snow: 96..320 blocks - moderate snow visibility ~320 m</li>
 *   <li>heavy snow: 32..160 blocks - heavy snow visibility ~160 m</li>
 *   <li>blizzard: 4..48 blocks - severe whiteout visibility 48 m (~157 ft), well inside the US
 *       National Weather Service blizzard criterion of visibility below 1/4 mile (402 m) and
 *       matching the near-zero to ~100 m sight commonly reported in real blizzards</li>
 * </ul>
 *
 * <p>Fog color also blends toward pure white as harshness rises ({@link #whiteness(float)}):
 * 0 at plain snow, 0.35 at medium, 0.70 at heavy and 1.0 (pure white) in a blizzard, so the
 * blizzard whiteout is a solid white wall.</p>
 */
public final class WeatherFog {
    /** Fog harshness values for plain snow, medium, heavy and blizzard (quarters of the ramp). */
    private static final float[] HARSHNESS = {0.0f, 1.0f / 3.0f, 2.0f / 3.0f, 1.0f};
    /** Fog start plane in world blocks (1 block = 1 m) at each harshness tier. */
    private static final float[] NEAR_BLOCKS = {768.0f, 96.0f, 32.0f, 4.0f};
    /** Fog end plane / meteorological visibility in world blocks at each harshness tier. */
    private static final float[] FAR_BLOCKS = {1024.0f, 320.0f, 160.0f, 48.0f};
    /** How far the fog color moves toward pure white at each harshness tier. */
    private static final float[] WHITENESS = {0.0f, 0.35f, 0.70f, 1.0f};
    /** Real-world NWS blizzard criterion: visibility below 1/4 mile (402 m). */
    public static final float NWS_BLIZZARD_VISIBILITY_BLOCKS = 402.0f;
    /** Blizzard fog visibility in blocks/meters at the 1 block = 1 m world scale. */
    public static final float BLIZZARD_VISIBILITY_BLOCKS = 48.0f;
    /** Fog near/far planes in blocks. */
    public record Range(float nearBlocks, float farBlocks) {
    }

    /**
     * Returns the fog near/far planes in blocks for a weather harshness (0..1). Values between
     * the four tier points interpolate linearly so weather transitions change fog smoothly;
     * out-of-range or non-finite values are clamped safely.
     */
    public static Range range(float harshness) {
        float h = clampHarshness(harshness);
        return new Range(interpolate(NEAR_BLOCKS, h), interpolate(FAR_BLOCKS, h));
    }

    /** Fog visibility (far plane) in blocks/meters for the given harshness. */
    public static float visibilityBlocks(float harshness) {
        return interpolate(FAR_BLOCKS, clampHarshness(harshness));
    }

    /** How much the fog color blends toward pure white (0 = native biome fog, 1 = pure white). */
    public static float whiteness(float harshness) {
        return interpolate(WHITENESS, clampHarshness(harshness));
    }

    private static float clampHarshness(float harshness) {
        if (!Float.isFinite(harshness)) {
            return 0.0f;
        }
        return Math.max(0.0f, Math.min(1.0f, harshness));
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
