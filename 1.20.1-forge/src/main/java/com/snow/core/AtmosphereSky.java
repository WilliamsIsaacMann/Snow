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
 *       weather) and a neutral near-white fog/horizon color whose brightness follows the cloud
 *       deck of the current weather tier, so no pale horizon band or "line in the sky" can
 *       form against the clouds above. Cloud textures are drawn on top in
 *       {@code SnowCloudRenderer} and dissolve softly into this horizon color over a wide
 *       elevation band ({@link #cloudHorizonFade(float)}).</li>
 *   <li><b>Snowing night:</b> dark neutral gray-blue overcast and dim gray fog (neutral
 *       R=G=B-ish hue, never brightly white at night) close to the night cloud brightness;
 *       the Milky Way is attenuated but still visible through the real gaps of the broken
 *       light-snow cloud deck.</li>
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

    private static final RGB SNOW_DAY_ZENITH_LIGHT = new RGB(0.68f, 0.70f, 0.72f);
    private static final RGB SNOW_DAY_ZENITH_HEAVY = new RGB(0.48f, 0.50f, 0.53f);
    // The horizon = fog color follows the brightness of the cloud deck for the current weather
    // tier (light snow clouds ~0.88 reflectance, heavy nimbostratus ~0.65). Keeping fog close
    // to the cloud deck removes the bright horizon band that read as a "line in the sky".
    private static final RGB SNOW_DAY_FOG_LIGHT = new RGB(0.87f, 0.89f, 0.92f);
    private static final RGB SNOW_DAY_FOG_HEAVY = new RGB(0.89f, 0.90f, 0.92f);

    // Night overcast: the fog/horizon is only slightly brighter than the dark night cloud
    // deck (~1.25x) so night haze stays dim and neutral with no glowing band at the horizon.
    private static final RGB SNOW_NIGHT_ZENITH_LIGHT = new RGB(0.075f, 0.090f, 0.115f);
    private static final RGB SNOW_NIGHT_ZENITH_HEAVY = new RGB(0.040f, 0.048f, 0.060f);
    private static final RGB SNOW_NIGHT_FOG_LIGHT = new RGB(0.16f, 0.18f, 0.22f);
    private static final RGB SNOW_NIGHT_FOG_HEAVY = new RGB(0.13f, 0.15f, 0.18f);

    private static final RGB CLOUD_DAY_TINT = new RGB(1.0f, 1.0f, 1.0f);
    private static final RGB CLOUD_NIGHT_TINT = new RGB(0.12f, 0.14f, 0.17f);
    private static final RGB CLOUD_TWILIGHT_TINT = new RGB(0.85f, 0.68f, 0.58f);

    /**
     * Elevation (radians) at and above which cloud layers are fully opaque; below it their
     * alpha fades smoothly out toward the horizon ({@link #cloudHorizonFade(float)}), so the
     * clouds dissolve into the horizon/fog color over a wide band instead of ending in a
     * bright fringe or a visible horizon-parallel line.
     */
    public static final float CLOUD_HAZE_START_ELEVATION = 0.0f;
    public static final float CLOUD_HAZE_END_ELEVATION = 0.42f;
    /**
     * Vertical direction (sin elevation) below which stars are fully extinguished by the
     * atmosphere/haze. Real stars vanish in the thick low air: the ray passes through many air
     * masses of haze and snowfall. Extinction ramps smoothly from 0 at/below this value to 1
     * at {@link #STAR_EXTINCTION_FULL_Y} (~17.5 degrees elevation), eliminating the bright
     * horizon-parallel star band that appeared under the fading night cloud deck.
     */
    public static final float STAR_EXTINCTION_START_Y = 0.02f;
    /** Vertical direction at and above which stars shine at full strength. */
    public static final float STAR_EXTINCTION_FULL_Y = 0.30f;
    /** Star transmission factor at plain snow (h=0) before any cloud-alpha occlusion. */
    private static final float SNOW_STAR_TRANSMISSION_LIGHT = 0.90f;
    /** Star transmission factor at blizzard (h=1) before any cloud-alpha occlusion. */
    private static final float SNOW_STAR_TRANSMISSION_BLIZZARD = 0.08f;

    /** Cloud harshness boundary of the lightest (broken stratocumulus) cloud tier. */
    public static final float CLOUD_TIER_MEDIUM = 1.0f / 3.0f;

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

        // Stars: fade with daylight and slightly with the weather tier; the real cloud deck
        // drawn afterwards provides the occlusion (large breaks in the broken light-snow
        // deck reveal the bright Milky Way; heavy nimbostratus and blizzard hide it).
        float cloudAttenuation = snow * (1.0f - snowStarTransmission(h));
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
        float cloudAttenuation = snow * (1.0f - snowStarTransmission(h));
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

    /**
     * Fraction by which cloud layers are faded toward invisibility at a view elevation
     * (radians): 1 at/below the horizon (clouds seamlessly merge into the horizon/fog color),
     * smoothly falling to 0 at {@link #CLOUD_HAZE_END_ELEVATION} (~24 degrees). Because the
     * fade is wide and smooth, the cloud deck has no horizon-parallel edge or bright band.
     * The cloud renderer uses the same factor twice: cloud alpha fades out near the horizon
     * while a white-coverage mask painted in the horizon/fog color fades in (aerial
     * perspective), so distant clouds dissolve into haze color instead of vanishing into a
     * cloud-free band.
     */
    public static float cloudHorizonFade(float elevation) {
        if (!Float.isFinite(elevation)) {
            return 1.0f;
        }
        float span = CLOUD_HAZE_END_ELEVATION - CLOUD_HAZE_START_ELEVATION;
        float t = clamp01((elevation - CLOUD_HAZE_START_ELEVATION) / span);
        float smooth = t * t * (3.0f - 2.0f * t);
        return 1.0f - smooth;
    }

    /**
     * Cloud-sheet blend weights of the lightest cloud tier (harshness 0 .. 1/3), where clear
     * weather and plain snow meet: {@code clearWeight} is the sparse fair-weather cloud sheet
     * used in clear weather (the dense cores of the same cloud field), {@code stratusWeight}
     * the fuller broken stratocumulus sheet used while snowing and {@code mediumWeight} the
     * crossfade into the altostratus tier as harshness rises. All three weights are in 0..1
     * and always sum to 1, so a cloud sheet is continuously present in the light tier - clear
     * weather thins the same cloud clumps instead of removing clouds, and clear&lt;-&gt;snow
     * transitions grow/shrink their fringes while the clump centers stay in place and drift.
     */
    public record CloudSheetWeights(float clearWeight, float stratusWeight, float mediumWeight) {
    }

    /** Cloud-sheet blend weights for a fair-weather factor (1 clear .. 0 snowing) and harshness. */
    public static CloudSheetWeights cloudSheetWeights(float fairWeather, float harshness) {
        float fair = clamp01(fairWeather);
        float h = clampHarshness(harshness);
        float t = clamp01(h / CLOUD_TIER_MEDIUM);
        float light = 1.0f - t;
        return new CloudSheetWeights(fair * light, (1.0f - fair) * light, t);
    }

    /**
     * Atmospheric extinction of starlight for a view direction's vertical component
     * ({@code sin(elevation)}): 0 at and below the horizon (stars are invisible in the haze and
     * below the ground plane) rising smoothly to 1 at {@link #STAR_EXTINCTION_FULL_Y} (~17.5
     * degrees). Applied to the star field's vertex brightness so the additive Milky Way never
     * forms a bright horizon band beneath the cloud deck.
     */
    public static float starHorizonExtinction(float directionY) {
        if (!Float.isFinite(directionY)) {
            return 0.0f;
        }
        float span = STAR_EXTINCTION_FULL_Y - STAR_EXTINCTION_START_Y;
        float t = clamp01((directionY - STAR_EXTINCTION_START_Y) / span);
        return t * t * (3.0f - 2.0f * t);
    }

    /**
     * Star-light transmission factor across the snow weather tiers (ignoring cloud-alpha
     * occlusion): {@link #SNOW_STAR_TRANSMISSION_LIGHT} (0.90) at plain snow falling linearly
     * to {@link #SNOW_STAR_TRANSMISSION_BLIZZARD} (0.08) at blizzard. The visible cloud deck
     * drawn afterwards provides the real occlusion, so light snow keeps 90% of the star field
     * in its gaps while blizzard hides it.
     */
    public static float snowStarTransmission(float harshness) {
        float h = clampHarshness(harshness);
        return SNOW_STAR_TRANSMISSION_LIGHT
                + (SNOW_STAR_TRANSMISSION_BLIZZARD - SNOW_STAR_TRANSMISSION_LIGHT) * h;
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
