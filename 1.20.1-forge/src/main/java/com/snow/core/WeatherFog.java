package com.snow.core;

/**
 * Pure weather-fog math shared by the client fog hook and unit tests.
 *
 * <p>The Snow weather tiers raise a single fog harshness value from 0 (plain snow) through 1/3
 * (medium snow) and 2/3 (heavy snow) to 1 (blizzard). The client interpolates that scalar
 * linearly across weather transitions and calls {@link #range(float, float)} each frame with the
 * current render distance in blocks (chunks * 16; at the 1 block = 1 meter Minecraft scale that
 * is also meters).</p>
 *
 * <p>Both fog boundaries tighten as harshness rises, so each harsher weather is visibly
 * foggier:</p>
 * <ul>
 *   <li>near: 50% of the view distance at plain snow, closing to 4% in a blizzard</li>
 *   <li>far: 95% of the view distance at plain snow, closing to 38% in a blizzard</li>
 * </ul>
 *
 * <p>Calibration at the 32-chunk target view distance (512 blocks = 512 m):
 * plain snow fog ends at 486 m, medium at 390 m (~1/4 mile), heavy at 294 m and blizzard at
 * 195 m (~1/8 mile). The US National Weather Service defines a blizzard as reducing visibility
 * to below 1/4 mile (402 m) frequently; 195 m is a severe real-world blizzard whiteout inside
 * that bound at the game's 1-block-per-meter scale. Because the fractions scale with render
 * distance, a smaller 12-chunk view (192 blocks) gives proportionally dense blizzard fog ending
 * at 73 m instead of becoming useless beyond the horizon.</p>
 */
public final class WeatherFog {
    /** Near fog plane as a fraction of render distance at plain snow (harshness 0). */
    public static final float SNOW_NEAR_FRACTION = 0.50f;
    /** Near fog plane as a fraction of render distance at full blizzard (harshness 1). */
    public static final float BLIZZARD_NEAR_FRACTION = 0.04f;
    /** Far fog plane as a fraction of render distance at plain snow (harshness 0). */
    public static final float SNOW_FAR_FRACTION = 0.95f;
    /** Far fog plane as a fraction of render distance at full blizzard (harshness 1). */
    public static final float BLIZZARD_FAR_FRACTION = 0.38f;
    /** Minimal view distance accepted from the caller, in blocks (one chunk). */
    public static final float MIN_VIEW_DISTANCE_BLOCKS = 16.0f;

    /** Fog near/far planes in blocks. */
    public record Range(float nearBlocks, float farBlocks) {
    }

    /**
     * Computes fog start/end distances for a weather harshness (0..1) and render distance in
     * blocks. Invalid/out-of-range harness values are clamped; the result is always a finite
     * range with {@code farBlocks > nearBlocks}.
     */
    public static Range range(float harshness, float viewDistanceBlocks) {
        float h = Float.isFinite(harshness) ? Math.max(0.0f, Math.min(1.0f, harshness)) : 0.0f;
        float view = Float.isFinite(viewDistanceBlocks)
                ? Math.max(MIN_VIEW_DISTANCE_BLOCKS, viewDistanceBlocks) : 512.0f;
        float nearFraction = lerp(SNOW_NEAR_FRACTION, BLIZZARD_NEAR_FRACTION, h);
        float farFraction = lerp(SNOW_FAR_FRACTION, BLIZZARD_FAR_FRACTION, h);
        float near = view * nearFraction;
        float far = Math.max(near + 1.0f, view * farFraction);
        return new Range(near, far);
    }

    /** Far fog plane / meteorological visibility in blocks for the given harshness. */
    public static float visibilityBlocks(float harshness, float viewDistanceBlocks) {
        return range(harshness, viewDistanceBlocks).farBlocks();
    }

    private static float lerp(float from, float to, float t) {
        return from + (to - from) * t;
    }

    private WeatherFog() {
    }
}
