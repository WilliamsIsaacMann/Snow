package com.snow.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Pure tests for the 3D cloud slab geometry/weights and the 3D/2D mode setting. */
public class CloudVolumeTest {
    @Test
    void defaultModeIsThreeD() {
        assertEquals(CloudRenderMode.THREE_D, CloudRenderMode.DEFAULT);
        assertEquals("3D", CloudRenderMode.DEFAULT.label());
        assertEquals(CloudRenderMode.TWO_D, CloudRenderMode.THREE_D.next());
        assertEquals(CloudRenderMode.THREE_D, CloudRenderMode.TWO_D.next());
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
    void threeDModeStacksSlicesAcrossThickness() {
        assertEquals(CloudVolume.DECK_SLICES, CloudVolume.slices(CloudRenderMode.THREE_D, false));
        assertEquals(CloudVolume.SCUD_SLICES, CloudVolume.slices(CloudRenderMode.THREE_D, true));
        float deckSpacing = CloudVolume.sliceSpacing(CloudRenderMode.THREE_D, false);
        assertEquals(CloudVolume.DECK_THICKNESS_BLOCKS,
                deckSpacing * CloudVolume.DECK_SLICES, 1e-4f);
        float scudSpacing = CloudVolume.sliceSpacing(CloudRenderMode.THREE_D, true);
        assertEquals(CloudVolume.SCUD_THICKNESS_BLOCKS,
                scudSpacing * CloudVolume.SCUD_SLICES, 1e-4f);
        assertTrue(deckSpacing > 0.0f);
    }

    @Test
    void twoDModeIsSingleFlatSlice() {
        for (boolean scud : new boolean[]{false, true}) {
            assertEquals(1, CloudVolume.slices(CloudRenderMode.TWO_D, scud));
            assertEquals(0.0f, CloudVolume.thicknessBlocks(CloudRenderMode.TWO_D, scud));
            assertEquals(0.0f, CloudVolume.sliceSpacing(CloudRenderMode.TWO_D, scud));
            assertEquals(1.0f, CloudVolume.weightNorm(1, 1.8f), 1e-6f);
            assertEquals(42.0f, CloudVolume.sliceAltitude(42.0f, 0, 1, 0.0f), 1e-6f);
        }
    }

    @Test
    void sliceWeightsAreBellShapedAndSumToScale() {
        int count = CloudVolume.DECK_SLICES;
        float norm = CloudVolume.weightNorm(count, CloudVolume.DECK_WEIGHT_SCALE);
        float sum = 0.0f;
        float prev = -1.0f;
        for (int i = 0; i < count; i++) {
            float t = ((float) i + 0.5f) / (float) count;
            float weight = (float) Math.sin(Math.PI * t) * norm;
            sum += weight;
            if (i <= count / 2) {
                assertTrue(weight > prev, "weights rise toward the middle of the slab");
            } else {
                assertTrue(weight < prev, "weights fall toward the top of the slab");
            }
            prev = weight;
        }
        assertEquals(CloudVolume.DECK_WEIGHT_SCALE, sum, 1e-4f);
        // Bell profile: bottom and top weights are much smaller than the central weight.
        float bottom = (float) Math.sin(Math.PI * 0.5f / count) * norm;
        float middle = (float) Math.sin(Math.PI * 0.5f) * norm;
        assertTrue(bottom < 0.6f * middle);
    }

    @Test
    void sliceAltitudesAreSymmetricAndInsideSlab() {
        int count = CloudVolume.DECK_SLICES;
        float spacing = CloudVolume.sliceSpacing(CloudRenderMode.THREE_D, false);
        float center = 200.0f;
        float halfThickness = CloudVolume.DECK_THICKNESS_BLOCKS * 0.5f;
        float first = CloudVolume.sliceAltitude(center, 0, count, spacing);
        float last = CloudVolume.sliceAltitude(center, count - 1, count, spacing);
        // Slice centers sit half a spacing inside the slab's top/bottom edges.
        assertEquals(center - halfThickness + spacing * 0.5f, first, 1e-4f);
        assertEquals(center + halfThickness - spacing * 0.5f, last, 1e-4f);
        for (int i = 0; i < count; i++) {
            float altitude = CloudVolume.sliceAltitude(center, i, count, spacing);
            assertEquals(altitude - center,
                    -(CloudVolume.sliceAltitude(center, count - 1 - i, count, spacing) - center),
                    1e-4f);
            assertTrue(altitude > center - halfThickness && altitude < center + halfThickness);
            if (i > 0) {
                float previous = CloudVolume.sliceAltitude(center, i - 1, count, spacing);
                assertEquals(spacing, altitude - previous, 1e-4f);
            }
        }
        assertTrue(CloudVolume.sliceShade(1.0f) > CloudVolume.sliceShade(0.0f));
    }
}
