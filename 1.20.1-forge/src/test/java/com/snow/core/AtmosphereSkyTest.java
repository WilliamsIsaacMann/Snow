package com.snow.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AtmosphereSkyTest {
    private static final float MEDIUM = 1.0f / 3.0f;
    private static final float HEAVY = 2.0f / 3.0f;

    private static float luminance(AtmosphereSky.RGB rgb) {
        return rgb.r() * 0.2126f + rgb.g() * 0.7152f + rgb.b() * 0.0722f;
    }

    private static void assertNeutral(AtmosphereSky.RGB rgb, float tolerance, String message) {
        float min = Math.min(rgb.r(), Math.min(rgb.g(), rgb.b()));
        float max = Math.max(rgb.r(), Math.max(rgb.g(), rgb.b()));
        assertTrue(max - min <= tolerance, message + " (max-min=" + (max - min) + ")");
    }

    @Test
    void clearDayIsBlueCloudlessWithBrightSun() {
        AtmosphereSky.SkyColors day = AtmosphereSky.compute(0.0f, 0.0f, 6000L, 0.0f);
        assertEquals(0.0f, day.overcast(), 0.0001f);
        assertEquals(1.0f, day.daylight(), 0.001f);
        assertEquals(0.0f, day.starVisibility(), 0.001f);
        assertTrue(day.zenith().b() > day.zenith().r() + 0.35f,
                "clear daytime zenith must be strongly blue");
        assertTrue(luminance(day.horizon()) > luminance(day.zenith()),
                "horizon haze must be paler than the zenith");
        assertTrue(day.sunY() > 0.70f, "noon sun is high in the sky");
        assertTrue(day.cloudTint().r() > 0.95f, "day clouds are white when present");
    }

    @Test
    void clearNightIsDarkWithFullStarsAndNoClouds() {
        AtmosphereSky.SkyColors night = AtmosphereSky.compute(0.0f, 0.0f, 18000L, 0.0f);
        assertEquals(0.0f, night.overcast(), 0.0001f);
        assertEquals(0.0f, night.daylight(), 0.001f);
        assertTrue(night.starVisibility() > 0.95f, "clear night shows the full Milky Way");
        assertTrue(luminance(night.zenith()) < 0.03f, "night zenith is very dark");
        assertTrue(night.sunY() < -0.5f, "sun is below the horizon at midnight");
        assertTrue(night.horizon().b() > night.horizon().r(),
                "clear night horizon keeps a faint cool blue");
    }

    @Test
    void snowingDayIsOvercastWithNeutralNearWhiteFogMatchingTheHorizon() {
        AtmosphereSky.SkyColors snow = AtmosphereSky.compute(0.0f, 1.0f, 6000L, 0.0f);
        assertEquals(0.82f, snow.overcast(), 0.001f);
        assertNeutral(snow.zenith(), 0.16f, "snow overcast zenith should be gray, not saturated blue");
        assertNeutral(snow.horizon(), 0.08f, "snow fog color must be neutral near-white");
        assertTrue(snow.horizon().r() > 0.85f && snow.horizon().g() > 0.88f
                && snow.horizon().b() > 0.90f, "day snow fog stays near pure white");
        assertTrue(luminance(snow.horizon()) > luminance(snow.zenith()) + 0.15f,
                "horizon fog is paler than the overcast cloud base above");

        AtmosphereSky.SkyColors blizzard = AtmosphereSky.compute(1.0f, 1.0f, 6000L, 0.0f);
        assertEquals(1.0f, blizzard.overcast(), 0.001f);
        assertTrue(luminance(blizzard.zenith()) < luminance(snow.zenith()),
                "harsher snow has a darker overcast sky");
        assertTrue(luminance(blizzard.horizon()) >= luminance(snow.horizon()),
                "blizzard keeps the brightest near-white fog");
        assertNeutral(blizzard.horizon(), 0.04f, "blizzard fog is essentially pure white by day");
    }

    @Test
    void harsherSnowDiminishesStarsAndCloudsThicken() {
        float previousStars = Float.MAX_VALUE;
        float previousZenith = Float.MAX_VALUE;
        float[] tiers = {0.0f, MEDIUM, HEAVY, 1.0f};
        for (float h : tiers) {
            AtmosphereSky.SkyColors colors = AtmosphereSky.compute(h, 1.0f, 18000L, 0.0f);
            assertTrue(colors.starVisibility() <= previousStars + 0.0001f);
            assertTrue(luminance(colors.zenith()) <= previousZenith + 0.0001f);
            previousStars = colors.starVisibility();
            previousZenith = luminance(colors.zenith());
            assertEquals(0.82f + 0.18f * h, colors.overcast(), 0.001f);
        }
        AtmosphereSky.SkyColors lightNight = AtmosphereSky.compute(0.0f, 1.0f, 18000L, 0.0f);
        AtmosphereSky.SkyColors blizzardNight = AtmosphereSky.compute(1.0f, 1.0f, 18000L, 0.0f);
        assertTrue(lightNight.starVisibility() > 0.5f,
                "thin plain-snow stratus lets the Milky Way show through its breaks");
        assertTrue(blizzardNight.starVisibility() < 0.1f,
                "thick blizzard nimbostratus hides the stars");
    }

    @Test
    void nightSnowFogIsNeutralDimAndNeverBrightWhite() {
        AtmosphereSky.SkyColors night = AtmosphereSky.compute(1.0f, 1.0f, 18000L, 0.0f);
        assertEquals(0.0f, night.daylight(), 0.001f);
        assertNeutral(night.horizon(), 0.08f, "night snow fog stays neutral gray");
        float lum = luminance(night.horizon());
        assertTrue(lum > 0.12f && lum < 0.35f,
                "night snow fog is dim gray, not a glowing white wall");
        assertTrue(luminance(night.zenith()) < lum, "night overcast zenith is darker than fog");
        assertTrue(luminance(night.cloudTint()) < 0.2f, "night clouds are dark");
    }

    @Test
    void snowfallTransitionBlendsFromClearSkyToOvercastAndFog() {
        AtmosphereSky.SkyColors clear = AtmosphereSky.compute(0.0f, 0.0f, 6000L, 0.0f);
        AtmosphereSky.SkyColors half = AtmosphereSky.compute(0.0f, 0.5f, 6000L, 0.0f);
        AtmosphereSky.SkyColors snow = AtmosphereSky.compute(0.0f, 1.0f, 6000L, 0.0f);
        assertEquals(0.0f, clear.overcast(), 0.0001f);
        assertEquals(0.41f, half.overcast(), 0.001f);
        assertEquals(0.82f, snow.overcast(), 0.001f);
        assertTrue(snow.zenith().b() < clear.zenith().b() - 0.05f
                && half.zenith().b() < clear.zenith().b(), "blue sky fades into overcast gray");
        assertTrue(snow.zenith().r() > clear.zenith().r() + 0.3f,
                "overcast raises the red channel toward neutral gray/white");
        assertTrue(luminance(half.horizon()) > luminance(clear.horizon()),
                "horizon fog brightens toward snowy haze");
        assertTrue(half.starVisibility() < 0.01f);
    }

    @Test
    void customPaletteKeepsVanillaHorizonAndClearNightStars() {
        AtmosphereSky.RGB zenith = new AtmosphereSky.RGB(0.20f, 0.40f, 0.75f);
        AtmosphereSky.RGB horizon = new AtmosphereSky.RGB(0.55f, 0.70f, 0.90f);
        AtmosphereSky.RGB cloud = new AtmosphereSky.RGB(1.0f, 1.0f, 1.0f);
        AtmosphereSky.SkyColors clearDay = AtmosphereSky.computeCustom(zenith, horizon, cloud,
                0.0f, 0.0f, 6000L, 0.0f);
        assertEquals(horizon, clearDay.horizon());
        assertEquals(zenith, clearDay.zenith());
        assertEquals(0.0f, clearDay.overcast(), 0.0001f);
        assertEquals(0.0f, clearDay.starVisibility(), 0.0001f);
        assertEquals(1.0f, clearDay.daylight(), 0.001f);

        AtmosphereSky.SkyColors clearNight = AtmosphereSky.computeCustom(
                new AtmosphereSky.RGB(0.0f, 0.0f, 0.02f), new AtmosphereSky.RGB(0.01f, 0.01f, 0.03f),
                cloud, 0.0f, 0.0f, 18000L, 0.0f);
        assertTrue(clearNight.starVisibility() > 0.95f, "clear night shows the full Milky Way");
        assertEquals(0.0f, clearNight.overcast(), 0.0001f);

        AtmosphereSky.SkyColors rain = AtmosphereSky.computeCustom(zenith, horizon,
                new AtmosphereSky.RGB(0.6f, 0.6f, 0.6f), 0.0f, 1.0f, 18000L, 0.0f);
        assertTrue(rain.overcast() > 0.8f, "rainfall brings a cloud deck");
        assertTrue(rain.starVisibility() > 0.85f && rain.starVisibility() < 0.95f,
                "thin plain-snow clouds keep the stars bright in their breaks (deck alpha occludes)");
    }

    @Test
    void cloudDeckFadesWidelyIntoTheHorizonWithoutAHardBand() {
        assertEquals(1.0f, AtmosphereSky.cloudHorizonFade(0.0f), 0.0001f,
                "clouds are fully dissolved into the horizon at 0 degrees elevation");
        assertEquals(1.0f, AtmosphereSky.cloudHorizonFade(-0.5f), 0.0001f);
        assertEquals(0.0f, AtmosphereSky.cloudHorizonFade(
                AtmosphereSky.CLOUD_HAZE_END_ELEVATION), 0.0001f,
                "clouds reach full strength at the haze end elevation (~24 degrees)");
        assertEquals(0.0f, AtmosphereSky.cloudHorizonFade(1.4f), 0.0001f);
        // Wide, smooth fade: half strength near the middle of a ~24 degree band, never a step.
        float mid = (AtmosphereSky.CLOUD_HAZE_START_ELEVATION
                + AtmosphereSky.CLOUD_HAZE_END_ELEVATION) * 0.5f;
        assertEquals(0.5f, AtmosphereSky.cloudHorizonFade(mid), 0.001f);
        float previous = 1.0f;
        for (int i = 1; i <= 40; i++) {
            float elevation = -0.02f + 0.62f * (float) i / 40.0f;
            float fade = AtmosphereSky.cloudHorizonFade(elevation);
            assertTrue(fade <= previous + 0.0001f, "horizon fade must decrease monotonically");
            previous = fade;
            // Adjacent 1.5 degree steps change the fade gradually (no band edge).
            float neighbour = AtmosphereSky.cloudHorizonFade(elevation + 0.026f);
            assertTrue(previous - neighbour < 0.10f, "fade step per 1.5 degrees stays gradual");
        }
        assertEquals(1.0f, AtmosphereSky.cloudHorizonFade(Float.NaN), 0.0001f);
    }

    @Test
    void snowFogStaysCloseToCloudDeckBrightnessSoNoBrightHorizonBandForms() {
        float[] tiers = {0.0f, MEDIUM, HEAVY, 1.0f};
        for (long time : new long[]{6000L, 18000L}) {
            for (float h : tiers) {
                AtmosphereSky.SkyColors colors = AtmosphereSky.compute(h, 1.0f, time, 0.0f);
                // Sheet reflectances: light stratus ~0.88, heavy/blizzard nimbostratus ~0.70.
                float reflectance = 0.88f - 0.18f * h;
                float cloudDeckLum = luminance(colors.cloudTint()) * reflectance;
                float fogLum = luminance(colors.horizon());
                assertTrue(fogLum <= cloudDeckLum * 1.6f + 0.01f,
                        "fog/horizon luminance must stay close to the cloud deck at h=" + h
                                + " time=" + time + " (fog=" + fogLum
                                + " cloudDeck=" + cloudDeckLum + ")");
            }
        }
    }

    @Test
    void starsAreExtinguishedSmoothlyTowardTheHorizonSoNoBrightStarBandForms() {
        assertEquals(0.0f, AtmosphereSky.starHorizonExtinction(0.0f), 0.0001f,
                "no stars at the horizon");
        assertEquals(0.0f, AtmosphereSky.starHorizonExtinction(-0.4f), 0.0001f,
                "no stars below the horizon");
        assertEquals(0.0f, AtmosphereSky.starHorizonExtinction(
                AtmosphereSky.STAR_EXTINCTION_START_Y), 0.0001f);
        assertEquals(1.0f, AtmosphereSky.starHorizonExtinction(
                AtmosphereSky.STAR_EXTINCTION_FULL_Y), 0.0001f);
        assertEquals(1.0f, AtmosphereSky.starHorizonExtinction(1.0f), 0.0001f);
        float previous = 0.0f;
        for (int i = 0; i <= 30; i++) {
            float y = i / 30.0f;
            float extinction = AtmosphereSky.starHorizonExtinction(y);
            assertTrue(extinction >= previous, "extinction must rise monotonically with elevation");
            assertTrue(extinction >= 0.0f && extinction <= 1.0f);
            assertTrue(extinction - previous <= 0.18f,
                    "extinction changes gradually (no hard star cutoff line)");
            previous = extinction;
        }
        // 2 degrees above the horizon: almost fully extinguished (no bright horizon band).
        float horizon = AtmosphereSky.starHorizonExtinction((float) Math.sin(Math.toRadians(2.0)));
        assertTrue(horizon < 0.05f, "stars 2 degrees above the horizon are nearly invisible");
        // ~10 degrees: fading but still visible; 45 degrees: full strength.
        float low = AtmosphereSky.starHorizonExtinction((float) Math.sin(Math.toRadians(10.0)));
        assertTrue(low > 0.30f && low < 0.80f, "stars near the horizon fade smoothly");
        float overhead = AtmosphereSky.starHorizonExtinction((float) Math.sin(Math.toRadians(45.0)));
        assertTrue(overhead > 0.95f, "stars above 17.5 degrees elevation shine at full strength");
        assertEquals(0.0f, AtmosphereSky.starHorizonExtinction(Float.NaN), 0.0001f);
    }

    @Test
    void clearWeatherKeepsCloudsWithSameClumpsGrowingInsteadOfVanishing() {
        // Clear weather: sparse fair-weather sheet only, no stratus, no medium deck.
        AtmosphereSky.CloudSheetWeights clear = AtmosphereSky.cloudSheetWeights(1.0f, 0.0f);
        assertEquals(1.0f, clear.clearWeight(), 0.0001f);
        assertEquals(0.0f, clear.stratusWeight(), 0.0001f);
        assertEquals(0.0f, clear.mediumWeight(), 0.0001f);
        // Plain snow: the full stratus sheet, no fair-weather sheet.
        AtmosphereSky.CloudSheetWeights snow = AtmosphereSky.cloudSheetWeights(0.0f, 0.0f);
        assertEquals(0.0f, snow.clearWeight(), 0.0001f);
        assertEquals(1.0f, snow.stratusWeight(), 0.0001f);
        assertEquals(0.0f, snow.mediumWeight(), 0.0001f);
        // Medium snow tier: fully altostratus.
        AtmosphereSky.CloudSheetWeights medium = AtmosphereSky.cloudSheetWeights(0.0f, MEDIUM);
        assertEquals(0.0f, medium.clearWeight(), 0.0001f);
        assertEquals(0.0f, medium.stratusWeight(), 0.0001f);
        assertEquals(1.0f, medium.mediumWeight(), 0.0001f);
        // Clear <-> snow transition keeps the same cloud field: clear+stratus always sum to 1
        // so a cloud sheet is never absent (clumps grow/shrink, they never pop out).
        float previousClear = -1.0f;
        for (int i = 0; i <= 20; i++) {
            float fair = i / 20.0f;
            AtmosphereSky.CloudSheetWeights w = AtmosphereSky.cloudSheetWeights(fair, 0.0f);
            assertEquals(1.0f, w.clearWeight() + w.stratusWeight(), 0.0001f,
                    "the light cloud tier must always keep a full sheet weight");
            assertTrue(w.clearWeight() >= previousClear - 0.0001f,
                    "clear-sheet weight grows monotonically from clear to snow");
            previousClear = w.clearWeight();
        }
        // Across every harshness/fair-weather combination the three weights are non-negative
        // and sum to exactly 1: clouds are always present in some form.
        for (int fi = 0; fi <= 10; fi++) {
            for (int hi = 0; hi <= 30; hi++) {
                AtmosphereSky.CloudSheetWeights w = AtmosphereSky.cloudSheetWeights(
                        fi / 10.0f, hi / 30.0f);
                assertTrue(w.clearWeight() >= 0.0f && w.stratusWeight() >= 0.0f
                        && w.mediumWeight() >= 0.0f);
                assertEquals(1.0f, w.clearWeight() + w.stratusWeight() + w.mediumWeight(),
                        0.001f, "cloud sheet weights must always sum to 1");
            }
        }
        AtmosphereSky.CloudSheetWeights nan = AtmosphereSky.cloudSheetWeights(Float.NaN, Float.NaN);
        assertEquals(1.0f, nan.clearWeight() + nan.stratusWeight() + nan.mediumWeight(), 0.0001f);
        assertTrue(Float.isFinite(nan.clearWeight()) && Float.isFinite(nan.mediumWeight()));
    }

    @Test
    void snowStarTransmissionKeepsMostStarsInPlainSnowAndHidesThemInBlizzards() {
        assertEquals(0.90f, AtmosphereSky.snowStarTransmission(0.0f), 0.001f);
        assertEquals(0.08f, AtmosphereSky.snowStarTransmission(1.0f), 0.001f);
        float previous = 2.0f;
        for (int i = 0; i <= 10; i++) {
            float value = AtmosphereSky.snowStarTransmission(i / 10.0f);
            assertTrue(value < previous, "higher weather harshness transmits less starlight");
            previous = value;
        }
        assertEquals(0.90f, AtmosphereSky.snowStarTransmission(Float.NaN), 0.001f);
    }

    @Test
    void skyGradientRunsFromHorizonToZenith() {
        AtmosphereSky.SkyColors colors = AtmosphereSky.compute(0.0f, 0.0f, 6000L, 0.0f);
        assertEquals(0.0f, AtmosphereSky.skyGradient(-1.0f), 0.0001f);
        assertEquals(0.0f, AtmosphereSky.skyGradient(0.0f), 0.0001f);
        assertEquals(0.5f, AtmosphereSky.skyGradient(0.5f), 0.0001f);
        assertEquals(1.0f, AtmosphereSky.skyGradient(1.0f), 0.0001f);
        AtmosphereSky.RGB horizon = AtmosphereSky.skyColor(colors, 0.0f);
        AtmosphereSky.RGB zenith = AtmosphereSky.skyColor(colors, 1.0f);
        assertEquals(colors.horizon().r(), horizon.r(), 1e-6);
        assertEquals(colors.zenith().r(), zenith.r(), 1e-6);
        assertTrue(luminance(AtmosphereSky.skyColor(colors, 0.5f))
                < luminance(horizon), "blue zenith sits above the pale horizon");
    }

    @Test
    void invalidWeatherInputsAreFiniteAndSafe() {
        AtmosphereSky.SkyColors nan = AtmosphereSky.compute(Float.NaN, Float.NaN, 6000L, 0.0f);
        assertTrue(Float.isFinite(nan.zenith().r()) && Float.isFinite(nan.horizon().b()));
        assertEquals(0.0f, nan.overcast(), 0.0001f);
        AtmosphereSky.SkyColors clamped = AtmosphereSky.compute(5.0f, 5.0f, 6000L, 0.0f);
        AtmosphereSky.SkyColors blizzard = AtmosphereSky.compute(1.0f, 1.0f, 6000L, 0.0f);
        assertEquals(blizzard.zenith().r(), clamped.zenith().r(), 1e-6);
        assertEquals(blizzard.horizon().r(), clamped.horizon().r(), 1e-6);
    }
}
