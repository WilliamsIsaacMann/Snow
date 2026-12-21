package com.snow.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FrameSequenceTest {
    @Test
    void emptySequenceHasNoFrame() {
        assertEquals(-1, new FrameSequence(0, 12.0f).frameAt(3.0));
    }

    @Test
    void frameAdvancesWithTime() {
        FrameSequence sequence = new FrameSequence(100, 10.0f);
        assertEquals(0, sequence.frameAt(0.0));
        assertEquals(0, sequence.frameAt(0.09));
        assertEquals(1, sequence.frameAt(0.1));
        assertEquals(99, sequence.frameAt(9.95));
    }

    @Test
    void sequenceLoops() {
        FrameSequence sequence = new FrameSequence(100, 10.0f);
        assertEquals(0, sequence.frameAt(10.0));
        assertEquals(5, sequence.frameAt(10.5));
    }

    @Test
    void negativeTimeIsClamped() {
        assertEquals(0, new FrameSequence(100, 10.0f).frameAt(-5.0));
    }

    @Test
    void forwardDistanceWraps() {
        FrameSequence sequence = new FrameSequence(10, 10.0f);
        assertEquals(3, sequence.forwardDistance(8, 1));
        assertEquals(0, sequence.forwardDistance(4, 4));
        assertEquals(7, sequence.forwardDistance(4, 1));
    }
}
