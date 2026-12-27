package com.snow.core;

/**
 * Pure geometry for the slanted overhead snow canopy.
 *
 * <p>Earlier canopy versions drew horizontal sheets at every world block layer, so snowflakes
 * slid only sideways across flat planes and read as "horizontal snow". The canopy layers are
 * now <b>slanted</b> instead: every layer is a parallel world-anchored plane whose height rises
 * along one fixed horizontal slant direction by {@link #SLOPE} (tan of
 * {@link #SLANT_ANGLE_DEGREES}, 24 degrees). Because all layers share the same slant, they stay
 * exactly one vertical block apart in <b>every horizontal block column</b> of the world - the
 * same layered volume as the original horizontal sheets, just tilted uniformly across all
 * columns instead of a single slant near the camera.</p>
 *
 * <p>Per-layer texture drift headings vary around the downhill direction (within
 * {@link #MAX_WIND_OFFSET_DEGREES} of the slant azimuth); because flakes move opposite the
 * texture drift vector they always travel down the tilted sheet, falling diagonally with
 * different horizontal headings rather than rising or sliding flat.</p>
 */
public final class CanopySlant {
    /** Slope dy/d(horizontal) of every slanted canopy sheet: tan(24 degrees) ~= 0.445. */
    public static final float SLOPE = 0.445f;
    /** Angle of the canopy sheets from horizontal, in degrees (~24 degrees). */
    public static final float SLANT_ANGLE_DEGREES = 24.0f;
    /** Fixed world azimuth of the slant rise direction (45 degrees: world +X/+Z diagonal). */
    public static final float SLANT_AZIMUTH_RADIANS = (float) (Math.PI / 4.0d);
    /** Cosine of {@link #SLANT_AZIMUTH_RADIANS}. */
    public static final float SLANT_COS = (float) Math.cos(SLANT_AZIMUTH_RADIANS);
    /** Sine of {@link #SLANT_AZIMUTH_RADIANS}. */
    public static final float SLANT_SIN = (float) Math.sin(SLANT_AZIMUTH_RADIANS);
    /**
     * Maximum angular spread of per-layer drift headings around the slant azimuth: headings
     * stay within +/-70 degrees so every flake still moves downhill along the tilted sheet
     * while adjacent layers visibly drift in different directions.
     */
    public static final float MAX_WIND_OFFSET_DEGREES = 70.0f;
    /** {@link #MAX_WIND_OFFSET_DEGREES} in radians. */
    public static final float MAX_WIND_OFFSET_RADIANS = (float) Math.toRadians(MAX_WIND_OFFSET_DEGREES);

    /**
     * Height offset of a slanted sheet above its anchor plane at camera-relative horizontal
     * position {@code (x, z)}. The slant direction is the fixed world diagonal
     * ({@link #SLANT_COS}, {@link #SLANT_SIN}); adding 1 to the anchor always adds exactly 1
     * vertical block at every (x, z), so the parallel layers cover every block column evenly.
     */
    public static float planeY(float anchorRelativeY, float x, float z) {
        return anchorRelativeY + SLOPE * (x * SLANT_COS + z * SLANT_SIN);
    }

    /**
     * Per-layer texture drift heading (radians) for a 0..1 hash: spread across
     * +/-{@link #MAX_WIND_OFFSET_DEGREES} around the slant azimuth. The flake motion is opposite
     * this drift vector, so its dot product with the slant direction is always negative
     * (downhill) yet its horizontal heading varies from layer to layer.
     */
    public static float driftAngle(float hash01) {
        float clamped = Float.isFinite(hash01) ? Math.max(0.0f, Math.min(1.0f, hash01)) : 0.5f;
        return SLANT_AZIMUTH_RADIANS + (clamped * 2.0f - 1.0f) * MAX_WIND_OFFSET_RADIANS;
    }

    /**
     * Downhill vertical speed (-dy per horizontal block) of a flake drifting at
     * {@code driftAngle}: positive for every allowed heading, zero outside the spread.
     */
    public static float downhillDropPerBlock(float driftAngle) {
        return SLOPE * (float) Math.cos((double) (driftAngle - SLANT_AZIMUTH_RADIANS));
    }

    /** Vertical distance a flake falls per horizontal block along the pure slant direction. */
    public static float dropPerHorizontalBlock() {
        return SLOPE;
    }

    private CanopySlant() {
    }
}
