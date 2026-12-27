package com.snow.core;

/**
 * Pure math for the camera-centered 3D volumetric weather fog rendered by
 * {@code com.snow.client.SnowFogVolumeRenderer}.
 *
 * <p>Instead of relying only on vanilla's screen-distance fog on terrain, the Snow weather draws
 * a stack of concentric translucent white sphere shells around the camera, each depth-tested
 * against the already rendered world. A pixel whose scene depth is farther than a shell receives
 * that shell's white haze; an opaque outer shell at the effective visibility distance completes
 * the fog in every direction (ground, horizon, sky and snow particles), giving a real 3D
 * whiteout volume rather than a ground-only distance fade.</p>
 *
 * <p>For shell radii {@code r_i = near + (far - near) * i / SHELL_COUNT} the alpha of each shell
 * is chosen from the desired remaining transmittance {@code T_i = 1 - fogAmount(r_i)}:
 * {@code alpha_i = 1 - T_i / T_{i-1}}. With full weather strength the accumulated opacity at
 * every shell radius therefore equals the smoothstep fog curve used by the fog shader, and the
 * outermost shell (at {@code far}) is fully opaque. All shells are pure white, so blending order
 * does not change the result.</p>
 */
public final class VolumeFog {
    /** Number of nested sphere shells (including the opaque outer whiteout shell). */
    public static final int SHELL_COUNT = 32;
    /**
     * Harshness at which the 3D volume reaches full strength: plain snow (0) keeps its accepted
     * vanilla look, and the volume fades in smoothly over the first half of the transition to
     * medium snow (medium is harshness 1/3, so strength is 1 for medium, heavy and blizzard).
     */
    public static final float FULL_STRENGTH_HARSHNESS = 1.0f / 6.0f;

    /**
     * Overall opacity of the volumetric fog stack for a weather harshness 0..1: 0 at plain snow,
     * smoothstep up to 1 at {@link #FULL_STRENGTH_HARSHNESS}, clamped afterwards. Non-finite or
     * negative harshness gives 0.
     */
    public static float strength(float harshness) {
        if (!Float.isFinite(harshness) || harshness <= 0.0f) {
            return 0.0f;
        }
        float t = Math.min(1.0f, harshness / FULL_STRENGTH_HARSHNESS);
        return t * t * (3.0f - 2.0f * t);
    }

    /**
     * Desired fog amount at a camera distance for the sphere fog range near..far (same smoothstep
     * curve as {@code fog.glsl linear_fog}): 0 at or before near, 1 at or beyond far.
     */
    public static float fogAmount(float distanceBlocks, float nearBlocks, float farBlocks) {
        if (!Float.isFinite(distanceBlocks) || !Float.isFinite(nearBlocks)
                || !Float.isFinite(farBlocks) || farBlocks <= nearBlocks) {
            return 0.0f;
        }
        if (distanceBlocks <= nearBlocks) {
            return 0.0f;
        }
        if (distanceBlocks >= farBlocks) {
            return 1.0f;
        }
        float t = (distanceBlocks - nearBlocks) / (farBlocks - nearBlocks);
        t = Math.max(0.0f, Math.min(1.0f, t));
        return t * t * (3.0f - 2.0f * t);
    }

    /**
     * Radius of shell {@code index} (1-based, 1..count) evenly spaced from near to far.
     * Returns near for invalid indices/counts.
     */
    public static float shellRadius(int index, int count, float nearBlocks, float farBlocks) {
        if (!Float.isFinite(nearBlocks) || !Float.isFinite(farBlocks)
                || farBlocks <= nearBlocks || count <= 0) {
            return Float.isFinite(nearBlocks) ? nearBlocks : 0.0f;
        }
        if (index <= 1) {
            return nearBlocks + (farBlocks - nearBlocks) / (float) count;
        }
        if (index >= count) {
            return farBlocks;
        }
        return nearBlocks + (farBlocks - nearBlocks) * ((float) index / (float) count);
    }

    /**
     * Per-shell vertex alphas for {@link #SHELL_COUNT} shells over near..far, scaled by the
     * weather {@code strength} (clamped 0..1). With strength 1 the outer shell has alpha 1 and
     * the product of {@code (1 - alpha_i)} through shell i equals
     * {@code 1 - fogAmount(shellRadius(i))}; with strength 0 all alphas are 0.
     */
    public static float[] shellAlphas(float nearBlocks, float farBlocks, float strength) {
        int count = SHELL_COUNT;
        float[] alphas = new float[count];
        float s = Float.isFinite(strength) ? Math.max(0.0f, Math.min(1.0f, strength)) : 0.0f;
        if (s <= 0.0f || !Float.isFinite(nearBlocks) || !Float.isFinite(farBlocks)
                || farBlocks <= nearBlocks) {
            return alphas;
        }
        float previousTransmittance = 1.0f;
        for (int i = 1; i <= count; i++) {
            float radius = shellRadius(i, count, nearBlocks, farBlocks);
            float transmittance = 1.0f - fogAmount(radius, nearBlocks, farBlocks);
            float alpha;
            if (previousTransmittance <= 1.0e-6f) {
                alpha = 1.0f;
            } else {
                alpha = 1.0f - transmittance / previousTransmittance;
            }
            alpha = Math.max(0.0f, Math.min(1.0f, alpha));
            alphas[i - 1] = alpha * s;
            previousTransmittance = transmittance;
        }
        return alphas;
    }

    private VolumeFog() {
    }
}
