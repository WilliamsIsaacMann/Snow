package com.snow.core;

import java.util.Locale;

/**
 * Pure, allocation-light aggregation of per-frame render timings for the Snow diagnostics
 * profiler. The client render thread records stage durations (nanoseconds) every frame; once
 * the configured window (10 seconds) has elapsed, {@link #maybeReport(long, long)} formats one
 * compact log line showing frame rate, frame gap, total {@code renderLevel} time and the share
 * of every Snow rendering stage (sky, clouds, snow weather, 3D fog volume) plus the remaining
 * rest of the frame and the time outside {@code renderLevel} (HUD/swap/GPU wait).
 *
 * <p>All methods are intended for the render thread; the class contains no Minecraft types so
 * the report formatting and averages are covered by plain JUnit tests on CI.</p>
 */
public final class FrameProfile {
    /** Every timed render stage; labels are the words printed in the lag profile line. */
    public enum Stage {
        SKY("sky"),
        SKY_DOME("sky.dome"),
        SKY_STARS("sky.stars"),
        SKY_CELESTIAL("sky.celestial"),
        CLOUDS("clouds"),
        CLOUD_DRAW("clouds.draw"),
        SNOW_WEATHER("snowWeather"),
        FOG_VOLUME("fogVolume");

        private final String label;

        Stage(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    private static final Stage[] TOP_LEVEL = {
            Stage.SKY, Stage.CLOUDS, Stage.SNOW_WEATHER, Stage.FOG_VOLUME
    };

    private final long[] totalNanos = new long[Stage.values().length];
    private final long[] maxNanos = new long[Stage.values().length];
    private final long[] callCounts = new long[Stage.values().length];

    private boolean windowStarted;
    private long windowStartNanos;
    private boolean hasLastFrame;
    private long lastFrameStartNanos;
    private long frameGapTotalNanos;
    private long frameGapMaxNanos;
    private long renderTotalNanos;
    private long renderMaxNanos;
    private long frames;
    private long cloudDeckDraws;
    private long cloudDrawCalls;
    private long fogShells;

    /** Called once at the start of every {@code LevelRenderer.renderLevel} call. */
    public void onFrameStart(long beginNanos) {
        if (!windowStarted) {
            windowStarted = true;
            windowStartNanos = beginNanos;
        }
        if (hasLastFrame && beginNanos >= lastFrameStartNanos) {
            long gap = beginNanos - lastFrameStartNanos;
            frameGapTotalNanos += gap;
            if (gap > frameGapMaxNanos) {
                frameGapMaxNanos = gap;
            }
        }
        lastFrameStartNanos = beginNanos;
        hasLastFrame = true;
    }

    /** Called once at the end of every {@code LevelRenderer.renderLevel} call. */
    public void onFrameEnd(long beginNanos, long endNanos) {
        long duration = Math.max(0L, endNanos - beginNanos);
        renderTotalNanos += duration;
        if (duration > renderMaxNanos) {
            renderMaxNanos = duration;
        }
        frames++;
    }

    /** Records one timed render stage (start/end are {@link System#nanoTime()} values). */
    public void record(Stage stage, long startNanos, long endNanos) {
        if (stage == null) {
            return;
        }
        long duration = Math.max(0L, endNanos - startNanos);
        int index = stage.ordinal();
        totalNanos[index] += duration;
        if (duration > maxNanos[index]) {
            maxNanos[index] = duration;
        }
        callCounts[index]++;
    }

    public void addCloudDeckDraw() {
        cloudDeckDraws++;
    }

    public void addCloudDrawCall() {
        cloudDrawCalls++;
    }

    public void addFogShell() {
        fogShells++;
    }

    public boolean hasWindowStart() {
        return windowStarted;
    }

    public long windowStartNanos() {
        return windowStartNanos;
    }

    /**
     * Returns a formatted report once at least {@code windowNanos} elapsed since the first frame
     * in this window, then resets all counters. Returns {@code null} while the window is still
     * open, or when the window elapsed without any rendered frame (e.g. the game was paused).
     */
    public String maybeReport(long nowNanos, long windowNanos) {
        if (!windowStarted) {
            return null;
        }
        long elapsed = nowNanos - windowStartNanos;
        if (elapsed < windowNanos) {
            return null;
        }
        if (frames <= 0L) {
            reset();
            return null;
        }
        double seconds = Math.max(0.001d, (double) elapsed / 1_000_000_000.0d);
        String report = formatReport(seconds);
        reset();
        return report;
    }

    /** Builds the report for the current window without resetting it (also used by tests). */
    public String formatReport(double windowSeconds) {
        double seconds = Math.max(0.001d, windowSeconds);
        double frameCount = Math.max(1.0d, (double) frames);
        long gaps = Math.max(1L, frames - 1L);
        double avgGapMs = (double) frameGapTotalNanos / (double) gaps / 1_000_000.0d;
        double maxGapMs = (double) frameGapMaxNanos / 1_000_000.0d;
        double avgFps = avgGapMs > 0.0d ? 1000.0d / avgGapMs : 0.0d;
        double renderAvg = (double) renderTotalNanos / frameCount / 1_000_000.0d;
        double renderMax = (double) renderMaxNanos / 1_000_000.0d;

        double sky = averageMilliseconds(Stage.SKY);
        double dome = averageMilliseconds(Stage.SKY_DOME);
        double stars = averageMilliseconds(Stage.SKY_STARS);
        double celestial = averageMilliseconds(Stage.SKY_CELESTIAL);
        double clouds = averageMilliseconds(Stage.CLOUDS);
        double cloudDraw = averageMilliseconds(Stage.CLOUD_DRAW);
        double weather = averageMilliseconds(Stage.SNOW_WEATHER);
        double fog = averageMilliseconds(Stage.FOG_VOLUME);
        double measured = sky + clouds + weather + fog;
        double other = Math.max(0.0d, renderAvg - measured);
        double outside = Math.max(0.0d, avgGapMs - renderAvg);

        Stage topStage = null;
        double topMillis = 0.0d;
        for (Stage stage : TOP_LEVEL) {
            double value = averageMilliseconds(stage);
            if (value > topMillis) {
                topStage = stage;
                topMillis = value;
            }
        }
        if (other > topMillis) {
            topStage = null;
            topMillis = other;
        }

        return String.format(Locale.ROOT,
                "window=%.1fs frames=%d avgFps=%.1f frameGapAvg=%.2fms frameGapMax=%.2fms | "
                        + "renderLevelAvg=%.3fms renderLevelMax=%.2fms (%.1f%% of gap) | "
                        + "sky=%.3fms (%.1f%%) [dome=%.3fms stars=%.3fms celestial=%.3fms] "
                        + "clouds=%.3fms (%.1f%%) [draw=%.3fms] "
                        + "snowWeather=%.3fms (%.1f%%) fogVolume=%.3fms (%.1f%%) "
                        + "other=%.3fms (%.1f%%) | outsideRenderLevel=%.2fms (%.1f%%) | "
                        + "top=%s(%.3fms) | perFrame: cloudDeckDraws=%.1f cloudDrawCalls=%.1f "
                        + "fogShells=%.1f",
                seconds, frames, avgFps, avgGapMs, maxGapMs,
                renderAvg, renderMax, sharePercent(renderAvg, avgGapMs),
                sky, sharePercent(sky, renderAvg), dome, stars, celestial,
                clouds, sharePercent(clouds, renderAvg), cloudDraw,
                weather, sharePercent(weather, renderAvg),
                fog, sharePercent(fog, renderAvg), other, sharePercent(other, renderAvg),
                outside, sharePercent(outside, avgGapMs),
                topStage == null ? "other" : topStage.label(), topMillis,
                (double) cloudDeckDraws / frameCount,
                (double) cloudDrawCalls / frameCount,
                (double) fogShells / frameCount);
    }

    /** Clears every frame/stage counter and closes the current reporting window. */
    public void reset() {
        for (int i = 0; i < totalNanos.length; i++) {
            totalNanos[i] = 0L;
            maxNanos[i] = 0L;
            callCounts[i] = 0L;
        }
        windowStarted = false;
        windowStartNanos = 0L;
        hasLastFrame = false;
        lastFrameStartNanos = 0L;
        frameGapTotalNanos = 0L;
        frameGapMaxNanos = 0L;
        renderTotalNanos = 0L;
        renderMaxNanos = 0L;
        frames = 0L;
        cloudDeckDraws = 0L;
        cloudDrawCalls = 0L;
        fogShells = 0L;
    }

    private double averageMilliseconds(Stage stage) {
        int index = stage.ordinal();
        double frameCount = Math.max(1.0d, (double) frames);
        return (double) totalNanos[index] / frameCount / 1_000_000.0d;
    }

    private static double sharePercent(double part, double total) {
        return total > 0.0d ? part / total * 100.0d : 0.0d;
    }
}
