package com.snow.core;

/**
 * Pure geometry/weight math for the 3D volumetric cloud slab (default cloud mode).
 *
 * <p>Each cloud compositing layer (or scud layer) becomes a thin 3D slab centered on its own
 * altitude: {@code sliceCount} cloud slices are spread across {@code thicknessBlocks} and the
 * {@code snow:clouds} fragment shader loops over them per pixel, compositing the soft vertical
 * opacity profile into one smooth volumetric cloud puff. A fine slice spacing gives real
 * depth/parallax without blocky vertical walls, and the bell-shaped per-slice weights
 * ({@code sin(pi * t)} normalized by {@link #weightNorm}) make the slab fade out smoothly at
 * its top and bottom instead of having hard slab faces.</p>
 *
 * <p>2D mode uses a single slice ({@code sliceCount = 1}, spacing 0, weight norm 1) at the
 * layer's own altitude, reproducing the flat multi-altitude cloud planes with the exact same
 * shader/textures.</p>
 */
public final class CloudVolume {
    /** Slices stacked inside one main cloud-deck compositing slab in 3D mode. */
    public static final int DECK_SLICES = 5;
    /** Vertical slab thickness in blocks for each main deck layer (16 blocks). */
    public static final float DECK_THICKNESS_BLOCKS = 16.0f;
    /** Slices stacked inside one low scud slab in 3D mode. */
    public static final int SCUD_SLICES = 4;
    /** Vertical slab thickness in blocks for each low scud layer (8 blocks). */
    public static final float SCUD_THICKNESS_BLOCKS = 8.0f;
    /**
     * Total optical-depth multiplier across a slab's slices: slightly above 1 so opaque cloud
     * cores become fully opaque while thin fringes stay soft (puffy volume rather than a
     * translucent flat sheet). Chosen together with the sin profile so the accumulated
     * opacity is smooth and never hard-edged.
     */
    public static final float DECK_WEIGHT_SCALE = 1.45f;
    public static final float SCUD_WEIGHT_SCALE = 1.25f;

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
     * Weight normalization factor for the shader: each slice alpha is multiplied by
     * {@code sin(pi * t) * weightNorm}, where {@code t = (index + 0.5) / sliceCount}. For a
     * single slice it is exactly 1.0 (sin(pi/2) = 1), so 2D mode matches the old flat alpha.
     */
    public static float weightNorm(int sliceCount, float weightScale) {
        if (sliceCount <= 1) {
            return 1.0f;
        }
        double sum = 0.0d;
        for (int i = 0; i < sliceCount; i++) {
            double t = ((double) i + 0.5d) / (double) sliceCount;
            sum += Math.sin(Math.PI * t);
        }
        return (float) ((double) weightScale / sum);
    }

    /** World altitude of slice {@code index} for a slab centered on {@code centerAltitude}. */
    public static float sliceAltitude(float centerAltitude, int index, int sliceCount,
                                      float sliceSpacing) {
        return centerAltitude
                + ((float) index + 0.5f - 0.5f * (float) sliceCount) * sliceSpacing;
    }

    /** Per-slice vertical brightness (bottom slightly shaded, top bright white). */
    public static float sliceShade(float t) {
        return 0.82f + 0.18f * t;
    }

    private CloudVolume() {
    }
}
