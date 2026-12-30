package com.snow.core;

import java.util.Locale;

/**
 * Player-selectable cloud render mode for Snow worlds (Video Settings toggle, persisted in
 * {@code config/snow-client.json} as {@code "cloudMode"}).
 *
 * <p>{@link #THREE_D} is the default: every cloud compositing layer is a true 3D volume slab
 * made of stacked cloud slices with soft vertical alpha profile, per-slice shading and
 * wind-shear offsets, rendered through the GPU {@code snow:clouds} shader. {@link #TWO_D}
 * keeps the previous flat multi-altitude 2D cloud planes. Both modes use the same smooth
 * realistic cloud sheets and the same weather blending/drift.</p>
 */
public enum CloudRenderMode {
    THREE_D("3D"),
    TWO_D("2D");

    /** New installs and existing configs without a valid value start in 3D. */
    public static final CloudRenderMode DEFAULT = THREE_D;

    private final String label;

    CloudRenderMode(String label) {
        this.label = label;
    }

    /** Short human label shown on the Video Settings button ("3D" / "2D"). */
    public String label() {
        return label;
    }

    /** The mode after pressing the toggle button. */
    public CloudRenderMode next() {
        return this == THREE_D ? TWO_D : THREE_D;
    }

    /**
     * Parses a config value. Anything null, blank, or unrecognized falls back to the 3D
     * default so a hand-edited or corrupted config never disables clouds or crashes.
     */
    public static CloudRenderMode parse(String raw) {
        if (raw == null) {
            return DEFAULT;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
        switch (normalized) {
            case "3D":
            case "THREE_D":
            case "3D_CLOUDS":
            case "VOLUMETRIC":
                return THREE_D;
            case "2D":
            case "TWO_D":
            case "2D_CLOUDS":
            case "PLANAR":
                return TWO_D;
            default:
                return DEFAULT;
        }
    }
}
