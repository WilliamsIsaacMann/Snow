package com.snow.core;

/**
 * Atmospheric sky, fog and cloud palette shared by the sky renderer, cloud renderer, 3D fog
 * shells and the Forge fog-color hook.
 *
 * <p>Everything is driven by three values: the weather fog harshness (0 plain snow -> 1
 * blizzard), the snowfall amount (0 clear -> 1 snowing, interpolated during transitions) and
 * the world time. The goal is a coherent physical sky:</p>
 *
 * <ul>
 *   <li><b>Clear day:</b> realistic Rayleigh-blue zenith fading to a pale blue haze horizon;
 *       no clouds, bright sun.</li>
 *   <li><b>Clear night:</b> very dark navy sky with the full NASA Milky Way / star field, no
 *       clouds.</li>
 *   <li><b>Snowing day:</b> overcast gray stratus/nimbostratus sky (darker with harsher
 *       weather) and a neutral near-white fog/horizon color that matches the cloud base, so
 *       there is no pure-white stripe against a blue sky. Cloud textures are drawn on top in
 *       {@code SnowCloudRenderer}.</li>
 *   <li><b>Snowing night:</b> dark neutral gray-blue overcast and dim gray fog (neutral
 *       R=G=B-ish hue, never brightly white at night); stars are attenuated and mostly hidden
 *       behind the cloud layer except through thin gaps in light snow.</li>
 * </ul>
 *
 * <p>The horizon color returned here is used both as the fog color (Forge
 * {@code ComputeFogColor}) and as the sky-dome horizon vertex color, which makes the fogged
 * terrain, 3D fog shells, clouds at the horizon and the sky gradient converge to the exact
 * same color - eliminating the visible "weird line" band at the horizon.</p>
 */
public final class AtmosphereSky {
    private static final RGB CLEAR_DAY_ZENITH = new RGB(0.20f, 0.43f, 0.80f);
    private static final RGB CLEAR_DAY_HORIZON = new RGB(0.66f, 0.81f, 0.94f);
    private static final RGB CLEAR_NIGHT_ZENITH = new RGB(0.008f, 0.012f, 0.030f);
    private static final RGB CLEAR_NIGHT_HORIZON = new RGB(0.030f, 0.040f, 0.070f);

    private static final RGB SNOW_DAY_ZENITH_LIGHT = new RGB(0.66f, 0.68f, 0.71f);
    private static final RGB SNOW_DAY_ZENITH_HEAVY = new RGB(0.36f, 0.38f, 0.41f);
    private static final RGB SNOW_DAY_FOG_LIGHT = new RGB(0.89f, 0.92f, 0.95f);
    private static final RGB SNOW_DAY_FOG_HEAVY = new RGB(0.95f, 0.96f, 0.97f);

    private static final RGB SNOW_NIGHT_ZENITH_LIGHT = new RGB(0.085f, 0.100f, 0.130f);
    private static final RGB SNOW_NIGHT_ZENITH_HEAVY = new RGB(0.040f, 0.048f, 0.062f);
    private static final RGB SNOW_NIGHT_FOG_LIGHT = new RGB(0.24f, 0.27f, 0.32f);
    private static final RGB SNOW_NIGHT_FOG_HEAVY = new RGB(0.20f, 0.22f, 0.26f);

    private static final RGB CLOUD_DAY_TINT = new RGB(1.0f, 1.0f, 1.0f);
    private static final RGB CLOUD_NIGHT_TINT = new RGB(0.085f, 0.100f, 0.130f);
    private static final RGB CLOUD_TWILIGHT_TINT = new RGB(0.85f, 0.68f, 0.58f);

    /** Linear RGB triple with small interpolation helpers for pure sky math. */
    public record RGB(float r, float g, float b) {
        public RGB lerp(RGB other, float t) {
            float f = clamp01(t);
            return new RGB(r + (other.r - r) * f, g + (other.g - g) * f, b + (other.b - b) * f);
        }

        public RGB scale(float factor) {
            return new RGB(r * factor, g * factor, b * factor);
        }
    }

    /**
     * Complete atmospheric palette for one frame.
     *
     * @param zenith         sky color overhead
     * @param horizon        sky horizon color == fog color (pure white-ish day snow, neutral
     *                       dim night snow, pale blue clear, dark blue clear night)
     * @param cloudTint      tint multiplied onto the cloud texture RGB (day white, night dim
     *                       blue-gray, warm at twilight)
     * @param daylight       smooth daylight factor 0..1 from the sun altitude
     * @param starVisibility additive star brightness 0..1 (includes daylight and cloud
     *                       attenuation; the cloud alpha layer further hides stars)
     * @param overcast       how far the sky base has blended from clear blue to snow overcast
     *                       (equals cloud coverage factor 0..1)
     * @param sunX/sunY/sunZ unit sun direction in Minecraft world axes
     * @param moonX/Y/Z      unit moon direction in Minecraft world axes
     */
    public record SkyColors(RGB zenith, RGB horizon, RGB cloudTint, float daylight,
                            float starVisibility, float overcast,
                            float sunX, float sunY, float sunZ,
                            float moonX, float moonY, float moonZ) {
    }

    /**
     * Computes the atmospheric palette.
     *
     * @param harshness    weather fog harshness 0 (plain snow) .. 1 (blizzard)
     * @param snowfall     snowfall amount 0 (clear / no snow) .. 1 (snowing)
     * @param dayTime      world day time in ticks
     * @param partialTick  render partial tick
     */
    public static SkyColors compute(float harshness, float snowfall, long dayTime,
                                    float partialTick) {
        float h = clampHarshness(harshness);
        float snow = clamp01(snowfall);
        float daylight = CelestialSky.daylight(dayTime, partialTick);
        double[] sun = CelestialSky.sunDirection(dayTime, partialTick);
        double[] moon = CelestialSky.moonDirection(dayTime, partialTick);
        float sunY = (float) sun[1];

        // Clear-sky gradient day/night mix (Rayleigh blue down to pale horizon haze).
        RGB clearZenith = CLEAR_NIGHT_ZENITH.lerp(CLEAR_DAY_ZENITH, daylight);
        RGB clearHorizon = CLEAR_NIGHT_HORIZON.lerp(CLEAR_DAY_HORIZON, daylight);

        // Snow overcast palette: light stratus is paler; heavy/blizzard nimbostratus darker
        // overhead while the fog stays light neutral white by day and neutral gray at night.
        RGB snowDayZenith = SNOW_DAY_ZENITH_LIGHT.lerp(SNOW_DAY_ZENITH_HEAVY, h);
        RGB snowNightZenith = SNOW_NIGHT_ZENITH_LIGHT.lerp(SNOW_NIGHT_ZENITH_HEAVY, h);
        RGB snowZenith = snowNightZenith.lerp(snowDayZenith, daylight);
        RGB snowDayFog = SNOW_DAY_FOG_LIGHT.lerp(SNOW_DAY_FOG_HEAVY, h);
        RGB snowNightFog = SNOW_NIGHT_FOG_LIGHT.lerp(SNOW_NIGHT_FOG_HEAVY, h);
        RGB snowFog = snowNightFog.lerp(snowDayFog, daylight);

        float overcast = overcast(harshness, snowfall);
        RGB zenith = clearZenith.lerp(snowZenith, overcast);
        // The horizon / fog color follows the actual snowfall amount, not the 0.82 cloud
        // coverage: even light plain snow has a neutral near-white horizon haze, and the sky
        // dome matches the fog color exactly with no residual blue stripe.
        RGB horizon = clearHorizon.lerp(snowFog, snow);

        // Clouds: white in daylight, dim at night, slightly warm when the sun sits low.
        RGB cloudTint = CLOUD_NIGHT_TINT.lerp(CLOUD_DAY_TINT, daylight);
        float twilight = 1.0f - clamp01(Math.abs(sunY) / 0.22f);
        if (twilight > 0.0f && sunY > -0.16f) {
            float warm = twilight * 0.45f * daylight;
            cloudTint = cloudTint.lerp(CLOUD_TWILIGHT_TINT, warm);
        }

        // Stars: fade with daylight and with the attenuating cloud layer (gaps in thin stratus
        // still reveal the bright Milky Way; heavy snow/blizzard hide it).
        float cloudAttenuation = snow * (0.25f + 0.70f * h);
        float starVisibility = CelestialSky.starVisibility(dayTime, partialTick)
                * (1.0f - cloudAttenuation);

        return new SkyColors(zenith, horizon, cloudTint, daylight, starVisibility, overcast,
                (float) sun[0], sunY, (float) sun[2],
                (float) moon[0], (float) moon[1], (float) moon[2]);
    }

    /**
     * Palette for a normal (non-Snow) overworld where the base sky and fog colors come from
     * vanilla: the sky dome gradient runs from the current fog color at the horizon to vanilla's
     * sky color overhead (so terrain fog and sky horizon always match), clouds are tinted with
     * vanilla's cloud color, and clouds/stars are still driven by the actual precipitation and
     * the real celestial motion. Clear weather gives a cloudless sky; any snowfall/rainfall
     * brings the realistic cloud deck; clear nights show the full Milky Way.
     */
    public static SkyColors computeCustom(RGB zenith, RGB horizon, RGB cloudTint,
                                          float harshness, float snowfall,
                                          long dayTime, float partialTick) {
        float h = clampHarshness(harshness);
        float snow = clamp01(snowfall);
        float daylight = CelestialSky.daylight(dayTime, partialTick);
        double[] sun = CelestialSky.sunDirection(dayTime, partialTick);
        double[] moon = CelestialSky.moonDirection(dayTime, partialTick);
        float cloudAttenuation = snow * (0.25f + 0.70f * h);
        float starVisibility = CelestialSky.starVisibility(dayTime, partialTick)
                * (1.0f - cloudAttenuation);
        return new SkyColors(safeColor(zenith), safeColor(horizon), safeColor(cloudTint),
                daylight, starVisibility, overcast(h, snow),
                (float) sun[0], (float) sun[1], (float) sun[2],
                (float) moon[0], (float) moon[1], (float) moon[2]);
    }

    private static RGB safeColor(RGB color) {
        if (color == null) {
            return new RGB(0.0f, 0.0f, 0.0f);
        }
        return new RGB(clamp01(color.r()), clamp01(color.g()), clamp01(color.b()));
    }

    /**
     * Overcast factor / cloud coverage scalar 0..1: 0 when no snow is falling (clear sky),
     * 0.82 in plain snow (thin stratus with gaps), rising to 1.0 in blizzard. Also fades the
     * sky base from clear blue to overcast gray during weather transitions.
     */
    public static float overcast(float harshness, float snowfall) {
        float h = clampHarshness(harshness);
        float snow = clamp01(snowfall);
        return snow * (0.82f + 0.18f * h);
    }

    /**
     * Sky gradient factor 0..1 for a view direction's vertical component: 0 at/below the
     * horizon (horizon color) rising smoothly to 1 at the zenith.
     */
    public static float skyGradient(float directionY) {
        float y = clamp01(directionY);
        return y * y * (3.0f - 2.0f * y);
    }

    /** Sky color for a view direction: horizon at the horizon, zenith overhead. */
    public static RGB skyColor(SkyColors colors, float directionY) {
        return colors.horizon().lerp(colors.zenith(), skyGradient(directionY));
    }

    private static float clampHarshness(float harshness) {
        if (!Float.isFinite(harshness)) {
            return 0.0f;
        }
        return Math.max(0.0f, Math.min(1.0f, harshness));
    }

    private static float clamp01(float value) {
        if (!Float.isFinite(value)) {
            return 0.0f;
        }
        return Math.max(0.0f, Math.min(1.0f, value));
    }

    private AtmosphereSky() {
    }
}
