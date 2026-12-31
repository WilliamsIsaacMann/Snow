package com.snow.core;

/**
 * Pure geometry and density math for the round-26 continuous 3D cloud volume (default cloud
 * mode), mirrored by {@code snow:clouds} ({@code clouds.fsh}).
 *
 * <p>Instead of stacking fixed-height cloud slabs, the whole sky between
 * {@link #DECK_MIN_ALTITUDE} and {@link #DECK_MAX_ALTITUDE} (158..298 blocks) is one continuous
 * raymarched cloud field. Every view ray is intersected with that altitude range and sampled
 * in {@link #VOLUME_STEPS} steps. The cloud texture's alpha and baked luminance decide how
 * much of the field exists at that horizontal location ({@link #shape(float, float)}): low
 * alpha/highlights stay a thin, light wispy veil near the middle altitudes, while dense bright
 * cloud cores grow into thick, heavy towers that extend both downward and upward
 * ({@link #baseAltitude}, {@link #thicknessBlocks}, {@link #topAltitude}). Height-dependent
 * wind shear and cross-wind warp sample different structure at every altitude, so the mass is
 * genuinely volumetric from below and from the side instead of reading as one flat layer.</p>
 *
 * <p>Each sample uses a smooth vertical density profile ({@link #verticalProfile}: soft
 * rounded bottom and top, dense core), Beer-Lambert extinction
 * ({@link #stepAlpha}), vertical cool-underside lighting ({@link #sliceShade}) and the cloud
 * color tint. Horizon haze is merged into the same single pass (no separate mask pass).
 * 2D mode stays the accepted flat planar sheets: the shader branches on {@code Volume3D < 0.5}
 * and never runs the volume raymarch.</p>
 */
public final class CloudVolume {
    /** Maximum raymarch samples per pixel for one 3D cloud volume (performance-bounded). */
    public static final int VOLUME_STEPS = 18;

    /** Continuous deck volume altitude span in world blocks (same sky-wide cloud field). */
    public static final float DECK_MIN_ALTITUDE = 158.0f;
    public static final float DECK_MAX_ALTITUDE = 298.0f;
    /** Low scud volume span (only in heavy snow / blizzard). */
    public static final float SCUD_MIN_ALTITUDE = 132.0f;
    public static final float SCUD_MAX_ALTITUDE = 210.0f;

    /** Texture alpha ramp that decides whether a location carries light cloud or heavy cloud. */
    public static final float SHAPE_ALPHA_LOW = 0.12f;
    public static final float SHAPE_ALPHA_HIGH = 0.88f;
    /** Baked cloud luminance ramp (shaded vs sunlit cloud body) driving vertical thickness. */
    public static final float RELIEF_LOW = 0.42f;
    public static final float RELIEF_HIGH = 0.95f;
    public static final float SHAPE_RELIEF_FLOOR = 0.55f;
    public static final float SHAPE_RELIEF_GAIN = 0.45f;

    /**
     * Vertical placement as fractions of the volume's altitude range:
     * {@code base = min + (BASE_FRACTION_HIGH - BASE_SHAPE_DROP_FRACTION * shape) * range}
     * ({@code base} drops as clouds get thicker, so thick towers grow downward as well as up)
     * and {@code thickness = (THICKNESS_MIN_FRACTION + THICKNESS_SHAPE_FRACTION * shape) * range}.
     * Thin wisps are ~24 blocks thick near 198..222; heavy cores are ~136 blocks thick spanning
     * about 161..297 on the deck range.
     */
    public static final float BASE_FRACTION_HIGH = 0.29f;
    public static final float BASE_SHAPE_DROP_FRACTION = 0.27f;
    public static final float THICKNESS_MIN_FRACTION = 0.17f;
    public static final float THICKNESS_SHAPE_FRACTION = 0.80f;

    /** Vertical density profile: soft bottom rise over 14% of thickness, fall from 58% to top. */
    public static final float PROFILE_BOTTOM_RISE = 0.14f;
    public static final float PROFILE_TOP_FALL_START = 0.58f;
    /** Extinction per block of cloud density (Beer-Lambert optical depth -> alpha). */
    public static final float EXTINCTION_PER_BLOCK = 0.06f;

    /** Vertical lighting: shaded cool underside -> bright white top. */
    public static final float SHADE_BOTTOM = 0.62f;
    public static final float SHADE_TOP = 1.00f;
    public static final float SHADE_RAMP = 1.15f;
    public static final float UNDERSIDE_TINT_R = 0.80f;
    public static final float UNDERSIDE_TINT_G = 0.86f;
    public static final float UNDERSIDE_TINT_B = 0.97f;

    /** Height-dependent UV shear/warp inside each volume (blocks across the full altitude span). */
    public static final float DECK_SHEAR_BLOCKS = 36.0f;
    public static final float DECK_WARP_BLOCKS = 40.0f;
    public static final float SCUD_SHEAR_BLOCKS = 20.0f;
    public static final float SCUD_WARP_BLOCKS = 22.0f;

    /** World-anchored texture tile sizes for the volume draws (blocks). */
    public static final float DECK_VOLUME_TILE_BLOCKS = 2000.0f;
    public static final float SCUD_VOLUME_TILE_BLOCKS = 900.0f;

    /** True when this mode uses the continuous raymarched volume instead of flat sheets. */
    public static boolean isThreeD(CloudRenderMode mode) {
        return mode == CloudRenderMode.THREE_D;
    }

    public static float minAltitude(CloudRenderMode mode, boolean scud) {
        if (!isThreeD(mode)) {
            return 0.0f;
        }
        return scud ? SCUD_MIN_ALTITUDE : DECK_MIN_ALTITUDE;
    }

    public static float maxAltitude(CloudRenderMode mode, boolean scud) {
        if (!isThreeD(mode)) {
            return 0.0f;
        }
        return scud ? SCUD_MAX_ALTITUDE : DECK_MAX_ALTITUDE;
    }

    public static float shearBlocks(CloudRenderMode mode, boolean scud) {
        if (!isThreeD(mode)) {
            return 0.0f;
        }
        return scud ? SCUD_SHEAR_BLOCKS : DECK_SHEAR_BLOCKS;
    }

    public static float warpBlocks(CloudRenderMode mode, boolean scud) {
        if (!isThreeD(mode)) {
            return 0.0f;
        }
        return scud ? SCUD_WARP_BLOCKS : DECK_WARP_BLOCKS;
    }

    public static float volumeTileBlocks(CloudRenderMode mode, boolean scud) {
        if (!isThreeD(mode)) {
            return 0.0f;
        }
        return scud ? SCUD_VOLUME_TILE_BLOCKS : DECK_VOLUME_TILE_BLOCKS;
    }

    /**
     * Local cloud shape in [0, 1]: texture alpha ramp times (floor + gain * luminance relief).
     * Zero means no cloud body at this horizontal location; small values are thin light cloud;
     * values near 1 are heavy, thick cloud towers.
     */
    public static float shape(float textureAlpha, float luminance) {
        float alpha = smoothstep(SHAPE_ALPHA_LOW, SHAPE_ALPHA_HIGH, clamp01(textureAlpha));
        float relief = smoothstep(RELIEF_LOW, RELIEF_HIGH, clamp01(luminance));
        return alpha * (SHAPE_RELIEF_FLOOR + SHAPE_RELIEF_GAIN * relief);
    }

    /** Bottom altitude of the local cloud body; thick clouds start lower. */
    public static float baseAltitude(float rangeMin, float rangeMax, float shape) {
        float range = Math.max(0.0f, rangeMax - rangeMin);
        float s = clamp01(shape);
        return rangeMin + (BASE_FRACTION_HIGH - BASE_SHAPE_DROP_FRACTION * s) * range;
    }

    /** Vertical thickness of the local cloud body; dense areas grow much taller than wisps. */
    public static float thicknessBlocks(float rangeMin, float rangeMax, float shape) {
        float range = Math.max(0.0f, rangeMax - rangeMin);
        float s = clamp01(shape);
        return (THICKNESS_MIN_FRACTION + THICKNESS_SHAPE_FRACTION * s) * range;
    }

    public static float topAltitude(float rangeMin, float rangeMax, float shape) {
        return baseAltitude(rangeMin, rangeMax, shape)
                + thicknessBlocks(rangeMin, rangeMax, shape);
    }

    /** Smooth vertical density profile: 0 outside, soft rounded edges, 1 in the core. */
    public static float verticalProfile(float heightFraction) {
        float h = clamp01(heightFraction);
        return smoothstep(0.0f, PROFILE_BOTTOM_RISE, h)
                * (1.0f - smoothstep(PROFILE_TOP_FALL_START, 1.0f, h));
    }

    /**
     * Beer-Lambert step opacity for one raymarch sample: texture alpha times local shape,
     * vertical profile, step length, extinction and the deck transition weight.
     */
    public static float stepAlpha(float textureAlpha, float shape, float profile,
                                  float stepLengthBlocks, float layerAlpha) {
        float density = clamp01(textureAlpha) * clamp01(shape) * clamp01(profile);
        float distance = Math.max(0.0f, stepLengthBlocks);
        float weight = clamp01(layerAlpha);
        double opticalDepth = (double) density * (double) distance
                * (double) EXTINCTION_PER_BLOCK * (double) weight;
        return (float) (1.0d - Math.exp(-opticalDepth));
    }

    /** Vertical brightness of a cloud sample (shaded bottom, bright top). */
    public static float sliceShade(float heightFraction) {
        float ramp = clamp01(heightFraction * SHADE_RAMP);
        return SHADE_BOTTOM + (SHADE_TOP - SHADE_BOTTOM) * ramp;
    }

    private static float smoothstep(float edge0, float edge1, float x) {
        if (edge1 <= edge0) {
            return x >= edge1 ? 1.0f : 0.0f;
        }
        float t = clamp01((x - edge0) / (edge1 - edge0));
        return t * t * (3.0f - 2.0f * t);
    }

    private static float clamp01(float value) {
        if (!Float.isFinite(value)) {
            return 0.0f;
        }
        return Math.max(0.0f, Math.min(1.0f, value));
    }

    private CloudVolume() {
    }
}
