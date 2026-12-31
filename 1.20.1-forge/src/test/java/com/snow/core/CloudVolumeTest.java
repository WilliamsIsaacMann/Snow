package com.snow.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure tests for the round-26 continuous 3D cloud volume math and the 3D/2D mode setting:
 * a sky-wide raymarched field where thin, light cloud stays short near the middle altitude
 * and heavy cloud cores grow thick with real height variation (base drops, top rises).
 */
public class CloudVolumeTest {
    @Test
    void defaultModeIsThreeD() {
        assertEquals(CloudRenderMode.THREE_D, CloudRenderMode.DEFAULT);
        assertEquals("3D", CloudRenderMode.DEFAULT.label());
        assertEquals(CloudRenderMode.TWO_D, CloudRenderMode.THREE_D.next());
        assertEquals(CloudRenderMode.THREE_D, CloudRenderMode.TWO_D.next());
        assertTrue(CloudVolume.isThreeD(CloudRenderMode.THREE_D));
        assertTrue(!CloudVolume.isThreeD(CloudRenderMode.TWO_D));
    }

    @Test
    void modeParsingFallsBackToThreeD() {
        assertEquals(CloudRenderMode.THREE_D, CloudRenderMode.parse(null));
        assertEquals(CloudRenderMode.THREE_D, CloudRenderMode.parse(""));
        assertEquals(CloudRenderMode.THREE_D, CloudRenderMode.parse("bogus"));
        assertEquals(CloudRenderMode.THREE_D, CloudRenderMode.parse("3d"));
        assertEquals(CloudRenderMode.TWO_D, CloudRenderMode.parse(" 2D "));
        assertEquals(CloudRenderMode.TWO_D, CloudRenderMode.parse("two_d"));
    }

    @Test
    void continuousVolumeSpansOneSkyWideAltitudeField() {
        assertEquals(18, CloudVolume.VOLUME_STEPS);
        assertTrue(CloudVolume.VOLUME_STEPS <= 20,
                "raymarch step count stays performance-bounded");
        assertEquals(158.0f, CloudVolume.DECK_MIN_ALTITUDE, 1e-6f);
        assertEquals(298.0f, CloudVolume.DECK_MAX_ALTITUDE, 1e-6f);
        assertEquals(132.0f, CloudVolume.SCUD_MIN_ALTITUDE, 1e-6f);
        assertEquals(210.0f, CloudVolume.SCUD_MAX_ALTITUDE, 1e-6f);
        assertTrue(CloudVolume.DECK_MAX_ALTITUDE > CloudVolume.DECK_MIN_ALTITUDE);
        assertTrue(CloudVolume.SCUD_MAX_ALTITUDE > CloudVolume.SCUD_MIN_ALTITUDE);
        // Deck range is 140 blocks: thin cloud ~24 blocks, heavy cloud ~136 blocks.
        float deckRange = CloudVolume.DECK_MAX_ALTITUDE - CloudVolume.DECK_MIN_ALTITUDE;
        assertEquals(140.0f, deckRange, 1e-4f);
        assertEquals(0.0f, CloudVolume.minAltitude(CloudRenderMode.TWO_D, false), 1e-6f);
        assertEquals(0.0f, CloudVolume.maxAltitude(CloudRenderMode.TWO_D, true), 1e-6f);
        assertEquals(CloudVolume.DECK_MIN_ALTITUDE,
                CloudVolume.minAltitude(CloudRenderMode.THREE_D, false), 1e-6f);
        assertEquals(CloudVolume.SCUD_MAX_ALTITUDE,
                CloudVolume.maxAltitude(CloudRenderMode.THREE_D, true), 1e-6f);
        assertEquals(CloudVolume.DECK_VOLUME_TILE_BLOCKS,
                CloudVolume.volumeTileBlocks(CloudRenderMode.THREE_D, false), 1e-6f);
        assertEquals(CloudVolume.SCUD_VOLUME_TILE_BLOCKS,
                CloudVolume.volumeTileBlocks(CloudRenderMode.THREE_D, true), 1e-6f);
        assertEquals(0.0f, CloudVolume.volumeTileBlocks(CloudRenderMode.TWO_D, false), 1e-6f);
    }

    @Test
    void shapeGrowsFromThinWispToHeavyCloudCore() {
        assertEquals(0.0f, CloudVolume.shape(0.0f, 0.0f), 1e-6f);
        assertEquals(1.0f, CloudVolume.shape(1.0f, 1.0f), 1e-6f);
        float thin = CloudVolume.shape(0.45f, 0.50f);
        float thick = CloudVolume.shape(0.85f, 0.85f);
        assertTrue(thin >= 0.0f && thin < thick && thick <= 1.0f,
                "denser/brighter cloud texture must produce a larger cloud body");
        assertEquals(0.0f, CloudVolume.shape(Float.NaN, 0.5f), 1e-6f);
        float nanLuminanceShape = CloudVolume.shape(0.5f, Float.NaN);
        assertTrue(Float.isFinite(nanLuminanceShape)
                && nanLuminanceShape >= 0.0f && nanLuminanceShape <= 1.0f);
        // Alpha alone and luminance relief both contribute monotonically.
        assertTrue(CloudVolume.shape(0.8f, 0.6f) > CloudVolume.shape(0.5f, 0.6f));
        assertTrue(CloudVolume.shape(0.8f, 0.9f) > CloudVolume.shape(0.8f, 0.5f));
        float floor = CloudVolume.SHAPE_RELIEF_FLOOR;
        float gain = CloudVolume.SHAPE_RELIEF_GAIN;
        assertEquals(1.0f, floor + gain, 1e-6f,
                "relief terms must span 0..1 of the alpha-shaped body");
    }

    @Test
    void thickCloudsAreMuchTallerAndExtendDownwardAndUpward() {
        float min = CloudVolume.DECK_MIN_ALTITUDE;
        float max = CloudVolume.DECK_MAX_ALTITUDE;
        float thinThickness = CloudVolume.thicknessBlocks(min, max, 0.0f);
        float thickThickness = CloudVolume.thicknessBlocks(min, max, 1.0f);
        assertEquals(23.8f, thinThickness, 1e-3f);
        assertEquals(135.8f, thickThickness, 1e-3f);
        assertTrue(thickThickness - thinThickness > 100.0f,
                "heavy cloud cores must gain real vertical height over thin wisps");
        float thinBase = CloudVolume.baseAltitude(min, max, 0.0f);
        float thickBase = CloudVolume.baseAltitude(min, max, 1.0f);
        assertEquals(198.6f, thinBase, 1e-3f);
        assertEquals(160.8f, thickBase, 1e-3f);
        assertTrue(thickBase < thinBase, "thick clouds extend downward as well as upward");
        float thinTop = CloudVolume.topAltitude(min, max, 0.0f);
        float thickTop = CloudVolume.topAltitude(min, max, 1.0f);
        assertEquals(222.4f, thinTop, 1e-3f);
        assertEquals(296.6f, thickTop, 1e-3f);
        assertTrue(thickTop > thinTop);
        assertTrue(thickBase >= min && thickTop <= max);
        // Monotonic across every shape value; never leaks outside the volume range.
        float previousThickness = -1.0f;
        float previousBase = Float.MAX_VALUE;
        for (int i = 0; i <= 10; i++) {
            float shape = i / 10.0f;
            float thickness = CloudVolume.thicknessBlocks(min, max, shape);
            float base = CloudVolume.baseAltitude(min, max, shape);
            float top = CloudVolume.topAltitude(min, max, shape);
            assertTrue(thickness >= previousThickness - 1e-5f);
            assertTrue(base <= previousBase + 1e-5f);
            assertTrue(base >= min - 1e-4f && top <= max + 1e-4f,
                    "local cloud body must stay inside the volume altitude span");
            previousThickness = thickness;
            previousBase = base;
        }
        // Scud uses the same shape-to-height mapping on its lower range.
        float scudThin = CloudVolume.thicknessBlocks(CloudVolume.SCUD_MIN_ALTITUDE,
                CloudVolume.SCUD_MAX_ALTITUDE, 0.0f);
        float scudThick = CloudVolume.thicknessBlocks(CloudVolume.SCUD_MIN_ALTITUDE,
                CloudVolume.SCUD_MAX_ALTITUDE, 1.0f);
        assertEquals(13.26f, scudThin, 1e-2f);
        assertEquals(75.66f, scudThick, 1e-2f);
        assertTrue(CloudVolume.topAltitude(CloudVolume.SCUD_MIN_ALTITUDE,
                CloudVolume.SCUD_MAX_ALTITUDE, 1.0f) <= CloudVolume.SCUD_MAX_ALTITUDE);
    }

    @Test
    void verticalProfileIsSoftAtEdgesAndDenseInCore() {
        assertEquals(0.0f, CloudVolume.verticalProfile(0.0f), 1e-6f);
        assertEquals(0.0f, CloudVolume.verticalProfile(1.0f), 1e-6f);
        assertEquals(1.0f, CloudVolume.verticalProfile(0.3f), 1e-6f);
        assertEquals(1.0f, CloudVolume.verticalProfile(0.5f), 1e-6f);
        assertTrue(CloudVolume.verticalProfile(0.07f) > 0.0f
                && CloudVolume.verticalProfile(0.07f) < 1.0f);
        assertTrue(CloudVolume.verticalProfile(0.80f) > 0.0f
                && CloudVolume.verticalProfile(0.80f) < 1.0f);
        assertEquals(0.0f, CloudVolume.verticalProfile(-1.0f), 1e-6f);
        assertEquals(0.0f, CloudVolume.verticalProfile(2.0f), 1e-6f);
        assertEquals(0.0f, CloudVolume.verticalProfile(Float.NaN), 1e-6f);
    }

    @Test
    void stepAlphaFollowsBeerLambertExtinction() {
        float unitDepthStep = 1.0f / CloudVolume.EXTINCTION_PER_BLOCK;
        float full = CloudVolume.stepAlpha(1.0f, 1.0f, 1.0f, unitDepthStep, 1.0f);
        assertEquals((float) (1.0d - Math.exp(-1.0d)), full, 1e-5f);
        assertEquals(0.0f, CloudVolume.stepAlpha(0.0f, 1.0f, 1.0f, 40.0f, 1.0f), 1e-6f);
        assertEquals(0.0f, CloudVolume.stepAlpha(1.0f, 0.0f, 1.0f, 40.0f, 1.0f), 1e-6f);
        assertEquals(0.0f, CloudVolume.stepAlpha(1.0f, 1.0f, 0.0f, 40.0f, 1.0f), 1e-6f);
        assertEquals(0.0f, CloudVolume.stepAlpha(1.0f, 1.0f, 1.0f, 40.0f, 0.0f), 1e-6f);
        float nearStep = CloudVolume.stepAlpha(0.8f, 0.7f, 0.9f, 5.0f, 1.0f);
        float farStep = CloudVolume.stepAlpha(0.8f, 0.7f, 0.9f, 25.0f, 1.0f);
        assertTrue(farStep > nearStep, "longer raymarch steps accumulate more opacity");
        float faded = CloudVolume.stepAlpha(0.8f, 0.7f, 0.9f, 25.0f, 0.5f);
        assertTrue(faded > 0.0f && faded < farStep,
                "transition weight scales density instead of popping");
        assertTrue(full <= 1.0f && CloudVolume.stepAlpha(1.0f, 1.0f, 1.0f, 9999.0f, 1.0f) <= 1.0f);
    }

    @Test
    void volumeLightingRunsFromCoolShadedBaseToBrightTop() {
        assertEquals(CloudVolume.SHADE_BOTTOM, CloudVolume.sliceShade(0.0f), 1e-6f);
        assertEquals(CloudVolume.SHADE_TOP, CloudVolume.sliceShade(1.0f), 1e-6f);
        assertTrue(CloudVolume.sliceShade(1.0f) > CloudVolume.sliceShade(0.0f));
        assertTrue(CloudVolume.sliceShade(0.5f) > CloudVolume.sliceShade(0.2f));
        assertEquals(CloudVolume.SHADE_BOTTOM, CloudVolume.sliceShade(-0.5f), 1e-6f);
        assertEquals(CloudVolume.SHADE_BOTTOM, CloudVolume.sliceShade(0.0f), 1e-6f);
        assertEquals(CloudVolume.SHADE_TOP, CloudVolume.sliceShade(1.0f), 1e-6f);
    }

    @Test
    void shearAndWarpEvolveStructureWithAltitudeOnlyInThreeD() {
        assertEquals(CloudVolume.DECK_SHEAR_BLOCKS,
                CloudVolume.shearBlocks(CloudRenderMode.THREE_D, false), 1e-6f);
        assertEquals(CloudVolume.SCUD_SHEAR_BLOCKS,
                CloudVolume.shearBlocks(CloudRenderMode.THREE_D, true), 1e-6f);
        assertTrue(CloudVolume.shearBlocks(CloudRenderMode.THREE_D, false) > 0.0f);
        assertEquals(CloudVolume.DECK_WARP_BLOCKS,
                CloudVolume.warpBlocks(CloudRenderMode.THREE_D, false), 1e-6f);
        assertEquals(CloudVolume.SCUD_WARP_BLOCKS,
                CloudVolume.warpBlocks(CloudRenderMode.THREE_D, true), 1e-6f);
        assertTrue(CloudVolume.warpBlocks(CloudRenderMode.THREE_D, false)
                > CloudVolume.warpBlocks(CloudRenderMode.THREE_D, true));
        assertEquals(0.0f, CloudVolume.shearBlocks(CloudRenderMode.TWO_D, false), 1e-6f);
        assertEquals(0.0f, CloudVolume.shearBlocks(CloudRenderMode.TWO_D, true), 1e-6f);
        assertEquals(0.0f, CloudVolume.warpBlocks(CloudRenderMode.TWO_D, false), 1e-6f);
        assertEquals(0.0f, CloudVolume.warpBlocks(CloudRenderMode.TWO_D, true), 1e-6f);
    }
}
