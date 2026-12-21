package com.snow.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MenuManifestTest {
    @Test
    void defaultManifestIsUnavailable() {
        assertFalse(new MenuManifest().isAvailable());
    }

    @Test
    void manifestWithFramesIsAvailable() {
        MenuManifest manifest = new MenuManifest();
        manifest.frameCount = 120;
        assertTrue(manifest.isAvailable());
    }

    @Test
    void framePathsAreZeroPadded() {
        MenuManifest manifest = new MenuManifest();
        manifest.frameCount = 120;
        assertEquals("textures/gui/menu/frame_0000.jpg", manifest.framePath(0));
        assertEquals("textures/gui/menu/frame_0007.jpg", manifest.framePath(7));
        assertEquals("textures/gui/menu/frame_0119.jpg", manifest.framePath(119));
    }
}
