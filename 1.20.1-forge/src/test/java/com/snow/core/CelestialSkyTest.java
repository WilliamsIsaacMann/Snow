package com.snow.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CelestialSkyTest {
    private static final float MIDNIGHT_TICKS = 18000.0f;
    private static final float NOON_TICKS = 6000.0f;

    @Test
    void northCelestialPoleStaysFixedAtLatitudeDueNorth() {
        double sinLat = Math.sin(CelestialSky.OBSERVER_LATITUDE_RADIANS);
        double cosLat = Math.cos(CelestialSky.OBSERVER_LATITUDE_RADIANS);
        for (long time : new long[]{0L, 6000L, 12000L, 18000L, 44444L}) {
            double[] pole = CelestialSky.raDecToWorld(0.0, Math.PI / 2.0,
                    CelestialSky.siderealAngleRadians(time, 0.0f));
            assertEquals(0.0, pole[0], 1e-6);
            assertEquals(sinLat, pole[1], 1e-6);
            assertEquals(-cosLat, pole[2], 1e-6);

            double[] poleFromMap = CelestialSky.starDirectionFromUv(0.31, 0.0, time, 0.0f);
            assertEquals(0.0, poleFromMap[0], 1e-6);
            assertEquals(sinLat, poleFromMap[1], 1e-6);
            assertEquals(-cosLat, poleFromMap[2], 1e-6);
        }
    }

    @Test
    void sunRisesEastCulminatesSouthAt45DegreesAndSetsWest() {
        double[] sunrise = CelestialSky.sunDirection(0L, 0.0f);
        assertEquals(1.0, sunrise[0], 1e-6);
        assertEquals(0.0, sunrise[1], 1e-6);
        assertEquals(0.0, sunrise[2], 1e-6);

        double[] noon = CelestialSky.sunDirection(6000L, 0.0f);
        assertEquals(0.0, noon[0], 1e-6);
        assertEquals(Math.sin(Math.toRadians(45.0)), noon[1], 1e-6);
        assertEquals(Math.cos(Math.toRadians(45.0)), noon[2], 1e-6,
                "at 45N an equinox sun culminates due south (+Z) at 45 degrees altitude");

        double[] sunset = CelestialSky.sunDirection(12000L, 0.0f);
        assertEquals(-1.0, sunset[0], 1e-6);
        assertEquals(0.0, sunset[1], 1e-6);
        assertEquals(0.0, sunset[2], 1e-6);

        double[] midnight = CelestialSky.sunDirection(18000L, 0.0f);
        assertEquals(0.0, midnight[0], 1e-6);
        assertTrue(midnight[1] < -0.70, "sun is below the horizon at midnight");
        assertTrue(midnight[2] < 0.0, "lower culmination is toward the north (-Z)");
        double[] moon = CelestialSky.moonDirection(18000L, 0.0f);
        assertEquals(-midnight[0], moon[0], 1e-9);
        assertEquals(-midnight[1], moon[1], 1e-9);
        assertEquals(-midnight[2], moon[2], 1e-9);
    }

    @Test
    void starsRotateWestwardAroundThePoleWithTime() {
        // RA 6h (90 degrees), Dec 0: near the meridian at midnight (dayTime 18000).
        double[] early = CelestialSky.starDirectionFromUv(0.25, 0.5, 15000L, 0.0f);
        double[] midnight = CelestialSky.starDirectionFromUv(0.25, 0.5, 18000L, 0.0f);
        double[] later = CelestialSky.starDirectionFromUv(0.25, 0.5, 24000L, 0.0f);

        assertTrue(early[0] > 0.4, "3h before transit the RA6h star is still in the east");
        assertTrue(midnight[0] > -0.05 && midnight[0] < 0.05, "transits near the meridian");
        assertEquals(0.7071, midnight[1], 0.03);
        assertTrue(midnight[2] > 0.65, "transits due south at ~45 degrees altitude");
        assertTrue(later[0] < -0.9, "6h after transit the star has set in the west");
        assertTrue(early[0] > midnight[0] && midnight[0] > later[0],
                "diurnal motion is east -> meridian -> west (x decreases)");
    }

    @Test
    void starMapOrientationMatchesNasaPlateCarreeMap() {
        // NASA map: centered at RA 0h, RA increases to the LEFT. u=0.25 -> RA +6h, Dec 0.
        double[] ra6h = CelestialSky.starDirectionFromUv(0.25, 0.5, 18000L, 0.0f);
        double[] direct = CelestialSky.starDirection(Math.PI / 2.0, 0.0, 18000L, 0.0f);
        for (int i = 0; i < 3; i++) {
            assertEquals(direct[i], ra6h[i], 1e-9);
        }
        // At noon (dayTime 6000) local sidereal time is ~18h (the sun's RA), so the u=0.75
        // (RA 18h) direction transits due south at 45N; u=0.5 (RA 0h) sets in the west.
        double[] ra18hNoon = CelestialSky.starDirectionFromUv(0.75, 0.5, 6000L, 0.0f);
        double[] direct18h = CelestialSky.starDirection(-Math.PI / 2.0, 0.0, 6000L, 0.0f);
        for (int i = 0; i < 3; i++) {
            assertEquals(direct18h[i], ra18hNoon[i], 1e-9);
        }
        assertTrue(ra18hNoon[2] > 0.65, "RA 18h transits due south at noon");
        assertTrue(ra18hNoon[1] > 0.65, "RA 18h reaches 45 degrees altitude at 45N");
        // RA 0h is 6h east of the noon meridian, so it rises in the east at noon; at midnight
        // it has just passed the meridian and sets in the west.
        double[] ra0hNoon = CelestialSky.starDirectionFromUv(0.5, 0.5, 6000L, 0.0f);
        assertTrue(ra0hNoon[0] > 0.8, "RA 0h rises in the east at noon");
        double[] ra0hNight = CelestialSky.starDirectionFromUv(0.5, 0.5, 18000L, 0.0f);
        assertTrue(ra0hNight[0] < -0.8, "RA 0h sets in the west at midnight");
        // At sunset (dayTime 12000) local sidereal time is ~0h: RA 0h is on the meridian.
        // v=0.25 -> Dec +45, which passes through the zenith at 45N; Dec -45 sits on the
        // southern horizon.
        double[] north = CelestialSky.starDirectionFromUv(0.5, 0.25, 12000L, 0.0f);
        double[] south = CelestialSky.starDirectionFromUv(0.5, 0.75, 12000L, 0.0f);
        assertTrue(north[1] > 0.9, "Dec +45 transit passes near the zenith at 45N");
        assertTrue(south[1] < 0.1, "southern Dec -45 barely rises / stays low at 45N");
        // Equatorial helper matches the spherical transform.
        double[] eq = CelestialSky.starEquatorialFromUv(0.75, 0.5);
        assertTrue(Math.abs(eq[0]) < 1e-9 && eq[1] < -0.999 && Math.abs(eq[2]) < 1e-9,
                "u=0.75, v=0.5 is RA -6h (18h), Dec 0 in the equatorial frame");
    }

    @Test
    void siderealRotationDriftsAgainstTheSunOverAFullDay() {
        double start = CelestialSky.siderealAngleRadians(0L, 0.0f);
        double nextDay = CelestialSky.siderealAngleRadians(24000L, 0.0f);
        double drift = CelestialSky.normalizeAngle(nextDay - start);
        double expectedDrift = 2.0 * Math.PI * (CelestialSky.SIDEREAL_ROTATIONS_PER_SOLAR_DAY - 1.0);
        assertEquals(expectedDrift, drift, 1e-6,
                "one solar day advances the star field by 0.9856 degrees (sidereal vs solar)");
        assertEquals(Math.PI, CelestialSky.normalizeAngle(start), 1e-6);
        assertEquals(Math.PI, CelestialSky.normalizeAngle(
                CelestialSky.siderealAngleRadians(0L, 0.0f)), 1e-6);
    }

    @Test
    void daylightAndStarVisibilityTrackTheSun() {
        assertEquals(1.0f, CelestialSky.daylight(6000L, 0.0f), 0.001f);
        assertEquals(0.0f, CelestialSky.daylight(18000L, 0.0f), 0.001f);
        assertEquals(0.0f, CelestialSky.starVisibility(6000L, 0.0f), 0.001f);
        assertEquals(1.0f, CelestialSky.starVisibility(18000L, 0.0f), 0.001f);
        assertTrue(CelestialSky.daylight(0L, 0.0f) > 0.2f
                && CelestialSky.daylight(0L, 0.0f) < 0.5f, "sunrise is partial daylight");
        assertTrue(CelestialSky.starVisibility(0L, 0.0f) < 0.1f,
                "stars are gone at exact sunrise");
        assertEquals(-Math.PI / 2.0, CelestialSky.solarHourAngleRadians(0L, 0.0f), 1e-9);
        assertEquals(0.0, CelestialSky.solarHourAngleRadians(6000L, 0.0f), 1e-9);
        assertEquals(Math.PI / 2.0, CelestialSky.solarHourAngleRadians(12000L, 0.0f), 1e-9);
        assertEquals(Math.PI, CelestialSky.solarHourAngleRadians(18000L, 0.0f), 1e-9);
    }
}
