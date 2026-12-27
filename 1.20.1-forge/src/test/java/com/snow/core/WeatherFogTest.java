package com.snow.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WeatherFogTest {
    @Test
    void snowHasLightHazeAt32Chunks() {
        WeatherFog.Range range = WeatherFog.range(0.0f, 512.0f);
        assertEquals(256.0f, range.nearBlocks(), 0.01f);
        assertEquals(486.4f, range.farBlocks(), 0.01f);
    }

    @Test
    void blizzardScalesToRealWhiteoutAt32Chunks() {
        WeatherFog.Range range = WeatherFog.range(1.0f, 512.0f);
        assertEquals(20.48f, range.nearBlocks(), 0.01f);
        assertEquals(194.56f, range.farBlocks(), 0.01f);
        // NWS blizzard threshold: visibility below 1/4 mile (~402 blocks/meters).
        assertTrue(range.farBlocks() < 402.0f, "blizzard visibility must be inside the NWS blizzard bound");
        assertTrue(range.farBlocks() >= 100.0f, "blizzard visibility should stay realistic, not near-zero-room");
    }

    @Test
    void harsherWeatherAlwaysBringsFogCloser() {
        float[] tiers = {0.0f, 1.0f / 3.0f, 2.0f / 3.0f, 1.0f};
        WeatherFog.Range previous = null;
        for (float h : tiers) {
            WeatherFog.Range current = WeatherFog.range(h, 512.0f);
            assertTrue(current.farBlocks() > current.nearBlocks());
            if (previous != null) {
                assertTrue(current.nearBlocks() < previous.nearBlocks(), "near must shrink");
                assertTrue(current.farBlocks() < previous.farBlocks(), "far must shrink");
            }
            previous = current;
        }
    }

    @Test
    void transitionMidpointInterpolatesBetweenTiers() {
        WeatherFog.Range snow = WeatherFog.range(0.0f, 512.0f);
        WeatherFog.Range mid = WeatherFog.range(0.5f, 512.0f);
        WeatherFog.Range blizzard = WeatherFog.range(1.0f, 512.0f);
        assertTrue(mid.nearBlocks() < snow.nearBlocks() && mid.nearBlocks() > blizzard.nearBlocks());
        assertTrue(mid.farBlocks() < snow.farBlocks() && mid.farBlocks() > blizzard.farBlocks());
    }

    @Test
    void smallerRenderDistanceKeepsFogInsideView() {
        WeatherFog.Range range = WeatherFog.range(1.0f, 192.0f);
        assertEquals(7.68f, range.nearBlocks(), 0.01f);
        assertEquals(72.96f, range.farBlocks(), 0.01f);
        assertTrue(range.farBlocks() < 192.0f);
    }

    @Test
    void invalidValuesAreClampedToSafeRange() {
        assertEquals(WeatherFog.range(0.0f, 512.0f).farBlocks(),
                WeatherFog.range(-5.0f, 512.0f).farBlocks(), 0.001f);
        assertEquals(WeatherFog.range(1.0f, 512.0f).farBlocks(),
                WeatherFog.range(5.0f, 512.0f).farBlocks(), 0.001f);
        WeatherFog.Range tiny = WeatherFog.range(1.0f, 0.0f);
        assertTrue(tiny.farBlocks() > tiny.nearBlocks());
        assertTrue(Float.isFinite(tiny.farBlocks()));
        WeatherFog.Range nan = WeatherFog.range(Float.NaN, Float.NaN);
        assertTrue(nan.farBlocks() > nan.nearBlocks());
    }
}
