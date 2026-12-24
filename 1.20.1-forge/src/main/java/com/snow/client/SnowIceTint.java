package com.snow.client;

import com.snow.worldgen.SnowWorldConfig;

/**
 * Ice-white colour shift applied to every tinted block while a Snow-generated world is active.
 * Block tints multiply the texture colour, so this cools/blues every block instead of replacing
 * its own colours. The menu world and normal worlds never activate this (gated on
 * {@link com.snow.worldgen.SnowWorldRules#isActive()} in the mixin).
 */
public final class SnowIceTint {
    public static int apply(int color) {
        SnowWorldConfig config = SnowWorldConfig.get();
        int red = (color >> 16) & 0xFF;
        int green = (color >> 8) & 0xFF;
        int blue = color & 0xFF;
        red = clamp((int) Math.round(red * config.iceTintRed));
        green = clamp((int) Math.round(green * config.iceTintGreen));
        blue = clamp((int) Math.round(blue * config.iceTintBlue));
        return (red << 16) | (green << 8) | blue;
    }

    private static int clamp(int value) {
        return Math.max(0, Math.min(255, value));
    }

    private SnowIceTint() {
    }
}
