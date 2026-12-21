package com.snow.client;

import net.minecraft.Util;

/**
 * Frame driver for the snowy menu background: converts wall-clock time into a
 * clamped delta so animation stays smooth and does not jump after the menu was
 * hidden for a while.
 */
public final class SnowMenuBackground {
    private static final float MAX_DELTA_SECONDS = 0.1f;
    private static final SnowSceneRenderer SCENE = new SnowSceneRenderer();

    private static long lastFrameMillis;

    public static void render() {
        long now = Util.getMillis();
        float deltaSeconds = lastFrameMillis == 0L
                ? 1.0f / 60.0f
                : Math.max(0.0f, Math.min((now - lastFrameMillis) / 1000.0f, MAX_DELTA_SECONDS));
        lastFrameMillis = now;
        SCENE.render(deltaSeconds);
    }

    private SnowMenuBackground() {
    }
}
