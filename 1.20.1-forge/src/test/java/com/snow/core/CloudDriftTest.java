package com.snow.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CloudDriftTest {
    @Test
    void seedsOnFirstFrameInsteadOfMultiplyingWorldAgeBySpeed() {
        CloudDrift drift = new CloudDrift();
        // A real world's game time is huge; the old gameTime * speed formula would start the
        // cloud phase thousands of blocks away and race during every transition.
        assertEquals(0.0, drift.advance(1_000_000.0, 0.022f), 1e-9);
        assertEquals(0.0, drift.advance(1_000_000.0, 0.022f), 1e-9);
        assertEquals(0.022, drift.advance(1_000_001.0, 0.022f), 1e-6);
    }

    @Test
    void accumulatesSteadyTravelAtTheCurrentSpeed() {
        CloudDrift drift = new CloudDrift();
        drift.advance(100.0, 0.022f);
        assertEquals(0.22, drift.advance(110.0, 0.022f), 1e-6);
        assertEquals(0.44, drift.advance(120.0, 0.022f), 1e-6);
        assertEquals(0.44, drift.travelledBlocks(), 1e-6);
    }

    @Test
    void speedChangeOnlyChangesSlopeNeverPhase() {
        CloudDrift drift = new CloudDrift();
        drift.advance(0.0, 0.022f);
        // 5 normal 20-tick frames at plain-snow speed = 2.2 blocks.
        for (int frame = 1; frame <= 5; frame++) {
            drift.advance(frame * 20.0, 0.022f);
        }
        double before = drift.travelledBlocks();
        assertEquals(2.2, before, 1e-6);
        // A weather transition changes the speed to blizzard 0.038 blocks/tick without any
        // phase jump: the travel after 10 more ticks is exactly before + 0.38.
        double after = drift.advance(110.0, 0.038f);
        assertEquals(2.2 + 0.38, after, 1e-6);
        // Ramps inside a transition are likewise just summed slopes.
        double ramped = drift.advance(111.0, 0.030f);
        assertEquals(2.2 + 0.38 + 0.030, ramped, 1e-6);
    }

    @Test
    void clampsHitchesToAtMostOneSecondOfTicks() {
        CloudDrift drift = new CloudDrift();
        drift.advance(0.0, 0.05f);
        // Loading hitch / debug time jump of 500 ticks must not fling the clouds (max 20).
        assertEquals(CloudDrift.MAX_DELTA_TICKS * 0.05,
                drift.advance(500.0, 0.05f), 1e-6);
    }

    @Test
    void pausedFramesDoNotAdvanceAndNegativeDeltaReseedsWithoutJumpingBack() {
        CloudDrift drift = new CloudDrift();
        drift.advance(50.0, 0.03f);
        assertEquals(0.3, drift.advance(60.0, 0.03f), 1e-6);
        // Paused (same tick value): no change.
        assertEquals(0.3, drift.advance(60.0, 0.03f), 1e-6);
        // Tick counter restarted lower: reseed, keep accumulated phase.
        assertEquals(0.3, drift.advance(5.0, 0.03f), 1e-6);
        assertEquals(0.3 + 0.06, drift.advance(7.0, 0.03f), 1e-6);
    }

    @Test
    void invalidInputsAreSafeAndResetClearsState() {
        CloudDrift drift = new CloudDrift();
        assertEquals(0.0, drift.advance(Double.NaN, 0.05f), 1e-9);
        drift.advance(0.0, 0.05f);
        assertEquals(0.0, drift.advance(10.0, Float.NaN), 1e-9);
        assertEquals(0.0, drift.advance(20.0, -1.0f), 1e-9);
        assertEquals(0.5, drift.advance(30.0, 0.05f), 1e-6);
        drift.reset();
        assertEquals(0.0, drift.travelledBlocks(), 1e-9);
        assertEquals(0.0, drift.advance(1_000_000.0, 0.05f), 1e-9);
    }
}
