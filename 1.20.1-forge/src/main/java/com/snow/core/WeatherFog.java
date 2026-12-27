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
 *   <li>medium snow: 48..160 blocks - moderate snow visibility ~160 m</li>
 *   <li>heavy snow: 12..64 blocks - heavy snow visibility ~64 m</li>
 *   <li>blizzard: 1..16 blocks - severe whiteout visibility 16 m (~52 ft), well inside the US
 *       National Weather Service blizzard criterion of visibility below 1/4 mile (402 m) and
 *       matching the near-zero sight of a real severe blizzard whiteout</li>
 * </ul>
 *
 * <p>Fog color is always <b>pure white</b> in every Snow weather (plain snow, medium, heavy and
 * blizzard) and at any time of day: {@link #whiteness(float)} is 1.0 throughout, so the fog is
 * neutral white rather than blue-tinted and the blizzard whiteout is a solid white wall.</p>
 *
 * <p>Fog also <b>covers the rendered snow particles</b>: {@link #snowflakeVisibility(float, float)}
 * maps a camera distance to an alpha multiplier for snowflakes (the layered canopy flakes). It
 * starts at 1 on the fog near plane and falls along the same smoothstep curve the fog shader
 * uses to 0 at {@link #snowflakeFadeEndBlocks(float)} - 80% of the way to the fog far plane
 * (blizzard 1..13 blocks) - so flakes dissolve into the white fog instead of staying crisp and
 * opaque in front of fogged terrain. Both the layered canopy and vanilla weather columns
 * multiply their vertex alpha by this factor (columns also use the particle shader with the
 * same FogStart/FogEnd/FogColor uniforms), so all falling snow is covered by fog at distance.
 * In addition the client renders a camera-centered 3D volumetric white fog shell stack around
 * the player ({@code com.snow.core.VolumeFog} / {@code SnowFogVolumeRenderer}) with depth
 * testing so the fog fills the whole scene in every direction, including the sky.</p>
 */
public final class WeatherFog {
    /** Fog harshness values for plain snow, medium, heavy and blizzard (quarters of the ramp). */
    private static final float[] HARSHNESS = {0.0f, 1.0f / 3.0f, 2.0f / 3.0f, 1.0f};
    /** Fog start plane in world blocks (1 block = 1 m) at each harshness tier. */
    private static final float[] NEAR_BLOCKS = {768.0f, 48.0f, 12.0f, 1.0f};
    /** Fog end plane / meteorological visibility in world blocks at each harshness tier. */
    private static final float[] FAR_BLOCKS = {1024.0f, 160.0f, 64.0f, 16.0f};
    /**
     * Fraction of the near..far fog span over which snowflakes fade out: they are fully covered
     * by fog at 80% of the visibility distance (before terrain itself fully disappears).
     */
    public static final float SNOWFLAKE_FADE_FRACTION = 0.80f;
    /** Fog color is pure white for every weather type and time of day. */
    public static final float PURE_WHITE = 1.0f;
    /** Real-world NWS blizzard criterion: visibility below 1/4 mile (402 m). */
    public static final float NWS_BLIZZARD_VISIBILITY_BLOCKS = 402.0f;
    /** Blizzard fog visibility in blocks/meters at the 1 block = 1 m world scale. */
    public static final float BLIZZARD_VISIBILITY_BLOCKS = 16.0f;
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

    /** Distance in blocks where snowflakes have completely faded into the fog. */
    public static float snowflakeFadeEndBlocks(float harshness) {
        float h = clampHarshness(harshness);
        float near = interpolate(NEAR_BLOCKS, h);
        float far = interpolate(FAR_BLOCKS, h);
        return near + (far - near) * SNOWFLAKE_FADE_FRACTION;
    }

    /**
     * Alpha multiplier for a snowflake at {@code distanceBlocks} from the camera: 1 up to the
     * fog near plane, then the inverse of the fog shader's smoothstep fog factor down to 0 at
     * {@link #snowflakeFadeEndBlocks(float)} (and beyond). Non-finite distances fade to 0.
     */
    public static float snowflakeVisibility(float distanceBlocks, float harshness) {
        if (!Float.isFinite(distanceBlocks)) {
            return 0.0f;
        }
        float h = clampHarshness(harshness);
        float near = interpolate(NEAR_BLOCKS, h);
        float coverFar = near + (interpolate(FAR_BLOCKS, h) - near) * SNOWFLAKE_FADE_FRACTION;
        if (distanceBlocks <= near) {
            return 1.0f;
        }
        if (distanceBlocks >= coverFar) {
            return 0.0f;
        }
        float t = (distanceBlocks - near) / (coverFar - near);
        t = Math.max(0.0f, Math.min(1.0f, t));
        float smooth = t * t * (3.0f - 2.0f * t);
        return 1.0f - smooth;
    }

    /**
     * How much the fog color blends toward pure white: always {@link #PURE_WHITE} (1.0), for
     * every Snow weather tier and at any world time so fog is pure white at all times.
     */
    public static float whiteness(float harshness) {
        clampHarshness(harshness); // preserves the public validation contract; result is always white
        return PURE_WHITE;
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
