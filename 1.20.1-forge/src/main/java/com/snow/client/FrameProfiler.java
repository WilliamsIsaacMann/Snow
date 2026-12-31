package com.snow.client;

import com.mojang.logging.LogUtils;
import com.snow.core.FrameProfile;
import org.slf4j.Logger;

/**
 * Client render-thread lag profiler: every 10 seconds writes one compact {@code [snow] lag
 * profile ...} line to {@code latest.log} with per-frame FPS, frame gap, total
 * {@code renderLevel} cost and the average/max cost of every Snow render stage (sky dome,
 * stars, celestial billboards, clouds, vertical snow weather, 3D fog volume), plus the time
 * spent in the rest of {@code renderLevel} and outside it (HUD/swap/GPU wait).
 *
 * <p>Only {@link System#nanoTime()} reads and primitive increments run per frame; no objects
 * are allocated for the timing hooks. The heavy report formatting happens once per window.
 * The profiler is intentionally always-on (very low overhead) so a user-reported FPS problem
 * leaves decisive evidence in the next log without needing a restart or config change.</p>
 */
public final class FrameProfiler {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final long WINDOW_NANOS = 10_000_000_000L;
    private static final FrameProfile PROFILE = new FrameProfile();
    private static long currentFrameStart;
    private static boolean insideFrame;

    private FrameProfiler() {
    }

    /** Starts a timed stage; pass the return value to {@link #record(Stage, long)}. */
    public static long start() {
        return System.nanoTime();
    }

    /** Ends a timed stage and accumulates its duration in the current profiling window. */
    public static void record(FrameProfile.Stage stage, long startNanos) {
        PROFILE.record(stage, startNanos, System.nanoTime());
    }

    /** Marks the start of {@code LevelRenderer.renderLevel}; measures frame gap and total time. */
    public static void beginFrame() {
        long now = System.nanoTime();
        currentFrameStart = now;
        insideFrame = true;
        PROFILE.onFrameStart(now);
    }

    /**
     * Marks the end of {@code LevelRenderer.renderLevel} (after the 3D fog volume has drawn),
     * logs the report when the 10-second window elapsed, and starts the next window.
     */
    public static void endFrame() {
        long now = System.nanoTime();
        if (insideFrame) {
            PROFILE.onFrameEnd(currentFrameStart, now);
            insideFrame = false;
            currentFrameStart = 0L;
        }
        String report = PROFILE.maybeReport(now, WINDOW_NANOS);
        if (report != null) {
            String cloudMode;
            try {
                cloudMode = SnowClientConfig.cloudMode().name();
            } catch (Throwable failure) {
                cloudMode = "UNKNOWN";
            }
            LOGGER.info("[snow] lag profile: {} | cloudMode={}", report, cloudMode);
        }
    }

    public static void addCloudDeckDraw() {
        PROFILE.addCloudDeckDraw();
    }

    public static void addCloudDrawCall() {
        PROFILE.addCloudDrawCall();
    }

    public static void addFogShell() {
        PROFILE.addFogShell();
    }
}
