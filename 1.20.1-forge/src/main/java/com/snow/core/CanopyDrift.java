package com.snow.core;

/**
 * Pure speed math for the overhead layered snow canopy. The previous canopy used a too-slow
 * base drift (0.0065 blocks/tick) with a 0.6..1.4x per-layer speed multiplier, so several layers
 * visibly crawled compared to vanilla snowfall.
 *
 * <p>Vanilla snow columns scroll the snow texture vertically at exactly 1/512 UV per tick
 * ({@code -((ticks & 0x1FF) + partial) / 512}), with V mapped at 0.25 UV per world block (one
 * 256-pixel texture repeat spans 4 blocks; see vanilla {@code renderSnowAndRain}). That is 0.5
 * texture pixels per tick, or 4 / 512 = **1/128 world blocks per tick**. The canopy's planar
 * world UVs use U = worldX (64-pixel texture across 1 block) and V = worldZ * 0.25 (256-pixel
 * texture across 4 blocks), so moving at 1/128 blocks/tick gives exactly 0.5 texture pixels per
 * tick on BOTH axes - the same animation speed as vanilla's vertical snow scroll. The canopy
 * now uses this exact speed for every layer and keeps its per-layer phase offsets and
 * full-circle random drift directions, reproducing vanilla's varied snow motion without any
 * slow layers.</p>
 */
public final class CanopyDrift {
    /** Texture U repeat per world block in the canopy's planar mapping. */
    public static final float U_SCALE = 1.0f;
    /** Texture V repeat per world block (vanilla 4:1 64x256 sheet aspect). */
    public static final float V_SCALE = 0.25f;
    /** Vanilla snow sheet dimensions in pixels. */
    public static final float TEXTURE_WIDTH_PIXELS = 64.0f;
    public static final float TEXTURE_HEIGHT_PIXELS = 256.0f;
    /** Vanilla snow vertical animation: one full V repeat every 512 ticks. */
    public static final float VANILLA_VERTICAL_SCROLL_UV_PER_TICK = 1.0f / 512.0f;
    /** Vanilla vertical scroll in texture pixels per tick (= 0.5 px/tick). */
    public static final float VANILLA_SCROLL_PIXELS_PER_TICK =
            VANILLA_VERTICAL_SCROLL_UV_PER_TICK * TEXTURE_HEIGHT_PIXELS;
    /**
     * World blocks per tick giving the exact vanilla vertical scroll pixel speed on the
     * canopy's U/V world mapping: 0.5 px/tick / (0.25 * 256 px/block) = 1/128 blocks/tick.
     */
    public static final float BLOCKS_PER_TICK = VANILLA_SCROLL_PIXELS_PER_TICK
            / (V_SCALE * TEXTURE_HEIGHT_PIXELS);

    /** Texture pixels per tick for a canopy layer moving along U at blocksPerTick. */
    public static float horizontalPixelsPerTick(float blocksPerTick) {
        return blocksPerTick * U_SCALE * TEXTURE_WIDTH_PIXELS;
    }

    /** Texture pixels per tick for a canopy layer moving along V at blocksPerTick. */
    public static float verticalPixelsPerTick(float blocksPerTick) {
        return blocksPerTick * V_SCALE * TEXTURE_HEIGHT_PIXELS;
    }

    /** World-block drift accumulated over the given virtual tick count. */
    public static double windBlocks(double virtualTicks) {
        return virtualTicks * (double) BLOCKS_PER_TICK;
    }

    private CanopyDrift() {
    }
}
