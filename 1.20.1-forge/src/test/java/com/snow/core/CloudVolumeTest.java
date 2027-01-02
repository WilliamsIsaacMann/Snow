package com.snow.core;

import com.snow.core.CloudVolume.CloudPreset;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure tests for the round-27 volumetric cloud math (Cloudscape / Nubis-style): weather
 * coverage and cloud-type profiles, Perlin-Worley shape, two-stage detail erosion, extinction
 * calibration for Minecraft's compressed cloud lid, adaptive raymarch/LOD helpers and the
 * multi-scattering / crease lighting model.
 */
public class CloudVolumeTest {
    @Test
    void defaultModeAndModeHelpers() {
        assertEquals(CloudRenderMode.THREE_D, CloudRenderMode.DEFAULT);
        assertEquals("3D", CloudRenderMode.DEFAULT.label());
        assertEquals(CloudRenderMode.TWO_D, CloudRenderMode.THREE_D.next());
        assertEquals(CloudRenderMode.THREE_D, CloudRenderMode.TWO_D.next());
        assertTrue(CloudVolume.isThreeD(CloudRenderMode.THREE_D));
        assertFalse(CloudVolume.isThreeD(CloudRenderMode.TWO_D));
        assertEquals(CloudRenderMode.THREE_D, CloudRenderMode.parse(null));
        assertEquals(CloudRenderMode.THREE_D, CloudRenderMode.parse(""));
        assertEquals(CloudRenderMode.THREE_D, CloudRenderMode.parse("bogus"));
        assertEquals(CloudRenderMode.THREE_D, CloudRenderMode.parse("3d"));
        assertEquals(CloudRenderMode.TWO_D, CloudRenderMode.parse(" 2D "));
        assertEquals(CloudRenderMode.TWO_D, CloudRenderMode.parse("two_d"));
    }

    @Test
    void volumeRangesAndScaleAdaptation() {
        assertEquals(32, CloudVolume.VOLUME_STEPS);
        assertEquals(4, CloudVolume.LIGHT_STEPS);
        assertEquals(128.0f, CloudVolume.SHAPE_TEXTURE_RESOLUTION, 1e-6f);
        assertEquals(64.0f, CloudVolume.DETAIL_TEXTURE_RESOLUTION, 1e-6f);
        assertEquals(158.0f, CloudVolume.DECK_MIN_ALTITUDE, 1e-6f);
        assertEquals(298.0f, CloudVolume.DECK_MAX_ALTITUDE, 1e-6f);
        assertEquals(132.0f, CloudVolume.SCUD_MIN_ALTITUDE, 1e-6f);
        assertEquals(210.0f, CloudVolume.SCUD_MAX_ALTITUDE, 1e-6f);
        assertEquals(140.0f, CloudVolume.rangeBlocks(false), 1e-4f);
        assertEquals(78.0f, CloudVolume.rangeBlocks(true), 1e-4f);
        assertEquals(CloudVolume.DECK_MIN_ALTITUDE,
                CloudVolume.minAltitude(CloudRenderMode.THREE_D, false), 1e-6f);
        assertEquals(CloudVolume.SCUD_MAX_ALTITUDE,
                CloudVolume.maxAltitude(CloudRenderMode.THREE_D, true), 1e-6f);
        assertEquals(0.0f, CloudVolume.minAltitude(CloudRenderMode.TWO_D, false), 1e-6f);
        assertEquals(0.0f, CloudVolume.maxAltitude(CloudRenderMode.TWO_D, true), 1e-6f);
        // Horizontal tiles follow Cloudscape's km->blocks 1:1, vertical tiles are compressed
        // so the 140-block Minecraft lid still contains true 3D structure.
        assertEquals(2000.0f, CloudVolume.shapeTileH(false), 1e-6f);
        assertEquals(240.0f, CloudVolume.shapeTileV(false), 1e-6f);
        assertEquals(1400.0f, CloudVolume.midTileH(false), 1e-6f);
        assertEquals(170.0f, CloudVolume.midTileV(false), 1e-6f);
        assertEquals(380.0f, CloudVolume.fineTileH(false), 1e-6f);
        assertEquals(52.0f, CloudVolume.fineTileV(false), 1e-6f);
        assertEquals(1100.0f, CloudVolume.shapeTileH(true), 1e-6f);
        assertEquals(180.0f, CloudVolume.shapeTileV(true), 1e-6f);
        assertTrue(CloudVolume.shapeTileV(false) < CloudVolume.shapeTileH(false) / 4.0f,
                "vertical noise sampling is compressed relative to horizontal");
        assertEquals(3000.0f, CloudVolume.WEATHER_TILE_BLOCKS, 1e-6f);
        assertEquals(28.0f, CloudVolume.shearBlocks(false), 1e-6f);
        assertEquals(14.0f, CloudVolume.shearBlocks(true), 1e-6f);
        assertEquals(70.0f, CloudVolume.curlWarpBlocks(false), 1e-6f);
        assertEquals(18.0f, CloudVolume.curlWarpVerticalBlocks(false), 1e-6f);
        assertEquals(45.0f, CloudVolume.curlWarpBlocks(true), 1e-6f);
    }

    @Test
    void weatherCoverageAndTypeMatchCloudscape() {
        // Coverage 0 -> threshold 1, nothing passes except the soft upper tail.
        assertEquals(0.0f, CloudVolume.weatherCoverage(0.5f, 0.0f), 1e-6f);
        assertEquals(1.0f, CloudVolume.weatherCoverage(1.0f, 1.0f), 1e-6f);
        // Smoothstep band: threshold = 1 - coverage*1.3, width 0.45.
        float cov = 0.58f;
        float threshold = 1.0f - cov * 1.3f;
        assertEquals(0.0f, CloudVolume.weatherCoverage(threshold, cov), 1e-6f);
        assertEquals(1.0f, CloudVolume.weatherCoverage(threshold + 0.45f, cov), 1e-6f);
        float mid = CloudVolume.weatherCoverage(0.45f, cov);
        assertTrue(mid > 0.0f && mid < 1.0f);
        assertTrue(CloudVolume.weatherCoverage(0.6f, cov) > mid);
        assertTrue(CloudVolume.weatherCoverage(0.6f, 0.9f) >= CloudVolume.weatherCoverage(0.6f, 0.4f),
                "more coverage admits more of the weather map");
        assertEquals(0.0f, CloudVolume.weatherCoverage(Float.NaN, 0.5f), 1e-6f);

        // Cloud type jitter: G = 0.5 keeps the base type; clamps to 0..1.
        assertEquals(0.45f, CloudVolume.weatherCloudType(0.5f, 0.45f), 1e-6f);
        assertEquals(0.0f, CloudVolume.weatherCloudType(0.0f, 0.0f), 1e-6f);
        assertEquals(1.0f, CloudVolume.weatherCloudType(1.0f, 1.0f), 1e-6f);
        assertTrue(CloudVolume.weatherCloudType(0.8f, 0.45f)
                > CloudVolume.weatherCloudType(0.2f, 0.45f));
    }

    @Test
    void cloudProfilesMorphStratusToStratocumulusToCumulus() {
        float[] st = CloudVolume.cloudProfile(0.0f);
        float[] sc = CloudVolume.cloudProfile(0.5f);
        float[] cu = CloudVolume.cloudProfile(1.0f);
        for (int i = 0; i < 4; i++) {
            assertEquals(CloudVolume.STRATUS_PROFILE[i], st[i], 1e-6f);
            assertEquals(CloudVolume.STRATOCUMULUS_PROFILE[i], sc[i], 1e-6f);
            assertEquals(CloudVolume.CUMULUS_PROFILE[i], cu[i], 1e-6f);
        }
        // Continuous across the stratus/stratocumulus/cumulus joins.
        float[] left = CloudVolume.cloudProfile(0.4999f);
        float[] right = CloudVolume.cloudProfile(0.5001f);
        for (int i = 0; i < 4; i++) {
            assertEquals(left[i], right[i], 0.002f);
        }
        assertTrue(cu[3] > sc[3] && sc[3] > st[3],
                "cumulus tops reach much higher than stratus sheets");
        assertTrue(cu[2] > sc[2] && sc[2] > st[2]);

        // Vertical window: zero outside, positive inside; stratus thin sheet ends early.
        assertEquals(0.0f, CloudVolume.heightWindow(0.0f, 0.0f), 1e-6f);
        assertEquals(0.0f, CloudVolume.heightWindow(1.0f, 0.5f), 1e-6f);
        assertTrue(CloudVolume.heightWindow(0.18f, 0.0f) > 0.0f);
        assertEquals(0.0f, CloudVolume.heightWindow(0.60f, 0.0f), 1e-6f,
                "stratus profile tops out at 0.25 of the range");
        assertTrue(CloudVolume.heightWindow(0.60f, 1.0f) > 0.0f,
                "cumulus profile reaches the top of the range");
        assertTrue(CloudVolume.heightWindow(0.30f, 0.5f) > 0.5f);
        // Coverage shrinks toward the top so clouds dome instead of extruding flat slabs.
        assertTrue(CloudVolume.topCoverageShrink(0.90f, 0.6f)
                < CloudVolume.topCoverageShrink(0.20f, 0.6f));
        assertTrue(CloudVolume.topCoverageShrink(0.90f, 0.6f) >= CloudVolume.TOP_COVERAGE_SHRINK - 1e-6f);
    }

    @Test
    void perlinWorleyShapeAndCoverageRemap() {
        assertEquals(1.0f, CloudVolume.SHAPE_FBM_WEIGHT_G + CloudVolume.SHAPE_FBM_WEIGHT_B
                + CloudVolume.SHAPE_FBM_WEIGHT_A, 1e-6f);
        assertEquals(0.5f, CloudVolume.shapeFbm(0.5f, 0.5f, 0.5f), 1e-6f);
        assertEquals(1.0f, CloudVolume.perlinWorleyBase(1.0f, 0.5f), 1e-6f);
        // remap(shapeR, fbm - 1, 1, 0, 1): shapeR 0 maps to (0 - (0.5 - 1)) / 1.5 = 1/3.
        assertEquals(1.0f / 3.0f, CloudVolume.perlinWorleyBase(0.0f, 0.5f), 1e-5f);
        assertEquals(0.5f, CloudVolume.perlinWorleyBase(0.5f, 1.0f), 1e-6f);
        assertEquals(0.0f, CloudVolume.perlinWorleyBase(0.5f, 2.0f), 1e-6f,
                "degenerate span (fbm - 1 >= 1) falls back to zero");
        assertTrue(CloudVolume.perlinWorleyBase(0.8f, 0.5f)
                > CloudVolume.perlinWorleyBase(0.6f, 0.5f));
        // Full cloudBase: no coverage -> no cloud; dense interior -> positive; edges thinner.
        assertEquals(0.0f, CloudVolume.cloudBase(0.9f, 0.6f, 0.5f, 0.4f, 0.3f, 0.0f, 0.5f),
                1e-6f);
        float dense = CloudVolume.cloudBase(0.95f, 0.6f, 0.5f, 0.4f, 0.3f, 1.0f, 0.5f);
        float sparse = CloudVolume.cloudBase(0.55f, 0.6f, 0.5f, 0.4f, 0.3f, 1.0f, 0.5f);
        assertTrue(dense > 0.0f && dense <= 1.0f);
        assertTrue(sparse < dense, "lower Perlin-Worley shape gives less cloud");
        assertEquals(0.0f, CloudVolume.cloudBase(0.95f, 0.6f, 0.5f, 0.4f, 0.98f, 1.0f, 0.5f),
                1e-6f, "above the cloud-type profile top there is no cloud");
        assertEquals(0.0f, CloudVolume.cloudBase(0.95f, 0.6f, 0.5f, 0.4f, 0.3f,
                CloudVolume.WEATHER_MIN_COVERAGE * 0.5f, 0.5f), 1e-6f);
        assertTrue(CloudVolume.cloudBase(0.95f, 0.6f, 0.5f, 0.4f, 0.3f, 1.0f, 0.5f)
                >= CloudVolume.cloudBase(0.95f, 0.6f, 0.5f, 0.4f, 0.9f, 1.0f, 0.5f) - 1e-6f);
        assertTrue(Float.isFinite(CloudVolume.cloudBase(Float.NaN, 0.5f, 0.5f, 0.5f,
                0.3f, 0.6f, 0.4f)));
    }

    @Test
    void twoStageErosionCarvesEdgesAndFlipsWispyToBillowy() {
        // Zero detail erosion leaves the shape untouched.
        assertEquals(0.7f, CloudVolume.erodeOctave(0.7f, 0.4f, 0.0f, 0.5f, 0.2f), 1e-6f);
        assertEquals(0.7f, CloudVolume.erodeOctave(0.7f, 0.4f, 0.5f, 0.0f, 0.2f), 1e-6f);
        // Detail noise erodes; dense cores survive more than edges.
        float eroded = CloudVolume.erodeOctave(0.7f, 0.4f, 0.5f, 0.5f, 0.2f);
        assertTrue(eroded > 0.0f && eroded < 0.7f);
        float core = CloudVolume.erodeOctave(0.95f, 0.4f, 0.5f, 0.5f, 0.2f);
        float edge = CloudVolume.erodeOctave(0.25f, 0.4f, 0.5f, 0.5f, 0.2f);
        assertTrue(core > eroded && eroded > edge);
        assertEquals(0.0f, CloudVolume.erodeOctave(0.12f, 0.4f, 0.5f, 0.5f, 0.2f), 1e-6f,
                "thin edges below the erosion threshold are carved away completely");
        // At the cloud base detail is wispy (m = n); higher up it is billowy (m = 1 - n).
        float low = CloudVolume.erodeOctave(0.6f, 0.2f, 0.6f, 0.5f, 0.0f);
        float high = CloudVolume.erodeOctave(0.6f, 0.2f, 0.6f, 0.5f, 1.0f);
        assertTrue(low > high, "near the base n=0.2 carves less than 1-n=0.8 above");
        // Mid (0.11) and fine (0.78) stages both contribute.
        assertTrue(CloudVolume.MID_EROSION_AMOUNT > 0.0f
                && CloudVolume.FINE_EROSION_AMOUNT > CloudVolume.MID_EROSION_AMOUNT);
        assertTrue(Float.isFinite(CloudVolume.erodeOctave(Float.NaN, 0.4f, 0.5f, 0.5f, 0.2f)));
        // Sharpness: width shrinks from 1.0 to 0.03; faint fringe is cut at high sharpness.
        assertEquals(1.0f, CloudVolume.sharpnessWidth(0.0f), 1e-5f);
        assertEquals(0.03f, CloudVolume.sharpnessWidth(1.0f), 1e-5f);
        assertTrue(CloudVolume.sharpnessWidth(0.5f) < CloudVolume.sharpnessWidth(0.1f));
        assertTrue(CloudVolume.sharpenDensity(0.5f, 0.85f) > 0.5f,
                "cutting the low end and narrowing the ramp pushes mid densities up");
        assertEquals(0.0f, CloudVolume.sharpenDensity(0.01f, 0.85f), 1e-6f);
        assertEquals(1.0f, CloudVolume.sharpenDensity(1.0f, 0.85f), 1e-5f);
    }

    @Test
    void extinctionIsCalibratedToCloudscapeReferenceDepth() {
        // sigma = 45 * density * 2.9 / rangeBlocks: default density 0.20 over 140 blocks.
        assertEquals(0.18642857f, CloudVolume.extinctionPerBlock(0.20f, 140.0f), 1e-5f);
        assertEquals(0.33461538f, CloudVolume.extinctionPerBlock(0.20f, 78.0f), 1e-5f);
        assertEquals(0.0f, CloudVolume.extinctionPerBlock(0.0f, 140.0f), 1e-6f);
        assertEquals(0.0f, CloudVolume.extinctionPerBlock(Float.NaN, 140.0f), 1e-6f);
        assertTrue(Float.isFinite(CloudVolume.extinctionPerBlock(0.2f, 0.0f)),
                "range is clamped to >= 1 block so sigma never divides by zero");
        // Beer-Lambert step opacity.
        float one = CloudVolume.stepAlpha(1.0f, 1.0f, 1.0f);
        assertEquals((float) (1.0d - Math.exp(-1.0d)), one, 1e-5f);
        assertEquals(0.0f, CloudVolume.stepAlpha(0.0f, 0.2f, 5.0f), 1e-6f);
        assertTrue(CloudVolume.stepAlpha(0.5f, 0.2f, 10.0f)
                > CloudVolume.stepAlpha(0.5f, 0.2f, 2.0f));
        assertTrue(one <= 1.0f && CloudVolume.stepAlpha(1.0f, 1.0f, 9999.0f) <= 1.0f);
        assertTrue(Float.isFinite(CloudVolume.stepAlpha(Float.NaN, 0.2f, 5.0f)));
    }

    @Test
    void adaptiveStepsAndLodBias() {
        assertEquals(16, CloudVolume.adaptiveStepCount(0.0f));
        assertTrue(CloudVolume.adaptiveStepCount(140.0f) >= 16
                && CloudVolume.adaptiveStepCount(140.0f) <= 32);
        assertEquals(32, CloudVolume.adaptiveStepCount(2400.0f));
        assertEquals(32, CloudVolume.adaptiveStepCount(6000.0f));
        int previous = 0;
        for (int blocks = 0; blocks <= 3000; blocks += 250) {
            int steps = CloudVolume.adaptiveStepCount(blocks);
            assertTrue(steps >= previous, "step count must be monotonic");
            previous = steps;
        }
        assertEquals(16, CloudVolume.adaptiveStepCount(Float.NaN));
        // LOD bias = log2(pixelAngle * resolution / tileBlocks).
        float bias = CloudVolume.lodBias(0.001f, 64.0f, 380.0f);
        assertEquals((float) (Math.log(0.001 * 64.0 / 380.0) / Math.log(2.0)), bias, 1e-5f);
        assertTrue(bias < 0.0f);
        assertEquals(0.0f, CloudVolume.lodBias(0.0f, 64.0f, 380.0f), 1e-6f);
        assertEquals(0.0f, CloudVolume.lodBias(Float.NaN, 64.0f, 380.0f), 1e-6f);
        assertTrue(CloudVolume.lodBias(0.001f, 64.0f, 1400.0f)
                < CloudVolume.lodBias(0.001f, 64.0f, 380.0f));
    }

    @Test
    void dualLobePhaseAndMultiScatterBeer() {
        // Forward lobe peaks along the sun direction (cos = 1), back lobe opposite.
        assertTrue(CloudVolume.phaseHG(1.0f, 0.82f) > CloudVolume.phaseHG(0.0f, 0.82f));
        assertTrue(CloudVolume.phaseHG(0.0f, 0.82f) > CloudVolume.phaseHG(-1.0f, 0.82f));
        // The strong forward lobe dominates the composite phase even though the -0.25 back
        // lobe peaks at cos = -1.
        assertTrue(CloudVolume.cloudPhase(1.0f, 1.0f) > CloudVolume.cloudPhase(0.0f, 1.0f));
        assertTrue(CloudVolume.cloudPhase(1.0f, 1.0f) > CloudVolume.cloudPhase(-1.0f, 1.0f));
        assertTrue(CloudVolume.cloudPhase(1.0f, 1.0f) > CloudVolume.cloudPhase(1.0f, 0.25f),
                "the forward-scatter peak shrinks for the higher multi-scatter octaves");
        assertTrue(Float.isFinite(CloudVolume.phaseHG(1.0f, 0.999f)));
        // Multi-scatter Beer: three octaves of e^-od weighted 1, 0.5, 0.25.
        float atZero = CloudVolume.multiScatterBeer(0.2f, 0.3f, 0.4f, 0.0f);
        assertEquals(0.2f + 0.5f * 0.3f + 0.25f * 0.4f, atZero, 1e-6f);
        float od1 = CloudVolume.multiScatterBeer(0.2f, 0.3f, 0.4f, 1.0f);
        float od2 = CloudVolume.multiScatterBeer(0.2f, 0.3f, 0.4f, 2.0f);
        assertEquals(0.2f * (float) Math.exp(-1.0) + 0.5f * 0.3f * (float) Math.exp(-0.5)
                + 0.25f * 0.4f * (float) Math.exp(-0.25), od1, 1e-6f);
        assertTrue(od1 < atZero && od2 < od1 && od2 > 0.0f);
        assertEquals(0.0f, CloudVolume.multiScatterBeer(0.2f, 0.3f, 0.4f, -5.0f)
                - atZero, 1e-6f);

        // Powder: looking away from the sun gives more edge dimming; zero optical scalar -> 1.
        assertTrue(CloudVolume.powderWeight(-1.0f) > CloudVolume.powderWeight(1.0f));
        assertEquals(0.2f, CloudVolume.powderWeight(1.0f), 1e-6f);
        assertEquals(0.8f, CloudVolume.powderWeight(-1.0f), 1e-6f);
        assertEquals(1.0f, CloudVolume.powder(0.0f, 0.8f), 1e-6f);
        assertTrue(CloudVolume.powder(10.0f, 0.8f) < CloudVolume.powder(1.0f, 0.8f));
        assertTrue(CloudVolume.powder(1.0f, 0.8f) >= 0.0f);
    }

    @Test
    void creaseInScatterDarkensBasesAndThinEdges() {
        // crease = 0 disables the crease shading entirely.
        assertEquals(1.0f, CloudVolume.inScatter(0.2f, 0.05f, 0.0f), 1e-6f);
        // Thin outer density / cloud bases receive less in-scattered light than dense cores.
        float core = CloudVolume.inScatter(0.9f, 0.6f, 0.85f);
        float thin = CloudVolume.inScatter(0.05f, 0.6f, 0.85f);
        float base = CloudVolume.inScatter(0.9f, 0.05f, 0.85f);
        assertTrue(core > thin, "dense cores stay bright");
        assertTrue(core > base, "cloud bases are shaded");
        assertTrue(core <= 1.0f && thin >= 0.0f && base >= 0.0f);
        assertTrue(CloudVolume.inScatter(0.9f, 0.6f, 1.0f)
                < CloudVolume.inScatter(0.9f, 0.6f, 0.4f),
                "stronger crease parameter darkens creases more");
        assertTrue(Float.isFinite(CloudVolume.inScatter(Float.NaN, 0.5f, 0.8f)));
        assertEquals(0.0f, CloudVolume.ambientMix(-1.0f), 1e-6f);
        assertEquals(1.0f, CloudVolume.ambientMix(2.0f), 1e-6f);
        assertEquals(0.3f, CloudVolume.ambientMix(0.3f), 1e-6f);
    }

    @Test
    void presetsInterpolateContinuouslyAcrossTiers() {
        // Keyed presets at exact tier boundaries.
        CloudPreset snow = CloudVolume.presetFor(0.0f, 0.0f);
        CloudPreset medium = CloudVolume.presetFor(CloudVolume.TIER_MEDIUM, 0.0f);
        CloudPreset heavy = CloudVolume.presetFor(CloudVolume.TIER_HEAVY, 0.0f);
        CloudPreset blizzard = CloudVolume.presetFor(1.0f, 0.0f);
        CloudPreset clear = CloudVolume.presetFor(0.0f, 1.0f);
        assertPresetEquals(CloudVolume.SNOW, snow);
        assertPresetEquals(CloudVolume.MEDIUM, medium);
        assertPresetEquals(CloudVolume.HEAVY, heavy);
        assertPresetEquals(CloudVolume.BLIZZARD, blizzard);
        assertPresetEquals(CloudVolume.CLEAR, clear);
        // Monotonic coverage and brightness ordering for the winter regime.
        assertTrue(CloudVolume.CLEAR.coverage() < CloudVolume.SNOW.coverage());
        assertTrue(CloudVolume.SNOW.coverage() < CloudVolume.MEDIUM.coverage());
        assertTrue(CloudVolume.MEDIUM.coverage() < CloudVolume.HEAVY.coverage());
        assertTrue(CloudVolume.HEAVY.coverage() < CloudVolume.BLIZZARD.coverage());
        assertTrue(CloudVolume.CLEAR.brightness() > CloudVolume.SNOW.brightness());
        assertTrue(CloudVolume.SNOW.brightness() > CloudVolume.MEDIUM.brightness());
        assertTrue(CloudVolume.MEDIUM.brightness() > CloudVolume.HEAVY.brightness());
        assertTrue(CloudVolume.HEAVY.brightness() > CloudVolume.BLIZZARD.brightness());
        assertTrue(CloudVolume.BLIZZARD.density() > CloudVolume.HEAVY.density());
        // Midpoints are exactly halfway between the keyed presets.
        CloudPreset midSnowMedium = CloudVolume.presetFor(CloudVolume.TIER_MEDIUM * 0.5f, 0.0f);
        assertEquals(CloudVolume.SNOW.coverage() * 0.5f + CloudVolume.MEDIUM.coverage() * 0.5f,
                midSnowMedium.coverage(), 1e-5f);
        CloudPreset midHeavyBlizzard = CloudVolume.presetFor(
                (CloudVolume.TIER_HEAVY + 1.0f) * 0.5f, 0.0f);
        assertEquals(CloudVolume.HEAVY.density() * 0.5f + CloudVolume.BLIZZARD.density() * 0.5f,
                midHeavyBlizzard.density(), 1e-5f);
        // Clear <-> snow transition morphs the same preset continuously.
        CloudPreset halfClear = CloudVolume.presetFor(0.0f, 0.5f);
        assertEquals((CloudVolume.SNOW.coverage() + CloudVolume.CLEAR.coverage()) * 0.5f,
                halfClear.coverage(), 1e-5f);
        // All presets stay in valid ranges and NaN inputs fall back safely.
        CloudPreset[] all = {CloudVolume.CLEAR, CloudVolume.SNOW, CloudVolume.MEDIUM,
                CloudVolume.HEAVY, CloudVolume.BLIZZARD, CloudVolume.SCUD};
        for (CloudPreset p : all) {
            assertTrue(p.coverage() >= 0.0f && p.coverage() <= 1.0f);
            assertTrue(p.cloudType() >= 0.0f && p.cloudType() <= 1.0f);
            assertTrue(p.density() > 0.0f);
            assertTrue(p.erosion() >= 0.0f && p.erosion() <= 1.0f);
            assertTrue(p.turbulence() >= 0.0f && p.turbulence() <= 1.0f);
            assertTrue(p.crease() >= 0.0f && p.crease() <= 1.0f);
            assertTrue(p.brightness() > 0.0f && p.brightness() <= 1.0f);
            assertTrue(p.sharpness() >= 0.0f && p.sharpness() <= 1.0f);
        }
        CloudPreset nan = CloudVolume.presetFor(Float.NaN, Float.NaN);
        assertPresetEquals(CloudVolume.SNOW, nan);
    }

    @Test
    void scudFadesInFromHeavySnowToBlizzard() {
        assertEquals(0.0f, CloudVolume.scudWeight(0.0f), 1e-6f);
        assertEquals(0.0f, CloudVolume.scudWeight(CloudVolume.SCUD_FADE_START), 1e-6f);
        assertEquals(1.0f, CloudVolume.scudWeight(CloudVolume.SCUD_FADE_END), 1e-6f);
        assertEquals(1.0f, CloudVolume.scudWeight(1.0f), 1e-6f);
        assertTrue(CloudVolume.scudWeight(CloudVolume.TIER_HEAVY) > 0.0f
                && CloudVolume.scudWeight(CloudVolume.TIER_HEAVY) < 1.0f);
        assertTrue(CloudVolume.scudWeight(0.9f) > CloudVolume.scudWeight(0.75f));
        assertEquals(0.0f, CloudVolume.scudPresetFor(0.0f).coverage(), 1e-6f);
        assertTrue(CloudVolume.scudPresetFor(CloudVolume.TIER_MEDIUM).coverage() <= 1e-6f,
                "no scud during medium snow");
        float blizzardScud = CloudVolume.scudPresetFor(1.0f).coverage();
        assertEquals(CloudVolume.SCUD.coverage(), blizzardScud, 1e-6f);
        assertTrue(CloudVolume.scudPresetFor(CloudVolume.TIER_HEAVY).coverage() > 0.0f);
        assertTrue(CloudVolume.scudPresetFor(Float.NaN).coverage() == 0.0f);
    }

    private static void assertPresetEquals(CloudPreset expected, CloudPreset actual) {
        assertEquals(expected.coverage(), actual.coverage(), 1e-6f, "coverage");
        assertEquals(expected.cloudType(), actual.cloudType(), 1e-6f, "cloudType");
        assertEquals(expected.density(), actual.density(), 1e-6f, "density");
        assertEquals(expected.erosion(), actual.erosion(), 1e-6f, "erosion");
        assertEquals(expected.turbulence(), actual.turbulence(), 1e-6f, "turbulence");
        assertEquals(expected.crease(), actual.crease(), 1e-6f, "crease");
        assertEquals(expected.brightness(), actual.brightness(), 1e-6f, "brightness");
        assertEquals(expected.sharpness(), actual.sharpness(), 1e-6f, "sharpness");
    }
}
