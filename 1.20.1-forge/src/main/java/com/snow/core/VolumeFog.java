package com.snow.core;

/**
 * Pure math for the camera-centered 3D volumetric weather fog rendered by
 * {@code com.snow.client.SnowFogVolumeRenderer}.
 *
 * <p>Instead of relying only on vanilla's distance fog on terrain, the Snow weather draws a
 * stack of concentric translucent sphere shells around the camera, each depth-tested against
 * the already rendered world. A pixel whose scene depth is farther than a shell receives that
 * shell's haze, covering ground, horizon, sky, clouds and snow particles in every direction.</p>
 *
 * <p>The radial opacity follows the same real-world exponential extinction as
 * {@link WeatherFog} (Koschmieder / Beer-Lambert): raw optical fog amount
 * {@code F(r) = 1 - exp(-beta * r)}, scaled by a translucent cap opacity. For shell radii
 * {@code r_i} evenly spaced from near to far the remaining transmittance after shell i must be
 * {@code T_i = 1 - cap * F(r_i)}; the per-shell alpha is therefore
 * {@code alpha_i = 1 - T_i / T_{i-1}}. The accumulated opacity at every shell radius equals
 * {@code cap * F(r)} exactly, so the volumetric haze thickens exponentially from the camera
 * and reaches the cap near the visibility distance (at the Koschmieder visibility 3.912/beta
 * the raw fog amount is 98%). All shells share the current atmospheric fog color, so
 * blending order does not change the result.</p>
 *
 * <p>The stack stays translucent in every weather: the cap grows linearly with harshness from
 * a subtle 10% light-snow veil (plain snow) through ~25% medium snow and ~40% heavy snow to
 * the accepted 55% blizzard cap, and scales with the snowfall amount so it fades to zero in
 * clear weather. The sky keeps its depth instead of snapping to an opaque white wall.</p>
 */
public final class VolumeFog {
    /** Number of nested translucent sphere shells. */
    public static final int SHELL_COUNT = 32;
    /** Subtle 10% volumetric haze for plain snow (light snow visibility veil). */
    public static final float BASE_OPACITY = 0.10f;
    /**
     * Soft maximum opacity of the volumetric fog stack in full blizzard: the outermost shell
     * stays translucent (never opaque), so the sky/air keeps depth. Medium/heavy/blizzard scale
     * linearly below this cap.
     */
    public static final float MAX_VOLUME_OPACITY = 0.55f;

    /**
     * Linear harshness progress 0..1 (0 = plain snow, 1 = blizzard), clamped afterwards.
     * Non-finite or negative input gives 0. Used for transition logging and tests.
     */
    public static float strength(float harshness) {
        if (!Float.isFinite(harshness) || harshness <= 0.0f) {
            return 0.0f;
        }
        return Math.min(1.0f, harshness);
    }

    /**
     * Overall opacity cap passed to the shell alpha calculation for a weather harshness and
     * snowfall amount: linear from {@link #BASE_OPACITY} (plain snow) up to
     * {@link #MAX_VOLUME_OPACITY} (blizzard), multiplied by the clamped snowfall factor
     * (0 in clear weather, 1 during snow, linear between). Plain snow is 10%, medium snow
     * 25%, heavy snow 40%, blizzard 55%.
     */
    public static float opacity(float harshness, float snowfall) {
        float h = strength(harshness);
        float snow = Float.isFinite(snowfall) ? Math.max(0.0f, Math.min(1.0f, snowfall)) : 0.0f;
        float cap = BASE_OPACITY + (MAX_VOLUME_OPACITY - BASE_OPACITY) * h;
        return cap * snow;
    }

    /** Convenience overload for settled snowing weather ({@code snowfall = 1}). */
    public static float opacity(float harshness) {
        return opacity(harshness, 1.0f);
    }

    /**
     * Raw exponential fog amount {@code 1 - exp(-extinction * distance)} at a distance.
     * Returns 0 for non-finite distance, non-positive distance, or non-positive/non-finite
     * extinction; +infinity distance gives 1.
     */
    public static float rawFogAmount(float distanceBlocks, float extinction) {
        if (Float.isNaN(distanceBlocks) || distanceBlocks <= 0.0f) {
            return 0.0f;
        }
        if (!Float.isFinite(extinction) || extinction <= 0.0f) {
            return 0.0f;
        }
        if (distanceBlocks == Float.POSITIVE_INFINITY) {
            return 1.0f;
        }
        return (float) (1.0 - Math.exp(-(double) extinction * (double) distanceBlocks));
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
     * Per-shell vertex alphas for {@link #SHELL_COUNT} shells over near..far using the
     * exponential extinction law. {@code extinction} is beta (1/blocks, see
     * {@link WeatherFog#extinction(float, float)}) and {@code capOpacity} is the overall
     * translucent cap (pass {@link #opacity(float, float)}). Each shell removes the exact
     * fraction needed so that the product of {@code (1 - alpha_i)} through shell i equals
     * {@code 1 - capOpacity * rawFogAmount(shellRadius(i), extinction)}. With a zero cap,
     * invalid range or non-positive extinction all alphas are 0.
     */
    public static float[] shellAlphas(float nearBlocks, float farBlocks, float extinction,
                                      float capOpacity) {
        int count = SHELL_COUNT;
        float[] alphas = new float[count];
        float cap = Float.isFinite(capOpacity)
                ? Math.max(0.0f, Math.min(1.0f, capOpacity)) : 0.0f;
        if (cap <= 0.0f || !Float.isFinite(nearBlocks) || !Float.isFinite(farBlocks)
                || farBlocks <= nearBlocks || !Float.isFinite(extinction) || extinction <= 0.0f) {
            return alphas;
        }
        float previousTransmittance = 1.0f;
        for (int i = 1; i <= count; i++) {
            float radius = shellRadius(i, count, nearBlocks, farBlocks);
            float transmittance = 1.0f - cap * rawFogAmount(radius, extinction);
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
