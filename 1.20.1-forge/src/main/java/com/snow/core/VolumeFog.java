package com.snow.core;

/**
 * Pure math for the camera-centered 3D volumetric weather fog rendered by
 * {@code com.snow.client.SnowFogVolumeRenderer}.
 *
 * <p>Instead of relying only on vanilla's screen-distance fog on terrain, the Snow weather draws
 * a stack of concentric translucent white sphere shells around the camera, each depth-tested
 * against the already rendered world. A pixel whose scene depth is farther than a shell receives
 * that shell's white haze, covering ground, horizon, sky and snow particles in every direction.
 * The stack is deliberately <b>translucent</b>: the outermost shell's opacity is capped at
 * {@link #MAX_VOLUME_OPACITY} (55%) in blizzard, so the sky gets a soft white veil instead of
 * turning into a sudden solid white wall, and the volume builds linearly across the whole
 * weather transition instead of popping in.</p>
 *
 * <p>For shell radii {@code r_i = near + (far - near) * i / SHELL_COUNT} the alpha of each shell
 * is chosen from the desired remaining transmittance {@code T_i = 1 - opacity * fogAmount(r_i)}:
 * {@code alpha_i = 1 - T_i / T_{i-1}}. The accumulated opacity at every shell radius therefore
 * equals {@code opacity * fogAmount(r)}: the smoothstep fog curve used by the fog shader scaled
 * by the weather opacity (0 in plain snow, up to {@link #MAX_VOLUME_OPACITY} in blizzard). All
 * shells are pure white, so blending order does not change the result.</p>
 */
public final class VolumeFog {
    /** Number of nested translucent sphere shells. */
    public static final int SHELL_COUNT = 32;
    /**
     * Soft maximum opacity of the volumetric fog stack in full blizzard: the outermost shell is
     * translucent (never opaque), so the sky/air keeps depth and the fog does not read as a solid
     * white wall enclosing the player. Medium/heavy/blizzard scale linearly below this cap.
     */
    public static final float MAX_VOLUME_OPACITY = 0.55f;

    /**
     * Volumetric fog strength for a weather harshness 0..1: linear (constant-rate) from 0 at
     * plain snow to 1 at blizzard, clamped afterwards. The volume therefore fades in evenly over
     * the whole weather transition instead of reaching full strength after the first 1/6 of the
     * transition and snapping an opaque shell over the sky while the fog planes are still far
     * away. Non-finite or negative harshness gives 0.
     */
    public static float strength(float harshness) {
        if (!Float.isFinite(harshness) || harshness <= 0.0f) {
            return 0.0f;
        }
        return Math.min(1.0f, harshness);
    }

    /**
     * Overall opacity passed to {@link #shellAlphas(float, float, float)} for a weather
     * harshness: linear {@link #strength(float)} scaled by {@link #MAX_VOLUME_OPACITY}, so plain
     * snow draws no shells, medium is ~18%, heavy ~37% and blizzard ~55% (never fully opaque).
     */
    public static float opacity(float harshness) {
        return strength(harshness) * MAX_VOLUME_OPACITY;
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
     * overall fog {@code strength} (clamped 0..1; pass {@link #opacity(float)} to keep the stack
     * translucent). Each shell removes the exact fraction needed so that the product of
     * {@code (1 - alpha_i)} through shell i equals
     * {@code 1 - strength * fogAmount(shellRadius(i))}; with strength 0 all alphas are 0.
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
            float transmittance = 1.0f - s * fogAmount(radius, nearBlocks, farBlocks);
            float alpha;
            if (previousTransmittance <= 1.0e-6f) {
                alpha = transmittance <= 1.0e-6f ? 1.0f : 0.0f;
            } else {
                alpha = 1.0f - transmittance / previousTransmittance;
            }
            alphas[i - 1] = Math.max(0.0f, Math.min(1.0f, alpha));
            previousTransmittance = transmittance;
        }
        return alphas;
    }

    private VolumeFog() {
    }
}
