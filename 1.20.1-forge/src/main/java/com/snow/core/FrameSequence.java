package com.snow.core;

/**
 * Maps elapsed time onto a looping frame index and defines which frames must
 * stay resident around the current one.
 */
public final class FrameSequence {
    private final int frameCount;
    private final float fps;

    public FrameSequence(int frameCount, float fps) {
        this.frameCount = Math.max(0, frameCount);
        this.fps = fps;
    }

    /** Current frame for a time in seconds, or -1 when there are no frames. */
    public int frameAt(double seconds) {
        if (this.frameCount == 0) {
            return -1;
        }
        long index = (long) Math.floor(Math.max(0.0, seconds) * this.fps);
        return (int) (index % this.frameCount);
    }

    public int frameCount() {
        return this.frameCount;
    }

    public float fps() {
        return this.fps;
    }

    /** Forward distance from {@code from} to {@code to} in the looping sequence. */
    public int forwardDistance(int from, int to) {
        if (this.frameCount == 0) {
            return 0;
        }
        return ((to - from) % this.frameCount + this.frameCount) % this.frameCount;
    }
}
