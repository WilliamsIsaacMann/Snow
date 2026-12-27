package com.snow.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CanopyDriftTest {
    @Test
    void vanillaVerticalScrollIsHalfTexturePixelPerTick() {
        assertEquals(0.5f, CanopyDrift.VANILLA_SCROLL_PIXELS_PER_TICK, 0.0001f);
        assertEquals(1.0f / 128.0f, CanopyDrift.BLOCKS_PER_TICK, 0.0000001f);
    }

    @Test
    void canopyBothAxesMatchVanillaVerticalAnimationSpeed() {
        assertEquals(CanopyDrift.VANILLA_SCROLL_PIXELS_PER_TICK,
                CanopyDrift.horizontalPixelsPerTick(CanopyDrift.BLOCKS_PER_TICK), 0.0001f);
        assertEquals(CanopyDrift.VANILLA_SCROLL_PIXELS_PER_TICK,
                CanopyDrift.verticalPixelsPerTick(CanopyDrift.BLOCKS_PER_TICK), 0.0001f);
    }

    @Test
    void worldUvMappingIsIsotropicAt64PixelsPerBlock() {
        assertEquals(64.0f, CanopyDrift.U_SCALE * CanopyDrift.TEXTURE_WIDTH_PIXELS, 0.0001f);
        assertEquals(64.0f, CanopyDrift.V_SCALE * CanopyDrift.TEXTURE_HEIGHT_PIXELS, 0.0001f);
    }

    @Test
    void driftAdvancesExactlyAtVanillaSpeed() {
        assertEquals(1.0, CanopyDrift.windBlocks(128.0), 0.000001);
        assertEquals(0.0, CanopyDrift.windBlocks(0.0), 0.000001);
        assertTrue(CanopyDrift.BLOCKS_PER_TICK > 0.0065f,
                "canopy speed must be faster than the old 0.0065 blocks/tick drift");
    }
}
