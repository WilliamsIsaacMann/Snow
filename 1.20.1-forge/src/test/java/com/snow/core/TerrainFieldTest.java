package com.snow.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TerrainFieldTest {
    @Test
    void heightIsFiniteAndBounded() {
        for (float x = -120.0f; x <= 120.0f; x += 7.5f) {
            for (float z = 1.0f; z <= 140.0f; z += 7.5f) {
                float h = TerrainField.height(x, z);
                assertTrue(Float.isFinite(h), "height must be finite at " + x + "," + z);
                assertTrue(h > -2.0f && h < 2.0f, "height must stay gentle at " + x + "," + z);
            }
        }
    }

    @Test
    void heightIsDeterministic() {
        assertEquals(TerrainField.height(3.25f, 17.5f), TerrainField.height(3.25f, 17.5f));
    }

    @Test
    void shadeStaysWithinConfiguredRange() {
        for (float x = -60.0f; x <= 60.0f; x += 3.7f) {
            for (float z = 2.0f; z <= 90.0f; z += 3.7f) {
                float shade = TerrainField.shade(x, z);
                assertTrue(shade >= 0.77f && shade <= 1.23f, "shade out of range: " + shade);
            }
        }
    }
}
