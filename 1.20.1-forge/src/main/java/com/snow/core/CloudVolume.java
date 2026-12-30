package com.snow.core;

/**
 * Pure geometry/weight math for the 3D volumetric cloud slab (default cloud mode).
 *
 * <p>Each cloud compositing layer (or scud layer) becomes a real vertical volume slab centered
 * on its own altitude: {@code sliceCount} cloud slices are spread across {@code thicknessBlocks}
 * and the {@code snow:clouds} fragment shader loops over them per pixel, compositing the rounded
 * vertical opacity profile into one smooth volumetric cloud body. Round 25 makes the volume
 * unmistakable: deck slabs are 34 blocks thick with 8 slices (scud 12 blocks / 5 slices), the
 * per-slice weights use a broad square-root bell so outer slices contribute visible silhouette
 * mass, upper/lower slices are sheared downwind AND warped across the wind so they sample
 * different cloud structure instead of stacking an identical silhouette, and the outer-slice
 * edge thresholds carve variable-density overcast texture into rounded billowing lobes.</p>
 *
 * <p>2D mode uses a single slice ({@code sliceCount = 1}, spacing 0, weight norm 1, no shear,
 * warp, edge rounding or vertical shading) at the layer's own altitude, reproducing the flat
 * multi-altitude cloud planes with the exact same shader/textures.</p>
 */
public final class CloudVolume {
    /** Slices stacked inside one main cloud-deck compositing slab in 3D mode. */
    public static final int DECK_SLICES = 8;
    /** Vertical slab thickness in blocks for each main deck layer (34 blocks). */
    public static final float DECK_THICKNESS_BLOCKS = 34.0f;
    /** Slices stacked inside one low scud slab in 3D mode. */
    public static final int SCUD_SLICES = 5;
    /** Vertical slab thickness in blocks for each low scud layer (12 blocks). */
    public static final float SCUD_THICKNESS_BLOCKS = 12.0f;
    /**
     * Total optical-depth multiplier across a slab's slices: slightly above 1 so opaque cloud
     * cores become fully opaque while thin fringes stay soft (puffy volume rather than a
     * translucent flat sheet). Chosen together with the broad square-root bell profile so the
     * outer slices carry real silhouette mass and the accumulated opacity stays smooth.
     */
    public static final float DECK_WEIGHT_SCALE = 1.55f;
    public static final float SCUD_WEIGHT_SCALE = 1.45f;
    /**
     * Wind shear across a 3D slab: upper slices are shifted downwind relative to lower slices
     * by this many blocks, shearing the cloud profile instead of stacking identical silhouettes.
     * Zero in 2D mode (no shear on the flat plane).
     */
    public static final float DECK_SLICE_SHEAR_BLOCKS = 28.0f;
    public static final float SCUD_SLICE_SHEAR_BLOCKS = 12.0f;
    /**
     * Cross-wind slice warp: upper slices also slide sideways perpendicular to the wind by this
     * many blocks across the slab, so every altitude samples noticeably different cloud
     * structure (lumpy evolving sides and actual volume, not an extruded cutout). Zero in 2D.
     */
    public static final float DECK_SLICE_WARP_BLOCKS = 34.0f;
    public static final float SCUD_SLICE_WARP_BLOCKS = 14.0f;
    /** Rounded-volume edge thresholds (mirrored in clouds.fsh): minimal at slab center. */
    public static final float SLICE_EDGE_CENTER_THRESHOLD = 0.06f;
    public static final float SLICE_EDGE_OUTER_THRESHOLD_DELTA = 0.42f;
    /** Shader brightness range for the lowest to highest 3D slice (cool underside tint too). */
    public static final float SLICE_SHADE_BOTTOM = 0.78f;
    public static final float SLICE_SHADE_TOP = 1.00f;

    /** Number of slices for a cloud layer in the given mode. */
    public static int slices(CloudRenderMode mode, boolean scud) {
        if (mode != CloudRenderMode.THREE_D) {
            return 1;
        }
        return scud ? SCUD_SLICES : DECK_SLICES;
    }

    /** Slab thickness in blocks for a layer in the given mode (0 in 2D). */
    public static float thicknessBlocks(CloudRenderMode mode, boolean scud) {
        if (mode != CloudRenderMode.THREE_D) {
            return 0.0f;
        }
        return scud ? SCUD_THICKNESS_BLOCKS : DECK_THICKNESS_BLOCKS;
    }

    /** Distance between adjacent slices in blocks (0 for a single 2D slice). */
    public static float sliceSpacing(CloudRenderMode mode, boolean scud) {
        int count = slices(mode, scud);
        if (count <= 1) {
            return 0.0f;
        }
        return thicknessBlocks(mode, scud) / (float) count;
    }

    /**
     * Broad bell profile shared by the shader and weight normalization:
     * {@code sqrt(sin(pi * t))}. It rises smoothly to 1 at the slab center and gives the outer
     * slices much more weight than a plain sine bell so the cloud's top/bottom silhouette reads
     * as a real volume. For a single slice t = 0.5 it is exactly 1.
     */
    public static float sliceWeight(float t) {
        double sine = Math.sin(Math.PI * (double) t);
        return sine <= 0.0d ? 0.0f : (float) Math.sqrt(sine);
    }

    /**
     * Weight normalization factor for the shader: each slice alpha is multiplied by
     * {@code sqrt(sin(pi * t)) * weightNorm}, where {@code t = (index + 0.5) / sliceCount}.
     * For a single slice weightNorm is exactly 1.0, so 2D mode matches the old flat alpha.
     */
    public static float weightNorm(int sliceCount, float weightScale) {
        if (sliceCount <= 1) {
            return 1.0f;
        }
        double sum = 0.0d;
        for (int i = 0; i < sliceCount; i++) {
            double t = ((double) i + 0.5d) / (double) sliceCount;
            sum += Math.sqrt(Math.sin(Math.PI * t));
        }
        return (float) ((double) weightScale / sum);
    }

    /** World altitude of slice {@code index} for a slab centered on {@code centerAltitude}. */
    public static float sliceAltitude(float centerAltitude, int index, int sliceCount,
                                      float sliceSpacing) {
        return centerAltitude
                + ((float) index + 0.5f - 0.5f * (float) sliceCount) * sliceSpacing;
    }

    /**
     * Wind-shear offset in blocks applied to a slice across the slab thickness t in [0, 1]
     * (relative to the slab center). Zero in 2D mode, positive in 3D.
     */
    public static float sliceShearBlocks(CloudRenderMode mode, boolean scud) {
        if (mode != CloudRenderMode.THREE_D) {
            return 0.0f;
        }
        return scud ? SCUD_SLICE_SHEAR_BLOCKS : DECK_SLICE_SHEAR_BLOCKS;
    }

    /**
     * Cross-wind warp offset in blocks applied to a slice across the slab thickness t in [0, 1]
     * (relative to the slab center), perpendicular to the wind direction. Zero in 2D mode.
     */
    public static float sliceWarpBlocks(CloudRenderMode mode, boolean scud) {
        if (mode != CloudRenderMode.THREE_D) {
            return 0.0f;
        }
        return scud ? SCUD_SLICE_WARP_BLOCKS : DECK_SLICE_WARP_BLOCKS;
    }

    /**
     * Alpha threshold used to round the outer slices of a 3D cloud volume: center slices keep
     * the full soft texture alpha, the top/bottom slices shed their faintest fringes so the
     * silhouette bulges in the middle like a real billowing cloud (2D keeps exact texture
     * alpha and does not call this). Mirrored by clouds.fsh.
     */
    public static float sliceEdgeThreshold(float t) {
        float edge = Math.abs(2.0f * t - 1.0f);
        return SLICE_EDGE_CENTER_THRESHOLD + SLICE_EDGE_OUTER_THRESHOLD_DELTA * edge;
    }

    /** Per-slice vertical brightness (bottom slightly shaded, top bright white). */
    public static float sliceShade(float t) {
        return SLICE_SHADE_BOTTOM + (SLICE_SHADE_TOP - SLICE_SHADE_BOTTOM) * t;
    }

    private CloudVolume() {
    }
}
