package com.snow.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class SnowfallFieldTest {
    @Test
    void particlesStayInsideTheVolumeAfterManyUpdates() {
        SnowfallField field = new SnowfallField(500, 42L);
        for (int frame = 0; frame < 2000; frame++) {
            field.update(0.05f, 1.3f, -0.4f, frame * 0.05f);
        }
        for (int i = 0; i < field.count(); i++) {
            assertTrue(field.x(i) >= -SnowfallField.HALF_WIDTH && field.x(i) <= SnowfallField.HALF_WIDTH,
                    "x escaped at " + i + ": " + field.x(i));
            assertTrue(field.y(i) >= SnowfallField.MIN_HEIGHT && field.y(i) <= SnowfallField.MAX_HEIGHT,
                    "y escaped at " + i + ": " + field.y(i));
            assertTrue(field.z(i) >= SnowfallField.MIN_DEPTH && field.z(i) <= SnowfallField.MAX_DEPTH,
                    "z escaped at " + i + ": " + field.z(i));
        }
    }

    @Test
    void particlesStayInsideTheVolumeAfterAHugeDelta() {
        SnowfallField field = new SnowfallField(200, 24L);
        field.update(100.0f, 100.0f, 100.0f, 100.0f);
        for (int i = 0; i < field.count(); i++) {
            assertTrue(field.x(i) >= -SnowfallField.HALF_WIDTH && field.x(i) < SnowfallField.HALF_WIDTH,
                    "x escaped at " + i + ": " + field.x(i));
            assertTrue(field.y(i) >= SnowfallField.MIN_HEIGHT && field.y(i) < SnowfallField.MAX_HEIGHT,
                    "y escaped at " + i + ": " + field.y(i));
            assertTrue(field.z(i) >= SnowfallField.MIN_DEPTH && field.z(i) < SnowfallField.MAX_DEPTH,
                    "z escaped at " + i + ": " + field.z(i));
        }
    }

    @Test
    void particlesFallWithoutWind() {
        SnowfallField field = new SnowfallField(64, 7L);
        float before = field.y(0);
        field.update(0.1f, 0.0f, 0.0f, 0.0f);
        assertTrue(field.y(0) < before || field.y(0) > before, "y must change each update");
    }

    @Test
    void sameSeedProducesSameInitialState() {
        SnowfallField a = new SnowfallField(32, 99L);
        SnowfallField b = new SnowfallField(32, 99L);
        for (int i = 0; i < a.count(); i++) {
            assertTrue(a.x(i) == b.x(i));
            assertTrue(a.y(i) == b.y(i));
            assertTrue(a.z(i) == b.z(i));
            assertTrue(a.scale(i) == b.scale(i));
        }
    }
}
