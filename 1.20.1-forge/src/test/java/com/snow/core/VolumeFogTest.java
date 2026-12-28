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
                "1/6 into the transition the volume must be only ~17% along the ramp, not full");
        assertEquals(1.0f / 3.0f, VolumeFog.strength(1.0f / 3.0f), 0.0001f);
        assertEquals(2.0f / 3.0f, VolumeFog.strength(2.0f / 3.0f), 0.0001f);
        assertEquals(1.0f, VolumeFog.strength(1.0f), 0.0001f);
        assertEquals(1.0f, VolumeFog.strength(5.0f), 0.0001f);
    }

    @Test
    void opacityGrowsFromSubtlePlainSnowVeilToTranslucentBlizzard() {
        assertEquals(VolumeFog.BASE_OPACITY, VolumeFog.opacity(0.0f, 1.0f), 0.0001f);
        assertEquals(0.10f, VolumeFog.BASE_OPACITY, 0.0001f);
        assertEquals(0.25f, VolumeFog.opacity(1.0f / 3.0f, 1.0f), 0.0001f);
        assertEquals(0.40f, VolumeFog.opacity(2.0f / 3.0f, 1.0f), 0.0001f);
        assertEquals(0.55f, VolumeFog.MAX_VOLUME_OPACITY, 0.0001f);
        assertEquals(0.55f, VolumeFog.opacity(1.0f, 1.0f), 0.0001f,
                "blizzard volume must stay translucent, never a solid opaque wall");
        assertEquals(0.55f, VolumeFog.opacity(3.0f, 1.0f), 0.0001f);
        // Clear weather (snowfall 0) has no volume fog; snow transitions fade it linearly.
        assertEquals(0.0f, VolumeFog.opacity(1.0f, 0.0f), 0.0001f);
        assertEquals(0.275f, VolumeFog.opacity(1.0f, 0.5f), 0.0001f);
        // NaN harshness clamps to plain snow (0) while snow still contributes its base veil.
        assertEquals(0.10f, VolumeFog.opacity(Float.NaN, 1.0f), 0.0001f);
        assertEquals(0.0f, VolumeFog.opacity(1.0f, Float.NaN), 0.0001f);
        assertEquals(0.0f, VolumeFog.opacity(1.0f, -2.0f), 0.0001f);
    }

    @Test
    void rawFogAmountFollowsBeerLambertExtinction() {
        float beta = WeatherFog.extinction(1.0f);
        assertEquals(0.0f, VolumeFog.rawFogAmount(0.0f, beta), 0.0001f);
        assertEquals(0.0f, VolumeFog.rawFogAmount(-3.0f, beta), 0.0001f);
        assertEquals((float) (1.0 - Math.exp(-beta * 6.0)), VolumeFog.rawFogAmount(6.0f, beta),
                0.0002f);
        assertEquals(1.0f, VolumeFog.rawFogAmount(Float.POSITIVE_INFINITY, beta), 0.0001f);
        assertEquals(0.0f, VolumeFog.rawFogAmount(Float.NaN, beta), 0.0001f);
        assertEquals(0.0f, VolumeFog.rawFogAmount(10.0f, 0.0f), 0.0001f);
        assertEquals(0.0f, VolumeFog.rawFogAmount(10.0f, Float.NaN), 0.0001f);
        assertTrue(VolumeFog.rawFogAmount(6.0f, beta) > VolumeFog.rawFogAmount(3.0f, beta));
    }

    @Test
    void shellRadiiAreEvenlySpacedFromNearToFar() {
        float near = 0.0f;
        float far = 24.0f;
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
    void shellAlphasMatchTheExponentialTranslucentFogCurve() {
        float near = 0.0f;
        float far = 24.0f;
        float extinction = WeatherFog.extinction(1.0f);
        float cap = VolumeFog.MAX_VOLUME_OPACITY;
        float[] alphas = VolumeFog.shellAlphas(near, far, extinction, cap);
        assertEquals(VolumeFog.SHELL_COUNT, alphas.length);
        float transmittance = 1.0f;
        for (int i = 0; i < alphas.length; i++) {
            assertTrue(alphas[i] >= 0.0f && alphas[i] <= 1.0f);
            transmittance *= 1.0f - alphas[i];
            float radius = VolumeFog.shellRadius(i + 1, VolumeFog.SHELL_COUNT, near, far);
            float expectedOpacity = cap * VolumeFog.rawFogAmount(radius, extinction);
            assertEquals(expectedOpacity, 1.0f - transmittance, 0.002f,
                    "cumulative shell opacity at shell " + (i + 1)
                            + " must match cap * raw exponential fog amount");
        }
        // At the Koschmieder visibility the raw fog amount is 98%, so the cumulative cap
        // reaches 55% * 0.98 = 53.9% and the sky keeps ~46% of its background.
        float expectedFinal = cap * (1.0f - (float) Math.exp(-WeatherFog.KOSCHMIEDER_CONSTANT));
        assertEquals(expectedFinal, 1.0f - transmittance, 0.003f);
        assertTrue(transmittance > 0.4f,
                "sky must keep at least ~45% of its background through the blizzard veil");
    }

    @Test
    void shellAlphasScaleWithCapAndInvalidInputsAreSafe() {
        float extinction = WeatherFog.extinction(2.0f / 3.0f);
        float[] half = VolumeFog.shellAlphas(0.0f, 88.0f, extinction, 0.275f);
        float[] zero = VolumeFog.shellAlphas(0.0f, 24.0f, extinction, 0.0f);
        float[] invalidRange = VolumeFog.shellAlphas(20.0f, 10.0f, extinction, 1.0f);
        float[] nanExtinction = VolumeFog.shellAlphas(0.0f, 24.0f, Float.NaN, 1.0f);
        float[] negativeExtinction = VolumeFog.shellAlphas(0.0f, 24.0f, -0.1f, 1.0f);
        for (int i = 0; i < VolumeFog.SHELL_COUNT; i++) {
            assertEquals(0.0f, zero[i], 0.0001f);
            assertEquals(0.0f, invalidRange[i], 0.0001f);
            assertEquals(0.0f, nanExtinction[i], 0.0001f);
            assertEquals(0.0f, negativeExtinction[i], 0.0001f);
        }
        // A smaller cap produces smaller cumulative opacity at every shell radius.
        float[] full = VolumeFog.shellAlphas(0.0f, 88.0f, extinction, 0.55f);
        float cumulativeHalf = 1.0f;
        float cumulativeFull = 1.0f;
        for (int i = 0; i < VolumeFog.SHELL_COUNT; i++) {
            cumulativeHalf *= 1.0f - half[i];
            cumulativeFull *= 1.0f - full[i];
            assertTrue(1.0f - cumulativeHalf <= 1.0f - cumulativeFull + 0.0001f,
                    "lower cap must never be more opaque than a higher cap");
        }
        assertEquals(0.275f * VolumeFog.rawFogAmount(88.0f, extinction),
                1.0f - cumulativeHalf, 0.002f);
    }
}
