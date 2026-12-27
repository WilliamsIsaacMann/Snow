package com.snow.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WeatherFogTest {
    private static final float MEDIUM = 1.0f / 3.0f;
    private static final float HEAVY = 2.0f / 3.0f;

    @Test
    void plainSnowStaysAtVanillaVisibility() {
        WeatherFog.Range range = WeatherFog.range(0.0f);
        assertEquals(768.0f, range.nearBlocks(), 0.01f);
        assertEquals(1024.0f, range.farBlocks(), 0.01f);
        assertEquals(1.0f, WeatherFog.whiteness(0.0f), 0.001f);
    }

    @Test
    void tiersFollowRealWorldSightDistances() {
        WeatherFog.Range medium = WeatherFog.range(MEDIUM);
        assertEquals(64.0f, medium.nearBlocks(), 0.01f);
        assertEquals(220.0f, medium.farBlocks(), 0.01f);

        WeatherFog.Range heavy = WeatherFog.range(HEAVY);
        assertEquals(16.0f, heavy.nearBlocks(), 0.01f);
        assertEquals(88.0f, heavy.farBlocks(), 0.01f);

        WeatherFog.Range blizzard = WeatherFog.range(1.0f);
        assertEquals(2.0f, blizzard.nearBlocks(), 0.01f);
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
        assertTrue(blizzard.nearBlocks() <= 4.0f, "blizzard haze begins almost immediately");
        assertTrue(blizzard.farBlocks() > blizzard.nearBlocks());
    }

    @Test
    void fogIsPureWhiteInEveryWeatherAndTime() {
        float[] tiers = {0.0f, MEDIUM, HEAVY, 1.0f, 0.17f, 0.5f, 0.83f};
        for (float h : tiers) {
            assertEquals(1.0f, WeatherFog.whiteness(h), 0.0001f,
                    "fog color must be pure white for harshness " + h);
        }
    }

    @Test
    void harsherWeatherAlwaysBringsFogCloser() {
        float[] tiers = {0.0f, MEDIUM, HEAVY, 1.0f};
        WeatherFog.Range previous = null;
        for (float h : tiers) {
            WeatherFog.Range current = WeatherFog.range(h);
            assertTrue(current.farBlocks() > current.nearBlocks());
            if (previous != null) {
                assertTrue(current.nearBlocks() < previous.nearBlocks(), "near must shrink");
                assertTrue(current.farBlocks() < previous.farBlocks(), "far must shrink");
            }
            previous = current;
        }
    }

    @Test
    void transitionsInterpolateSmoothlyBetweenTierKeyframes() {
        // Halfway between medium and heavy (h = 0.5): near (64+16)/2 = 40, far (220+88)/2 = 154.
        WeatherFog.Range mid = WeatherFog.range(0.5f);
        assertEquals(40.0f, mid.nearBlocks(), 0.01f);
        assertEquals(154.0f, mid.farBlocks(), 0.01f);
        assertEquals(1.0f, WeatherFog.whiteness(0.5f), 0.001f);

        // Halfway between snow and medium (h = 1/6): near (768+64)/2 = 416, far (1024+220)/2 = 622.
        WeatherFog.Range low = WeatherFog.range(1.0f / 6.0f);
        assertEquals(416.0f, low.nearBlocks(), 0.01f);
        assertEquals(622.0f, low.farBlocks(), 0.01f);
    }

    @Test
    void snowflakesStayOpaqueThenFadeOutIntoTheFog() {
        // Blizzard fog 2..24 (span 22): fade starts at 25% (7.5) and ends at 80% (19.6).
        assertEquals(7.5f, WeatherFog.snowflakeFadeStartBlocks(1.0f), 0.01f);
        assertEquals(19.6f, WeatherFog.snowflakeFadeEndBlocks(1.0f), 0.01f);
        assertEquals(1.0f, WeatherFog.snowflakeVisibility(0.0f, 1.0f), 0.0001f);
        assertEquals(1.0f, WeatherFog.snowflakeVisibility(2.0f, 1.0f), 0.0001f);
        assertEquals(1.0f, WeatherFog.snowflakeVisibility(7.5f, 1.0f), 0.0001f,
                "flakes must stay fully opaque pure white through the near/mid fog span");
        // Midpoint of 7.5..19.6 is 13.55: smoothstep(0.5) = 0.5 -> visibility 0.5.
        assertEquals(0.5f, WeatherFog.snowflakeVisibility(13.55f, 1.0f), 0.0001f);
        assertEquals(0.0f, WeatherFog.snowflakeVisibility(19.6f, 1.0f), 0.0001f);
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

        // Plain snow flakes stay opaque through 832 (25% of 768..1024) and fade by 972.8.
        assertEquals(1.0f, WeatherFog.snowflakeVisibility(700.0f, 0.0f), 0.0001f);
        assertEquals(1.0f, WeatherFog.snowflakeVisibility(832.0f, 0.0f), 0.0001f);
        assertEquals(0.0f, WeatherFog.snowflakeVisibility(1000.0f, 0.0f), 0.0001f);
        // Medium/heavy flakes stay strong then fade before their respective fog ends too.
        assertTrue(WeatherFog.snowflakeFadeStartBlocks(MEDIUM)
                < WeatherFog.snowflakeFadeEndBlocks(MEDIUM));
        assertTrue(WeatherFog.snowflakeFadeEndBlocks(MEDIUM) < WeatherFog.range(MEDIUM).farBlocks());
        assertTrue(WeatherFog.snowflakeFadeStartBlocks(HEAVY)
                < WeatherFog.snowflakeFadeEndBlocks(HEAVY));
        assertTrue(WeatherFog.snowflakeFadeEndBlocks(HEAVY) < WeatherFog.range(HEAVY).farBlocks());
    }

    @Test
    void invalidValuesAreClampedToSafeRange() {
        assertEquals(WeatherFog.range(0.0f).farBlocks(),
                WeatherFog.range(-5.0f).farBlocks(), 0.001f);
        assertEquals(WeatherFog.range(1.0f).farBlocks(),
                WeatherFog.range(5.0f).farBlocks(), 0.001f);
        WeatherFog.Range nan = WeatherFog.range(Float.NaN);
        assertTrue(nan.farBlocks() > nan.nearBlocks());
        assertTrue(Float.isFinite(nan.farBlocks()));
        assertEquals(1.0f, WeatherFog.whiteness(Float.NaN), 0.001f);
        assertEquals(0.0f, WeatherFog.snowflakeVisibility(Float.NaN, 1.0f), 0.0001f);
        assertEquals(0.0f, WeatherFog.snowflakeVisibility(Float.POSITIVE_INFINITY, 1.0f), 0.0001f);
        assertEquals(WeatherFog.snowflakeFadeEndBlocks(1.0f),
                WeatherFog.snowflakeFadeEndBlocks(5.0f), 0.001f);
        assertEquals(WeatherFog.snowflakeFadeStartBlocks(1.0f),
                WeatherFog.snowflakeFadeStartBlocks(5.0f), 0.001f);
    }
}
