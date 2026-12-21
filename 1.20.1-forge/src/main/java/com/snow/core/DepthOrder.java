package com.snow.core;

import java.util.Arrays;

/**
 * Reusable far-to-near ordering for painter's-algorithm drawing.
 *
 * <p>Depth is positive and finite, so the raw IEEE bits of a float sort in the
 * same order as the value itself. Packing {@code (bits << 32) | index} into a
 * long and sorting ascending therefore sorts by depth, and walking the array
 * backwards yields far-to-near without boxing or per-frame allocation.</p>
 */
public final class DepthOrder {
    private final long[] packed;
    private final int[] order;

    public DepthOrder(int capacity) {
        this.packed = new long[capacity];
        this.order = new int[capacity];
    }

    /**
     * Returns indices ordered far to near.
     *
     * @param depths positive depths, at most capacity entries used
     * @param count  number of entries to order
     */
    public int[] sort(float[] depths, int count) {
        int n = Math.min(count, this.packed.length);
        for (int i = 0; i < n; i++) {
            this.packed[i] = ((long) Float.floatToRawIntBits(depths[i]) << 32) | (i & 0xFFFFFFFFL);
        }
        Arrays.sort(this.packed, 0, n);
        for (int i = 0; i < n; i++) {
            this.order[i] = (int) (this.packed[n - 1 - i] & 0xFFFFFFFFL);
        }
        return this.order;
    }
}
