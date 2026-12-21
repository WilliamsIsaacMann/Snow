package com.snow.core;

/**
 * Analytic snow-covered ground: gentle frozen drifts with no features to focus
 * on. Pure math so it can be unit tested without launching the game.
 */
public final class TerrainField {
    private TerrainField() {
    }

    /** Ground height at a world position. */
    public static float height(float x, float z) {
        float h = 0.0f;
        h += 0.55f * (float) Math.sin(x * 0.16f + z * 0.05f);
        h += 0.35f * (float) Math.cos(z * 0.12f - x * 0.07f);
        h += 0.18f * (float) Math.sin(x * 0.53f + z * 0.31f);
        h += 0.45f * (float) Math.sin((x * x + z * z) * 0.0009f);
        return h;
    }

    /**
     * Light multiplier for a surface point: slopes tilted toward the viewer read
     * slightly brighter, slopes away slightly darker, so the white terrain keeps
     * visible shape.
     */
    public static float shade(float x, float z) {
        float h = height(x, z);
        float slopeX = height(x + 0.6f, z) - h;
        float slopeZ = height(x, z + 0.6f) - h;
        float tilt = slopeX * 0.30f + slopeZ * 0.18f;
        return 1.0f - Math.max(-0.22f, Math.min(0.22f, tilt));
    }
}
