package com.snow.core;

/**
 * Phase-continuous math for blending vanilla snow-column drift towards a uniform blizzard flow.
 *
 * <p>Vanilla snow columns compute their UV drift as {@code base + ticks * 0.01 * gaussian}
 * (horizontal) and {@code base + ticks * 0.001 * gaussian} (vertical), where {@code ticks} is the
 * absolute, ever-growing virtual weather tick count. If the gaussian coefficient itself is
 * interpolated with flow coherence, the UV shift is
 * {@code ticks * (uniform - original) * coherence} - at world age ~10,000 ticks moving coherence
 * from 0 to 1 slides every column through hundreds of texture repeats, which reads as an
 * explosive burst of speed until coherence settles (then normal speed returns).</p>
 *
 * <p>Instead, integrate coherence over virtual ticks: {@code Q = integral(coherence * dTicks)}.
 * Returning {@code original + (uniform - original) * Q / ticks} makes the rendered UV equal
 * {@code base + ticks * original + (uniform - original) * Q}, whose derivative with respect to
 * ticks is {@code original + (uniform - original) * coherence}: velocity blends smoothly from
 * the per-column random drift to the common blizzard drift, with no {@code ticks * dCoherence/dt}
 * term and therefore no phase jump or mid-transition speed spike.</p>
 */
public final class CoherencePhase {
    /**
     * Returns the effective per-column gaussian coefficient to hand back to vanilla's snow UV
     * formula at the given absolute virtual tick counter.
     *
     * @param original               vanilla's per-column random gaussian coefficient
     * @param uniform                target coefficient for the common blizzard flow direction
     * @param virtualTicks           absolute virtual weather ticks (the renderer's ticks + partial)
     * @param coherenceIntegralTicks integral of interpolated coherence over virtual ticks
     * @return phase-continuous coefficient (original when no coherence has been accumulated yet)
     */
    public static double phaseContinuousGaussian(double original, double uniform,
                                                 double virtualTicks,
                                                 double coherenceIntegralTicks) {
        if (!(virtualTicks > 0.0d) || !(coherenceIntegralTicks > 0.0d)) {
            return original;
        }
        double adjusted = original
                + (uniform - original) * (coherenceIntegralTicks / virtualTicks);
        return Double.isFinite(adjusted) ? adjusted : original;
    }

    private CoherencePhase() {
    }
}
