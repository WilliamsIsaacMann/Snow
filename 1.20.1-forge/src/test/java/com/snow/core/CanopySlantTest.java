package com.snow.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CanopySlantTest {
    @Test
    void sheetIsAnchoredAtCameraColumnAndTiltsAlongFixedWorldDiagonal() {
        assertEquals(5.0f, CanopySlant.planeY(5.0f, 0.0f, 0.0f), 0.0001f);
        // Along the 45-degree world diagonal (+X/+Z) the sheet rises by SLOPE per block.
        float along = 1.0f / (float) Math.sqrt(2.0d);
        assertEquals(5.0f + CanopySlant.SLOPE,
                CanopySlant.planeY(5.0f, along, along), 0.0001f);
        // Perpendicular to the slant direction the sheet stays level.
        assertEquals(5.0f,
                CanopySlant.planeY(5.0f, along, -along), 0.0001f);
    }

    @Test
    void everyBlockColumnGetsTheSameEvenlySpacedLayerStack() {
        // One vertical block of anchor separation is exactly one vertical block apart at every
        // horizontal position: all block columns carry the full stack of tilted layers.
        float[][] columns = {{0.0f, 0.0f}, {12.0f, -35.0f}, {-200.0f, 140.0f}, {500.0f, 500.0f}};
        for (float[] column : columns) {
            float lower = CanopySlant.planeY(3.0f, column[0], column[1]);
            float upper = CanopySlant.planeY(4.0f, column[0], column[1]);
            assertEquals(1.0f, upper - lower, 0.0001f,
                    "adjacent layers must stay 1 block apart in every block column");
        }
    }

    @Test
    void flakesFallDownhillWithVariedHeadings() {
        // Headings span +/-70 degrees around the slant azimuth, with a downhill fall everywhere.
        float[] hashes = {0.0f, 0.25f, 0.5f, 0.75f, 1.0f, Float.NaN};
        for (float hash : hashes) {
            float angle = CanopySlant.driftAngle(hash);
            float diff = angle - CanopySlant.SLANT_AZIMUTH_RADIANS;
            assertTrue(Math.abs(diff) <= CanopySlant.MAX_WIND_OFFSET_RADIANS + 0.0001f);
            // Flakes move opposite the drift vector: dot(-driftDir, slantDir) = -cos(diff) < 0,
            // so the height along the sheet decreases (falls downhill) for every heading.
            float drop = CanopySlant.downhillDropPerBlock(angle);
            assertTrue(drop > 0.0f, "flake must fall downhill for heading " + angle);
            assertEquals(CanopySlant.SLOPE * (float) Math.cos(diff), drop, 0.0001f);
        }
        // The spread is wide: different layers visibly move in different directions.
        assertEquals(2.0f * CanopySlant.MAX_WIND_OFFSET_RADIANS,
                CanopySlant.driftAngle(1.0f) - CanopySlant.driftAngle(0.0f), 0.0001f);
        assertEquals(CanopySlant.SLANT_AZIMUTH_RADIANS,
                CanopySlant.driftAngle(0.5f), 0.0001f);
        assertEquals(CanopySlant.SLOPE,
                CanopySlant.downhillDropPerBlock(CanopySlant.SLANT_AZIMUTH_RADIANS), 0.0001f);
    }

    @Test
    void slantAngleMatchesSlopeAndIsClearlyDiagonal() {
        float actualDegrees = (float) Math.toDegrees(Math.atan(CanopySlant.SLOPE));
        assertEquals(CanopySlant.SLANT_ANGLE_DEGREES, actualDegrees, 0.25f);
        assertTrue(actualDegrees >= 20.0f && actualDegrees <= 30.0f,
                "canopy sheets must be visibly slanted, not horizontal");
        assertEquals(CanopySlant.SLOPE, CanopySlant.dropPerHorizontalBlock(), 0.0001f);
    }
}
