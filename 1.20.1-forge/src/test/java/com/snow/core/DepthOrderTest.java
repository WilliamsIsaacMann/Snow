package com.snow.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DepthOrderTest {
    @Test
    void ordersFarToNear() {
        DepthOrder sorter = new DepthOrder(8);
        float[] depths = {5.0f, 42.0f, 0.5f, 17.0f, 3.25f};
        int[] order = sorter.sort(depths, depths.length);
        assertEquals(1, order[0]);
        assertEquals(3, order[1]);
        assertEquals(0, order[2]);
        assertEquals(4, order[3]);
        assertEquals(2, order[4]);
    }

    @Test
    void onlyTheRequestedPrefixIsUsed() {
        DepthOrder sorter = new DepthOrder(8);
        float[] depths = {9.0f, 1.0f, 100.0f};
        int[] order = sorter.sort(depths, 2);
        assertEquals(0, order[0]);
        assertEquals(1, order[1]);
    }

    @Test
    void countBeyondCapacityIsClamped() {
        DepthOrder sorter = new DepthOrder(2);
        float[] depths = {1.0f, 2.0f, 3.0f};
        int[] order = sorter.sort(depths, 3);
        assertEquals(1, order[0]);
        assertEquals(0, order[1]);
    }
}
