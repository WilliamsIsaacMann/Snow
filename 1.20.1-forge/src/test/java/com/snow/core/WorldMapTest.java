package com.snow.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorldMapTest {
    private static final String SAMPLE = "{"
            + "\"originX\": 10, \"originZ\": -20, \"size\": 3, \"minHeight\": 60, \"maxHeight\": 65,"
            + "\"columns\": ["
            + "[[0, 255, 0, 0], [1, 0, 255, 0], [2, 0, 0, 255]],"
            + "[[3, 10, 20, 30], null, [5, 200, 200, 200]],"
            + "[[6, 1, 2, 3], [7, 4, 5, 6], [8, 300, -5, 128]]"
            + "]}";

    @Test
    void parsesColumnsAndLookups() {
        WorldMap map = WorldMap.fromJson(SAMPLE);
        assertEquals(3, map.size());
        assertEquals(10, map.originX());
        assertEquals(-20, map.originZ());
        assertEquals(60, map.minHeight());
        assertEquals(65, map.maxHeight());
        assertEquals(0, map.heightAt(0, 0));
        assertEquals(0xFF0000, map.colorAt(0, 0));
        assertEquals(3, map.heightAt(0, 1));
        assertEquals(0x0A141E, map.colorAt(0, 1));
        assertEquals(8, map.heightAt(2, 2));
        assertEquals(0xFF0080, map.colorAt(2, 2), "colours are clamped, not wrapped");
    }

    @Test
    void missingColumnsAreHoles() {
        WorldMap map = WorldMap.fromJson(SAMPLE);
        assertFalse(map.has(1, 1));
        assertEquals(0, map.heightAt(1, 1));
        assertTrue(map.has(2, 2));
    }

    @Test
    void outsideBoundsIsMissing() {
        WorldMap map = WorldMap.fromJson(SAMPLE);
        assertFalse(map.has(-1, 0));
        assertFalse(map.has(0, 3));
        assertFalse(map.has(3, 0));
    }

    @Test
    void shortRowsArePaddedWithHoles() {
        String json = "{\"size\": 3, \"columns\": [[[1, 1, 1, 1]]]}";
        WorldMap map = WorldMap.fromJson(json);
        assertEquals(1, map.size(), "size is capped by the available rows");
        assertTrue(map.has(0, 0));
        assertFalse(map.has(1, 0));
    }

    @Test
    void rejectsGarbage() {
        assertThrows(IllegalArgumentException.class, () -> WorldMap.fromJson("{}"));
        assertThrows(IllegalArgumentException.class, () -> WorldMap.fromJson("not json"));
        assertThrows(IllegalArgumentException.class, () -> WorldMap.fromJson("null"));
    }
}
