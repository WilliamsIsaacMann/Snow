package com.snow.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Pure tests for the 10-second render lag profiler aggregation and report formatting. */
public class FrameProfileTest {
    private static final long MILLIS = 1_000_000L;

    @Test
    void reportsPerStageTimingsFpsAndCloudTopStage() {
        FrameProfile profile = new FrameProfile();
        long now = 1_000_000_000L;
        for (int frame = 0; frame < 60; frame++) {
            profile.onFrameStart(now);
            profile.onFrameEnd(now, now + 4 * MILLIS);
            profile.record(FrameProfile.Stage.SKY, now + 100_000L, now + 1_100_000L);
            profile.record(FrameProfile.Stage.SKY_DOME, now + 100_000L, now + 600_000L);
            profile.record(FrameProfile.Stage.SKY_STARS, now + 600_000L, now + 800_000L);
            profile.record(FrameProfile.Stage.SKY_CELESTIAL, now + 800_000L, now + 1_100_000L);
            profile.record(FrameProfile.Stage.CLOUDS, now + 1_200_000L, now + 3_200_000L);
            profile.record(FrameProfile.Stage.CLOUD_DRAW, now + 1_500_000L, now + 2_800_000L);
            profile.record(FrameProfile.Stage.SNOW_WEATHER, now + 3_300_000L, now + 3_500_000L);
            profile.record(FrameProfile.Stage.FOG_VOLUME, now + 3_500_000L, now + 3_800_000L);
            profile.addCloudDeckDraw();
            profile.addCloudDrawCall();
            for (int shell = 0; shell < 32; shell++) {
                profile.addFogShell();
            }
            now += 16_666_667L;
        }
        String report = profile.formatReport(1.0d);
        assertTrue(report.contains("frames=60"), report);
        assertTrue(report.contains("avgFps=60.0"), report);
        assertTrue(report.contains("renderLevelAvg=4.000ms"), report);
        assertTrue(report.contains("sky=1.000ms"), report);
        assertTrue(report.contains("dome=0.500ms"), report);
        assertTrue(report.contains("stars=0.200ms"), report);
        assertTrue(report.contains("celestial=0.300ms"), report);
        assertTrue(report.contains("clouds=2.000ms"), report);
        assertTrue(report.contains("draw=1.300ms"), report);
        assertTrue(report.contains("snowWeather=0.200ms"), report);
        assertTrue(report.contains("fogVolume=0.300ms"), report);
        assertTrue(report.contains("other=0.500ms"), report);
        assertTrue(report.contains("top=clouds(2.000ms)"), report);
        assertTrue(report.contains("cloudDeckDraws=1.0"), report);
        assertTrue(report.contains("cloudDrawCalls=1.0"), report);
        assertTrue(report.contains("fogShells=32.0"), report);
        assertTrue(report.contains("outsideRenderLevel=12.67ms"), report);
    }

    @Test
    void windowWaitsTenSecondsThenReportsAndResets() {
        FrameProfile profile = new FrameProfile();
        long window = 10_000_000_000L;
        profile.onFrameStart(0L);
        profile.onFrameEnd(0L, 3 * MILLIS);
        profile.record(FrameProfile.Stage.CLOUDS, 0L, 2 * MILLIS);
        assertNull(profile.maybeReport(window - 1L, window),
                "must not log before the 10-second window elapses");
        assertTrue(profile.hasWindowStart());
        String report = profile.maybeReport(window, window);
        assertNotNull(report, "report after the 10-second window");
        assertTrue(report.contains("clouds=2.000ms"), report);
        assertTrue(report.contains("top=clouds(2.000ms)"), report);
        assertNull(profile.maybeReport(window, window),
                "window resets after reporting; next report needs another full window");
        assertTrue(!profile.hasWindowStart());
    }

    @Test
    void emptyWindowSkipsLogAndResets() {
        FrameProfile profile = new FrameProfile();
        long window = 10_000_000_000L;
        profile.onFrameStart(0L);
        // No matching onFrameEnd (e.g. frame aborted during load) -> no rendered frame.
        assertNull(profile.maybeReport(window, window));
        assertTrue(!profile.hasWindowStart());
    }

    @Test
    void otherAndOutsideRenderLevelAbsorbRemainingFrameTime() {
        FrameProfile profile = new FrameProfile();
        long start = 0L;
        for (int i = 0; i < 3; i++) {
            profile.onFrameStart(start);
            profile.onFrameEnd(start, start + 5 * MILLIS);
            profile.record(FrameProfile.Stage.SKY, start + 1 * MILLIS, start + 2 * MILLIS);
            profile.record(FrameProfile.Stage.CLOUDS, start + 2 * MILLIS, start + 3 * MILLIS);
            start += 20 * MILLIS;
        }
        String report = profile.formatReport(1.0d);
        // Measured stages = 2ms, renderLevel = 5ms -> other = 3ms dominates/top.
        assertTrue(report.contains("other=3.000ms"), report);
        assertTrue(report.contains("top=other(3.000ms)"), report);
        // Frame gap = 20ms, renderLevel = 5ms -> outside = 15ms.
        assertTrue(report.contains("outsideRenderLevel=15.00ms"), report);
    }
}
