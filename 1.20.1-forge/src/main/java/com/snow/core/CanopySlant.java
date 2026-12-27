package com.snow.core;

/**
 * Pure geometry for the slanted overhead snow canopy.
 *
 * <p>Earlier canopy versions drew horizontal sheets at every block layer, so snowflakes slid
 * only sideways across flat planes and read as "horizontal snow". The canopy layers are now
 * <b>slanted</b> instead: each layer is a plane whose height rises along its own wind direction
 * by {@link #SLOPE} (tan of {@link #SLANT_ANGLE_DEGREES}), anchored at the layer's usual
 * camera-relative height at the camera's X/Z column. Because the texture drifts along the wind
 * direction, flakes move down that slope: they fall diagonally through the air (horizontal drift
 * plus a downward vertical component) instead of moving horizontally. At the camera's vertical
 * column every layer keeps its block-layer offset; tilted in per-layer wind directions, the
 * stack becomes crossed diagonal snow sheets around the player rather than flat horizontal
 * planes.</p>
 */
public final class CanopySlant {
    /** Slope dy/d(horizontal) of every slanted canopy sheet: tan(24 degrees) ~= 0.445. */
    public static final float SLOPE = 0.445f;
    /** Angle of the canopy sheets from horizontal, in degrees (~24 degrees). */
    public static final float SLANT_ANGLE_DEGREES = 24.0f;

    /**
     * Height offset of the slanted sheet above its anchor plane at camera-relative horizontal
     * position {@code (x, z)}. {@code cosAngle}/{@code sinAngle} are the horizontal wind unit
     * vector; the sheet rises along +wind and therefore falls along the actual flake motion
     * (which is opposite the texture drift vector).
     */
    public static float planeY(float anchorRelativeY, float x, float z,
                               float cosAngle, float sinAngle) {
        return anchorRelativeY + SLOPE * (x * cosAngle + z * sinAngle);
    }

    /** Vertical distance a flake falls per horizontal block of drift along its slanted sheet. */
    public static float dropPerHorizontalBlock() {
        return SLOPE;
    }

    private CanopySlant() {
    }
}
