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
        assertEquals(96.0f, medium.nearBlocks(), 0.01f);
        assertEquals(320.0f, medium.farBlocks(), 0.01f);

        WeatherFog.Range heavy = WeatherFog.range(HEAVY);
        assertEquals(32.0f, heavy.nearBlocks(), 0.01f);
        assertEquals(160.0f, heavy.farBlocks(), 0.01f);

        WeatherFog.Range blizzard = WeatherFog.range(1.0f);
        assertEquals(4.0f, blizzard.nearBlocks(), 0.01f);
        assertEquals(48.0f, blizzard.farBlocks(), 0.01f);
    }

    @Test
    void blizzardIsVeryFoggyAndInsideRealBlizzardCriterion() {
        WeatherFog.Range blizzard = WeatherFog.range(1.0f);
        assertTrue(blizzard.farBlocks() <= WeatherFog.NWS_BLIZZARD_VISIBILITY_BLOCKS,
                "blizzard visibility must be inside the NWS below-1/4-mile (402 m) criterion");
        assertTrue(blizzard.farBlocks() <= 64.0f,
                "whiteout must be very foggy (48 m visibility), not just a distant edge haze");
        assertEquals(WeatherFog.BLIZZARD_VISIBILITY_BLOCKS, blizzard.farBlocks(), 0.01f);
        assertTrue(blizzard.nearBlocks() <= 8.0f, "blizzard haze begins almost immediately");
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
        // Halfway between medium and heavy (h = 0.5): near (96+32)/2 = 64, far (320+160)/2 = 240.
        WeatherFog.Range mid = WeatherFog.range(0.5f);
        assertEquals(64.0f, mid.nearBlocks(), 0.01f);
        assertEquals(240.0f, mid.farBlocks(), 0.01f);
        assertEquals(1.0f, WeatherFog.whiteness(0.5f), 0.001f);

        // Halfway between snow and medium (h = 1/6): near (768+96)/2 = 432, far (1024+320)/2 = 672.
        WeatherFog.Range low = WeatherFog.range(1.0f / 6.0f);
        assertEquals(432.0f, low.nearBlocks(), 0.01f);
        assertEquals(672.0f, low.farBlocks(), 0.01f);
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
    }
}
