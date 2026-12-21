package com.snow.core;

import java.util.Random;

/**
 * Camera-relative snowfall: a fixed pool of flakes that fall, sway and wrap
 * inside a volume in front of the viewer. Positions are local to the camera so
 * the field stays dense no matter where the camera drifts.
 */
public final class SnowfallField {
    public static final float HALF_WIDTH = 28.0f;
    public static final float MIN_DEPTH = 2.0f;
    public static final float MAX_DEPTH = 80.0f;
    public static final float MIN_HEIGHT = 0.0f;
    public static final float MAX_HEIGHT = 26.0f;

    private final float[] x;
    private final float[] y;
    private final float[] z;
    private final float[] fallSpeed;
    private final float[] swayPhase;
    private final float[] swayAmplitude;
    private final float[] scale;

    public SnowfallField(int count, long seed) {
        Random random = new Random(seed);
        this.x = new float[count];
        this.y = new float[count];
        this.z = new float[count];
        this.fallSpeed = new float[count];
        this.swayPhase = new float[count];
        this.swayAmplitude = new float[count];
        this.scale = new float[count];
        for (int i = 0; i < count; i++) {
            this.x[i] = randomRange(random, -HALF_WIDTH, HALF_WIDTH);
            this.y[i] = randomRange(random, MIN_HEIGHT, MAX_HEIGHT);
            this.z[i] = randomRange(random, MIN_DEPTH, MAX_DEPTH);
            this.fallSpeed[i] = randomRange(random, 1.5f, 4.2f);
            this.swayPhase[i] = random.nextFloat() * (float) (Math.PI * 2.0);
            this.swayAmplitude[i] = randomRange(random, 0.15f, 0.65f);
            this.scale[i] = randomRange(random, 0.6f, 1.7f);
        }
    }

    /**
     * Moves every flake for one frame and wraps it back into the volume.
     *
     * @param dt          elapsed seconds since the previous update
     * @param windX       horizontal wind along world X
     * @param windZ       horizontal wind along world Z
     * @param timeSeconds scene time, used for the sway oscillation
     */
    public void update(float dt, float windX, float windZ, float timeSeconds) {
        for (int i = 0; i < this.x.length; i++) {
            this.y[i] -= this.fallSpeed[i] * dt;
            this.x[i] += (windX + (float) Math.sin(timeSeconds * 0.8f + this.swayPhase[i])
                    * this.swayAmplitude[i]) * dt;
            this.z[i] += windZ * dt;

            this.x[i] = wrap(this.x[i], -HALF_WIDTH, HALF_WIDTH);
            this.y[i] = wrap(this.y[i], MIN_HEIGHT, MAX_HEIGHT);
            this.z[i] = wrap(this.z[i], MIN_DEPTH, MAX_DEPTH);
        }
    }

    /**
     * Modulo wrap into {@code [min, max)}. Unlike a single add/subtract, it stays
     * correct even when one frame's displacement exceeds the whole volume.
     */
    private static float wrap(float value, float min, float max) {
        float range = max - min;
        return min + (((value - min) % range + range) % range);
    }

    public int count() {
        return this.x.length;
    }

    public float x(int index) {
        return this.x[index];
    }

    public float y(int index) {
        return this.y[index];
    }

    public float z(int index) {
        return this.z[index];
    }

    public float scale(int index) {
        return this.scale[index];
    }

    private static float randomRange(Random random, float min, float max) {
        return min + random.nextFloat() * (max - min);
    }
}
