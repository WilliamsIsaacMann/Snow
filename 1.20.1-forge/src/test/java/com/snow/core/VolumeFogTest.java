package com.snow.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VolumeFogTest {
    @Test
    void strengthIsZeroForPlainSnowAndFullForMediumAndHarsher() {
        assertEquals(0.0f, VolumeFog.strength(0.0f), 0.0001f);
        assertEquals(0.0f, VolumeFog.strength(-0.5f), 0.0001f);
        assertEquals(0.0f, VolumeFog.strength(Float.NaN), 0.0001f);
        assertEquals(0.5f, VolumeFog.strength(VolumeFog.FULL_STRENGTH_HARSHNESS * 0.5f), 0.0001f);
        assertEquals(1.0f, VolumeFog.strength(VolumeFog.FULL_STRENGTH_HARSHNESS), 0.0001f);
        assertEquals(1.0f, VolumeFog.strength(1.0f / 3.0f), 0.0001f);
        assertEquals(1.0f, VolumeFog.strength(1.0f), 0.0001f);
    }

    @Test
    void fogAmountIsSmoothstepBetweenNearAndFar() {
        assertEquals(0.0f, VolumeFog.fogAmount(0.0f, 1.0f, 16.0f), 0.0001f);
        assertEquals(0.0f, VolumeFog.fogAmount(1.0f, 1.0f, 16.0f), 0.0001f);
        assertEquals(0.5f, VolumeFog.fogAmount(8.5f, 1.0f, 16.0f), 0.0001f);
        assertEquals(1.0f, VolumeFog.fogAmount(16.0f, 1.0f, 16.0f), 0.0001f);
        assertEquals(1.0f, VolumeFog.fogAmount(100.0f, 1.0f, 16.0f), 0.0001f);
        assertEquals(0.0f, VolumeFog.fogAmount(Float.NaN, 1.0f, 16.0f), 0.0001f);
        assertEquals(0.0f, VolumeFog.fogAmount(5.0f, 20.0f, 10.0f), 0.0001f);
    }

    @Test
    void shellRadiiAreEvenlySpacedFromNearToFar() {
        float near = 1.0f;
        float far = 16.0f;
        float first = VolumeFog.shellRadius(1, VolumeFog.SHELL_COUNT, near, far);
        assertEquals(near + (far - near) / VolumeFog.SHELL_COUNT, first, 0.0001f);
        assertEquals(far, VolumeFog.shellRadius(VolumeFog.SHELL_COUNT, VolumeFog.SHELL_COUNT,
                near, far), 0.0001f);
        float previous = 0.0f;
        for (int i = 1; i <= VolumeFog.SHELL_COUNT; i++) {
            float radius = VolumeFog.shellRadius(i, VolumeFog.SHELL_COUNT, near, far);
            assertTrue(radius > previous, "shell radii must increase");
            assertTrue(radius >= near && radius <= far);
            previous = radius;
        }
    }

    @Test
    void shellAlphasMatchTheDesiredFogCurveAndOuterShellIsOpaque() {
        float near = 1.0f;
        float far = 16.0f;
        float[] alphas = VolumeFog.shellAlphas(near, far, 1.0f);
        assertEquals(VolumeFog.SHELL_COUNT, alphas.length);
        assertEquals(1.0f, alphas[alphas.length - 1], 0.0001f,
                "outer shell must be fully opaque in medium/heavy/blizzard");
        float transmittance = 1.0f;
        for (int i = 0; i < alphas.length; i++) {
            assertTrue(alphas[i] >= 0.0f && alphas[i] <= 1.0f);
            transmittance *= 1.0f - alphas[i];
            float radius = VolumeFog.shellRadius(i + 1, VolumeFog.SHELL_COUNT, near, far);
            float expectedOpacity = VolumeFog.fogAmount(radius, near, far);
            assertEquals(expectedOpacity, 1.0f - transmittance, 0.002f,
                    "cumulative shell opacity at shell " + (i + 1) + " must match fogAmount");
        }
        assertEquals(1.0f, 1.0f - transmittance, 0.0001f);
    }

    @Test
    void strengthScalesShellAlphasAndInvalidInputsAreSafe() {
        float[] half = VolumeFog.shellAlphas(1.0f, 16.0f, 0.5f);
        assertEquals(0.5f, half[half.length - 1], 0.0001f);
        for (float alpha : half) {
            assertTrue(alpha >= 0.0f && alpha <= 0.5f);
        }
        float[] zero = VolumeFog.shellAlphas(1.0f, 16.0f, 0.0f);
        float[] invalid = VolumeFog.shellAlphas(20.0f, 10.0f, 1.0f);
        float[] nanStrength = VolumeFog.shellAlphas(Float.NaN, 10.0f, 1.0f);
        for (int i = 0; i < VolumeFog.SHELL_COUNT; i++) {
            assertEquals(0.0f, zero[i], 0.0001f);
            assertEquals(0.0f, invalid[i], 0.0001f);
            assertEquals(0.0f, nanStrength[i], 0.0001f);
        }
    }
}
