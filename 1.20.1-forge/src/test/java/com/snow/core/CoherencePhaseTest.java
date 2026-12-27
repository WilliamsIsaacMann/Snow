package com.snow.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CoherencePhaseTest {
    private static final double COEFF = 0.01d;

    @Test
    void noAccumulatedCoherenceKeepsVanillaCoefficient() {
        assertEquals(-1.7d, CoherencePhase.phaseContinuousGaussian(-1.7d, 0.30d, 12_000.0d, 0.0d));
        assertEquals(-1.7d, CoherencePhase.phaseContinuousGaussian(-1.7d, 0.30d, 0.0d, 50.0d));
    }

    @Test
    void transitionVelocityBlendsWithoutAbsoluteTickSpike() {
        double original = 0.9d;
        double uniform = 0.30d;
        double virtualTicks = 10_000.0d;
        double q = 0.0d;
        double previousPosition = virtualTicks * original * COEFF;
        int transitionTicks = 200;
        double speed = 1.2d;
        double dt = speed;
        double maxObservedVelocity = 0.0d;
        for (int step = 0; step < transitionTicks + 50; step++) {
            double coherence = Math.min(1.0d, (step + 1) / (double) transitionTicks);
            virtualTicks += dt;
            q += dt * coherence;
            double gaussian = CoherencePhase.phaseContinuousGaussian(
                    original, uniform, virtualTicks, q);
            double position = virtualTicks * gaussian * COEFF;
            double velocity = (position - previousPosition) / dt;
            double expected = (original + (uniform - original) * coherence) * COEFF;
            assertEquals(expected, velocity, 1e-9d);
            assertTrue(Math.abs(velocity) <= Math.max(Math.abs(original), Math.abs(uniform)) * COEFF + 1e-9d);
            maxObservedVelocity = Math.max(maxObservedVelocity, Math.abs(velocity));
            previousPosition = position;
        }
        // Old formula (virtualTicks * lerpedGaussian) produced velocity spikes of ~0.5+ UV per
        // tick at world age 10,000; a phase-continuous blend stays near vanilla's ~0.009 range.
        assertTrue(maxObservedVelocity < 0.012d);
    }

    @Test
    void coherenceJumpIsPhaseContinuousNotPhaseShift() {
        double original = -2.0d;
        double uniform = 0.30d;
        double virtualTicks = 20_000.0d;
        double before = virtualTicks * original * COEFF;
        // Coherence jumps straight to 1 (joining a settled blizzard): first virtual tick adds
        // one uniform step, not a ticks * (uniform - original) rewrite of the whole UV phase.
        double q = 1.0d;
        double afterGaussian = CoherencePhase.phaseContinuousGaussian(
                original, uniform, virtualTicks + 1.0d, q);
        double after = (virtualTicks + 1.0d) * afterGaussian * COEFF;
        double step = after - before;
        double expectedStep = (original + (uniform - original) * 1.0d) * COEFF;
        assertEquals(expectedStep, step, 1e-9d);
        assertTrue(Math.abs(step) < 0.01d);
    }

    @Test
    void roundTripBlizzardBackToSnowStaysContinuous() {
        double original = 0.7d;
        double uniform = -0.8d;
        double virtualTicks = 8_000.0d;
        double q = 0.0d;
        double previousPosition = virtualTicks * original * 0.001d;
        double dt = 1.0d;
        for (int step = 0; step < 400; step++) {
            double coherence;
            if (step < 200) {
                coherence = step / 200.0d;
            } else {
                coherence = 1.0d - (step - 200) / 200.0d;
            }
            virtualTicks += dt;
            q += dt * coherence;
            double gaussian = CoherencePhase.phaseContinuousGaussian(
                    original, uniform, virtualTicks, q);
            double position = virtualTicks * gaussian * 0.001d;
            double velocity = (position - previousPosition) / dt;
            double expected = (original + (uniform - original) * coherence) * 0.001d;
            assertEquals(expected, velocity, 1e-9d);
            previousPosition = position;
        }
    }
}
