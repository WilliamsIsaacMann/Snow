package com.snow.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VolumeFogTest {
    @Test
    void strengthBuildsLinearlyAcrossTheWholeTransition() {
        assertEquals(0.0f, VolumeFog.strength(0.0f), 0.0001f);
        assertEquals(0.0f, VolumeFog.strength(-0.5f), 0.0001f);
        assertEquals(0.0f, VolumeFog.strength(Float.NaN), 0.0001f);
        assertEquals(1.0f / 6.0f, VolumeFog.strength(1.0f / 6.0f), 0.0001f,
                "1/6 into the transition the volume must be only ~17% strength, not full");
        assertEquals(1.0f / 3.0f, VolumeFog.strength(1.0f / 3.0f), 0.0001f);
        assertEquals(2.0f / 3.0f, VolumeFog.strength(2.0f / 3.0f), 0.0001f);
        assertEquals(1.0f, VolumeFog.strength(1.0f), 0.0001f);
        assertEquals(1.0f, VolumeFog.strength(5.0f), 0.0001f);
    }

    @Test
    void opacityIsCappedAtTranslucentMaximum() {
        assertEquals(0.0f, VolumeFog.opacity(0.0f), 0.0001f);
        assertEquals(0.0f, VolumeFog.opacity(Float.NaN), 0.0001f);
        assertEquals(VolumeFog.MAX_VOLUME_OPACITY / 3.0f, VolumeFog.opacity(1.0f / 3.0f), 0.0001f);
        assertEquals(VolumeFog.MAX_VOLUME_OPACITY * 2.0f / 3.0f,
                VolumeFog.opacity(2.0f / 3.0f), 0.0001f);
        assertEquals(0.55f, VolumeFog.MAX_VOLUME_OPACITY, 0.0001f);
        assertEquals(0.55f, VolumeFog.opacity(1.0f), 0.0001f,
                "blizzard volume must stay translucent, never a solid opaque wall");
        assertEquals(0.55f, VolumeFog.opacity(3.0f), 0.0001f);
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
    void shellAlphasMatchTheDesiredTranslucentFogCurve() {
        float near = 1.0f;
        float far = 16.0f;
        float opacity = VolumeFog.MAX_VOLUME_OPACITY;
        float[] alphas = VolumeFog.shellAlphas(near, far, opacity);
        assertEquals(VolumeFog.SHELL_COUNT, alphas.length);
        float transmittance = 1.0f;
        for (int i = 0; i < alphas.length; i++) {
            assertTrue(alphas[i] >= 0.0f && alphas[i] <= 1.0f);
            transmittance *= 1.0f - alphas[i];
            float radius = VolumeFog.shellRadius(i + 1, VolumeFog.SHELL_COUNT, near, far);
            float expectedOpacity = opacity * VolumeFog.fogAmount(radius, near, far);
            assertEquals(expectedOpacity, 1.0f - transmittance, 0.002f,
                    "cumulative shell opacity at shell " + (i + 1)
                            + " must match opacity * fogAmount");
        }
        assertEquals(opacity, 1.0f - transmittance, 0.0001f,
                "total stacked opacity must equal the translucent blizzard cap");
        assertTrue(transmittance > 0.4f,
                "sky must keep at least ~45% of its background through the blizzard veil");
    }

    @Test
    void strengthScalesShellAlphasAndInvalidInputsAreSafe() {
        float[] half = VolumeFog.shellAlphas(1.0f, 16.0f, 0.5f);
        float transmittance = 1.0f;
        for (float alpha : half) {
            assertTrue(alpha >= 0.0f && alpha <= 1.0f);
            transmittance *= 1.0f - alpha;
        }
        assertEquals(0.5f, 1.0f - transmittance, 0.0001f,
                "total stacked opacity must equal the requested 50% strength");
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
