package com.snow.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WeatherFogTest {
    private static final float MEDIUM = 1.0f / 3.0f;
    private static final float HEAVY = 2.0f / 3.0f;

    @Test
    void plainSnowUsesKoschmiederOneKilometreVisibility() {
        WeatherFog.Range range = WeatherFog.range(0.0f);
        assertEquals(0.0f, range.nearBlocks(), 0.0001f);
        assertEquals(WeatherFog.VISIBILITY_LIGHT_SNOW_BLOCKS, range.farBlocks(), 0.01f);
        assertEquals(1024.0f, range.farBlocks(), 0.01f);
        assertEquals(WeatherFog.KOSCHMIEDER_CONSTANT / 1024.0f,
                WeatherFog.extinction(0.0f), 0.00001f);
        // At the meteorological visibility the Koschmieder contrast threshold leaves 2%
        // transmittance, i.e. 98% fog.
        assertEquals(0.98f, WeatherFog.fogAmount(1024.0f, 0.0f), 0.001f);
        assertTrue(WeatherFog.transmittance(100.0f, 0.0f) > 0.0f);
        assertTrue(WeatherFog.fogAmount(100.0f, 0.0f) > 0.0f);
        assertTrue(WeatherFog.fogAmount(100.0f, 0.0f) < WeatherFog.fogAmount(400.0f, 0.0f));
    }

    @Test
    void tiersFollowRealWorldSightDistances() {
        WeatherFog.Range medium = WeatherFog.range(MEDIUM);
        assertEquals(0.0f, medium.nearBlocks(), 0.0001f);
        assertEquals(220.0f, medium.farBlocks(), 0.01f);

        WeatherFog.Range heavy = WeatherFog.range(HEAVY);
        assertEquals(0.0f, heavy.nearBlocks(), 0.0001f);
        assertEquals(88.0f, heavy.farBlocks(), 0.01f);

        WeatherFog.Range blizzard = WeatherFog.range(1.0f);
        assertEquals(0.0f, blizzard.nearBlocks(), 0.0001f);
        assertEquals(WeatherFog.BLIZZARD_VISIBILITY_BLOCKS, blizzard.farBlocks(), 0.01f);
        assertEquals(24.0f, blizzard.farBlocks(), 0.01f);
    }

    @Test
    void blizzardIsVeryFoggyAndInsideRealBlizzardCriterion() {
        WeatherFog.Range blizzard = WeatherFog.range(1.0f);
        assertTrue(blizzard.farBlocks() <= WeatherFog.NWS_BLIZZARD_VISIBILITY_BLOCKS,
                "blizzard visibility must be inside the NWS below-1/4-mile (402 m) criterion");
        assertTrue(blizzard.farBlocks() <= 32.0f,
                "whiteout must be very foggy (24 m visibility), not just a distant edge haze");
        assertEquals(WeatherFog.BLIZZARD_VISIBILITY_BLOCKS, blizzard.farBlocks(), 0.01f);
        assertTrue(WeatherFog.extinction(1.0f) > WeatherFog.extinction(HEAVY));
        assertTrue(WeatherFog.extinction(HEAVY) > WeatherFog.extinction(MEDIUM));
        assertTrue(WeatherFog.extinction(MEDIUM) > WeatherFog.extinction(0.0f));
    }

    @Test
    void transmittanceAndFogAmountObeyBeerLambert() {
        for (float h : new float[]{0.0f, MEDIUM, HEAVY, 1.0f, 0.5f}) {
            float beta = WeatherFog.extinction(h);
            for (float d : new float[]{0.0f, 1.0f, 10.0f, 100.0f, 1024.0f}) {
                float expectedT = (float) Math.exp(-(double) beta * (double) d);
                assertEquals(expectedT, WeatherFog.transmittance(d, h), 0.0002f);
                assertEquals(1.0f - expectedT, WeatherFog.fogAmount(d, h), 0.0002f);
            }
        }
        assertEquals(1.0f, WeatherFog.transmittance(0.0f, 1.0f), 0.0001f);
        assertEquals(0.0f, WeatherFog.fogAmount(0.0f, 1.0f), 0.0001f);
        assertEquals(0.0f, WeatherFog.transmittance(Float.POSITIVE_INFINITY, 1.0f), 0.0001f);
        assertEquals(1.0f, WeatherFog.fogAmount(Float.POSITIVE_INFINITY, 1.0f), 0.0001f);
    }

    @Test
    void clearWeatherOpensVisibilityAndTerrainFogStartsAtTheCamera() {
        assertEquals(WeatherFog.CLEAR_VISIBILITY_BLOCKS,
                WeatherFog.effectiveVisibility(1.0f, 0.0f), 0.01f);
        // Optical depth is proportional to the amount of snow: extinction interpolates
        // linearly with snowfall, so visibility at half snow is the harmonic blend
        // 2 * V_clear * V_tier / (V_clear + V_tier) (about 1949 m), never the arithmetic mean.
        float harmonic = 2.0f * WeatherFog.CLEAR_VISIBILITY_BLOCKS * 1024.0f
                / (WeatherFog.CLEAR_VISIBILITY_BLOCKS + 1024.0f);
        assertEquals(harmonic, WeatherFog.effectiveVisibility(0.0f, 0.5f), 0.5f);
        assertEquals(1024.0f, WeatherFog.effectiveVisibility(0.0f, 1.0f), 0.01f);
        assertEquals(WeatherFog.KOSCHMIEDER_CONSTANT / WeatherFog.CLEAR_VISIBILITY_BLOCKS,
                WeatherFog.extinction(1.0f, 0.0f), 0.000001f);
        // Blizzard -> clear fades through dense fog instead of popping open at once: at 90%
        // snow visibility is still ~27 m and at half snow it is ~48 m (half the optical depth),
        // opening up gradually only as the snowfall actually fades out.
        float mostlySnowing = WeatherFog.effectiveVisibility(1.0f, 0.9f);
        assertTrue(mostlySnowing < 40.0f, "fog stays dense while snow is still falling ("
                + mostlySnowing + " m at 90% snow)");
        float halfSnow = WeatherFog.effectiveVisibility(1.0f, 0.5f);
        assertEquals(47.9f, halfSnow, 0.5f, "half snowfall means half extinction = double visibility");
        float mostlyClear = WeatherFog.effectiveVisibility(1.0f, 0.1f);
        assertTrue(mostlyClear > 200.0f && mostlyClear < 300.0f,
                "fog opens gradually as the snow fades out (" + mostlyClear + " m at 10% snow)");

        WeatherFog.Range blizzardTerrain = WeatherFog.terrainRange(1.0f, 1.0f);
        assertEquals(0.0f, blizzardTerrain.nearBlocks(), 0.0001f,
                "terrain fog must start at the camera, never as a detached far-edge band");
        assertEquals(24.0f * WeatherFog.TERRAIN_FAR_FRACTION,
                blizzardTerrain.farBlocks(), 0.01f);
        WeatherFog.Range clearTerrain = WeatherFog.terrainRange(0.0f, 0.0f);
        assertEquals(0.0f, clearTerrain.nearBlocks(), 0.0001f);
        assertEquals(WeatherFog.CLEAR_VISIBILITY_BLOCKS * WeatherFog.TERRAIN_FAR_FRACTION,
                clearTerrain.farBlocks(), 0.1f);
    }

    @Test
    void harsherWeatherAlwaysBringsFogCloser() {
        float[] tiers = {0.0f, MEDIUM, HEAVY, 1.0f};
        float previousVisibility = Float.MAX_VALUE;
        float previousFogAt10 = -1.0f;
        for (float h : tiers) {
            float visibility = WeatherFog.visibilityBlocks(h);
            assertTrue(visibility > 0.0f);
            assertTrue(visibility < previousVisibility, "visibility must shrink as weather worsens");
            float fogAt10 = WeatherFog.fogAmount(10.0f, h);
            assertTrue(fogAt10 > previousFogAt10, "fog at a fixed distance must increase");
            previousVisibility = visibility;
            previousFogAt10 = fogAt10;
        }
    }

    @Test
    void transitionsInterpolateSmoothlyBetweenTierKeyframes() {
        // Halfway between medium and heavy (h = 0.5): visibility (220+88)/2 = 154.
        assertEquals(154.0f, WeatherFog.visibilityBlocks(0.5f), 0.01f);
        assertEquals(154.0f, WeatherFog.range(0.5f).farBlocks(), 0.01f);
        // Halfway between snow and medium (h = 1/6): visibility (1024+220)/2 = 622.
        assertEquals(622.0f, WeatherFog.visibilityBlocks(1.0f / 6.0f), 0.01f);
    }

    @Test
    void snowflakesStayOpaqueThenFadeExponentiallyIntoTheFog() {
        // Blizzard visibility 24: fade starts at 25% (6.0) and ends at 80% (19.2).
        assertEquals(6.0f, WeatherFog.snowflakeFadeStartBlocks(1.0f), 0.01f);
        assertEquals(19.2f, WeatherFog.snowflakeFadeEndBlocks(1.0f), 0.01f);
        assertEquals(1.0f, WeatherFog.snowflakeVisibility(0.0f, 1.0f), 0.0001f);
        assertEquals(1.0f, WeatherFog.snowflakeVisibility(2.0f, 1.0f), 0.0001f);
        assertEquals(1.0f, WeatherFog.snowflakeVisibility(6.0f, 1.0f), 0.0001f,
                "flakes must stay fully opaque pure white through the near/mid fog span");
        // Midpoint of 6.0..19.2 = 12.6: normalized exponential transmittance.
        float tStart = WeatherFog.transmittance(6.0f, 1.0f);
        float tEnd = WeatherFog.transmittance(19.2f, 1.0f);
        float expectedMid = (WeatherFog.transmittance(12.6f, 1.0f) - tEnd) / (tStart - tEnd);
        assertEquals(expectedMid, WeatherFog.snowflakeVisibility(12.6f, 1.0f), 0.0001f);
        assertTrue(expectedMid > 0.15f && expectedMid < 0.35f,
                "exponential fade midpoint is weaker than a linear/smoothstep midpoint");
        assertEquals(0.0f, WeatherFog.snowflakeVisibility(19.2f, 1.0f), 0.0001f);
        assertEquals(0.0f, WeatherFog.snowflakeVisibility(40.0f, 1.0f), 0.0001f);
    }

    @Test
    void snowflakeVisibilityIsMonotonicAndCoversEverythingBeyondFadeEnd() {
        float previous = 1.0f;
        for (float d = 0.0f; d <= 20.0f; d += 0.25f) {
            float current = WeatherFog.snowflakeVisibility(d, 1.0f);
            assertTrue(current >= 0.0f && current <= 1.0f);
            assertTrue(current <= previous + 0.0001f, "visibility must never rise with distance");
            previous = current;
        }
        assertEquals(0.0f, WeatherFog.snowflakeVisibility(1000.0f, 1.0f), 0.0001f);

        // Plain snow visibility 1024: fade starts at 256 and ends at 819.2.
        assertEquals(256.0f, WeatherFog.snowflakeFadeStartBlocks(0.0f), 0.01f);
        assertEquals(819.2f, WeatherFog.snowflakeFadeEndBlocks(0.0f), 0.01f);
        assertEquals(1.0f, WeatherFog.snowflakeVisibility(200.0f, 0.0f), 0.0001f);
        assertEquals(1.0f, WeatherFog.snowflakeVisibility(256.0f, 0.0f), 0.0001f);
        float midFade = WeatherFog.snowflakeVisibility(600.0f, 0.0f);
        assertTrue(midFade > 0.0f && midFade < 1.0f);
        assertEquals(0.0f, WeatherFog.snowflakeVisibility(830.0f, 0.0f), 0.0001f);

        assertTrue(WeatherFog.snowflakeFadeStartBlocks(MEDIUM)
                < WeatherFog.snowflakeFadeEndBlocks(MEDIUM));
        assertTrue(WeatherFog.snowflakeFadeEndBlocks(MEDIUM) < WeatherFog.range(MEDIUM).farBlocks());
        assertTrue(WeatherFog.snowflakeFadeStartBlocks(HEAVY)
                < WeatherFog.snowflakeFadeEndBlocks(HEAVY));
        assertTrue(WeatherFog.snowflakeFadeEndBlocks(HEAVY) < WeatherFog.range(HEAVY).farBlocks());
    }

    @Test
    void precomputedSnowflakeFadeLutMatchesAnalyticCurve() {
        float[] tiers = {0.0f, MEDIUM, HEAVY, 1.0f};
        for (float harshness : tiers) {
            WeatherFog.SnowflakeFade fade = WeatherFog.snowflakeFade(harshness);
            float end = WeatherFog.snowflakeFadeEndBlocks(harshness);
            float step = Math.max(0.05f, end / 600.0f);
            for (float d = 0.0f; d <= end + 5.0f; d += step) {
                float analytic = WeatherFog.snowflakeVisibility(d, harshness);
                float table = fade.visibility(d);
                assertEquals(analytic, table, 0.005f,
                        "LUT lookup must match the analytic snowflake fade curve at d=" + d);
                assertTrue(table >= 0.0f && table <= 1.0f);
            }
            assertEquals(1.0f, fade.visibility(0.0f), 0.0001f);
            assertEquals(0.0f, fade.visibility(end), 0.0001f);
            assertEquals(0.0f, fade.visibility(Float.NaN), 0.0001f);
            assertEquals(0.0f, fade.visibility(end * 2.0f), 0.0001f);
        }
        assertEquals(WeatherFog.snowflakeFadeEndBlocks(1.0f),
                WeatherFog.snowflakeFadeEndBlocks(5.0f), 0.001f);
    }

    @Test
    void invalidValuesAreClampedToSafeRange() {
        assertEquals(WeatherFog.range(0.0f).farBlocks(),
                WeatherFog.range(-5.0f).farBlocks(), 0.001f);
        assertEquals(WeatherFog.range(1.0f).farBlocks(),
                WeatherFog.range(5.0f).farBlocks(), 0.001f);
        WeatherFog.Range nan = WeatherFog.range(Float.NaN);
        assertEquals(0.0f, nan.nearBlocks(), 0.0001f);
        assertTrue(nan.farBlocks() > nan.nearBlocks());
        assertTrue(Float.isFinite(nan.farBlocks()));
        assertTrue(Float.isFinite(WeatherFog.effectiveVisibility(Float.NaN, Float.NaN)));
        assertEquals(0.0f, WeatherFog.fogAmount(Float.NaN, 1.0f), 0.0001f);
        assertEquals(0.0f, WeatherFog.snowflakeVisibility(Float.NaN, 1.0f), 0.0001f);
        assertEquals(0.0f, WeatherFog.snowflakeVisibility(Float.POSITIVE_INFINITY, 1.0f), 0.0001f);
        assertEquals(WeatherFog.snowflakeFadeEndBlocks(1.0f),
                WeatherFog.snowflakeFadeEndBlocks(5.0f), 0.001f);
        assertEquals(WeatherFog.snowflakeFadeStartBlocks(1.0f),
                WeatherFog.snowflakeFadeStartBlocks(5.0f), 0.001f);
    }
}
