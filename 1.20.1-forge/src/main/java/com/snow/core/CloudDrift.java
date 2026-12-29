package com.snow.core;

/**
 * Phase-continuous wind travel accumulator for the Snow cloud decks.
 *
 * <p>The cloud drift used to be computed as {@code gameTimeTicks * driftBlocksPerTick(h)}:
 * because the world game time grows without bound, changing the drift speed during a 200-tick
 * weather transition (harshness 0 to 1) changed the cloud phase by {@code gameTime *
 * deltaDrift} - thousands of blocks in a real world - so the cloud deck visibly raced across
 * the sky during transitions and then suddenly stopped once the new speed settled. That is the
 * same absolute-tick-times-changing-coefficient bug that the snow columns had.</p>
 *
 * <p>This accumulator stores the total wind travel in blocks and only adds
 * {@code realTickDelta * currentBlocksPerTick} per frame. A weather transition now changes
 * only the slope of the travel curve, never its accumulated phase, so clouds keep moving at a
 * steady gentle pace through every transition and in a blizzard. Large frame gaps (loading
 * hitches, debug time jumps) are clamped to one second of ticks, a restarting tick counter
 * (negative delta) reseeds without jumping backwards, and paused frames (delta 0) freeze the
 * clouds. Pure Java so it is unit-tested without launching the game.</p>
 */
public final class CloudDrift {
    /** Maximum tick delta integrated in one frame (1 second), matching the virtual clock. */
    public static final double MAX_DELTA_TICKS = 20.0d;

    private double lastRealTicks = Double.NaN;
    private double travelledBlocks;

    /**
     * Advances and returns the accumulated wind travel in blocks for this frame.
     *
     * @param realTicks       current real time in ticks ({@code gameTime + partialTick})
     * @param blocksPerTick   current cloud drift speed in blocks per tick (non-negative)
     * @return accumulated wind travel in blocks since this accumulator was created/reset
     */
    public double advance(double realTicks, float blocksPerTick) {
        if (!Double.isFinite(realTicks)) {
            return this.travelledBlocks;
        }
        double rate = Float.isFinite(blocksPerTick) ? Math.max(0.0d, (double) blocksPerTick) : 0.0d;
        if (Double.isNaN(this.lastRealTicks)) {
            // First frame: seed the clock instead of multiplying the whole world age by the
            // current speed (which would make the initial cloud layout depend on world age).
            this.lastRealTicks = realTicks;
            return this.travelledBlocks;
        }
        double delta = realTicks - this.lastRealTicks;
        if (delta < 0.0d) {
            // LevelRenderer/world restarted: reseed the clock, keep the accumulated travel so
            // no visible jump occurs.
            this.lastRealTicks = realTicks;
            return this.travelledBlocks;
        }
        if (delta > 0.0d) {
            double clamped = Math.min(delta, MAX_DELTA_TICKS);
            this.travelledBlocks += clamped * rate;
            this.lastRealTicks = realTicks;
        }
        return this.travelledBlocks;
    }

    /** Total accumulated wind travel in blocks. */
    public double travelledBlocks() {
        return this.travelledBlocks;
    }

    /** Clears the accumulator (used on logout/world unload in tests and reset paths). */
    public void reset() {
        this.lastRealTicks = Double.NaN;
        this.travelledBlocks = 0.0d;
    }
}
