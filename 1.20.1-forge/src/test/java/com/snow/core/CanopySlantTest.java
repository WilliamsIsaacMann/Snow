package com.snow.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CanopySlantTest {
    @Test
    void sheetIsAnchoredAtCameraColumnAndTiltsAlongWind() {
        // Anchor at camera X/Z (0,0) keeps the layer's requested vertical offset.
        assertEquals(5.0f, CanopySlant.planeY(5.0f, 0.0f, 0.0f, 1.0f, 0.0f), 0.0001f);
        // Along the wind direction the sheet rises by SLOPE per block.
        assertEquals(5.0f + CanopySlant.SLOPE,
                CanopySlant.planeY(5.0f, 1.0f, 0.0f, 1.0f, 0.0f), 0.0001f);
        // Perpendicular to the wind the sheet stays level.
        assertEquals(5.0f,
                CanopySlant.planeY(5.0f, 0.0f, 1.0f, 1.0f, 0.0f), 0.0001f);
    }

    @Test
    void flakesMoveDownhillAlongTheirSlantedSheet() {
        // Texture flakes move opposite the drift vector (+wind): from +x back toward 0, the
        // sheet height drops, so the flake falls as it drifts.
        float cos = (float) Math.cos(0.7d);
        float sin = (float) Math.sin(0.7d);
        float atUpwind = CanopySlant.planeY(2.0f, -2.0f * cos, -2.0f * sin, cos, sin);
        float atDownwind = CanopySlant.planeY(2.0f, 2.0f * cos, 2.0f * sin, cos, sin);
        assertTrue(atDownwind > atUpwind, "sheet must rise along +wind");
        assertEquals(4.0f * CanopySlant.SLOPE, atDownwind - atUpwind, 0.0001f);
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
