package com.snow.core;

/**
 * Pure celestial-sphere geometry for the Snow night sky and sun/moon positions.
 *
 * <p>The observer sits at a fixed northern-hemisphere latitude of
 * {@link #OBSERVER_LATITUDE_DEGREES} 45 degrees north (Minecraft world directions: +X east,
 * +Y up, +Z south, so north is -Z). The celestial sphere rotates about the north celestial
 * pole (altitude 45 degrees due north) once per sidereal day. Minecraft's 24000-tick day is
 * treated as one solar day: the sun's hour angle advances 360 degrees per 24000 ticks (with
 * dayTime 0 = 06:00 sunrise in the east, 6000 = noon, 12000 = 18:00 sunset in the west,
 * 18000 = midnight), while the star field uses the true sidereal rate
 * {@link #SIDEREAL_ROTATIONS_PER_SOLAR_DAY} = 1.0027379 rotations per solar day, so the
 * stars drift slowly against the sun exactly like the real sky. The sun is placed on the
 * celestial equator (equinox declination 0) so its rising/setting aligns with the Minecraft
 * clock; the star map itself is the real ICRF/J2000 sky (see {@code SnowSkyRenderer}).</p>
 *
 * <p>The star-map texture is NASA's Deep Star Maps 2020 plate carree map, centered at
 * 0h right ascension with RA increasing to the LEFT and declination +90 degrees at the top.
 * {@link #starDirectionFromUv(double, double, long, float)} encodes that exact mapping, so
 * the real Milky Way, Orion and the other constellations appear at their true relative
 * places and rise/set/turn correctly as the player looks around and time passes. Stars are
 * effectively at infinity, so moving the player causes no parallax - only camera rotation
 * (looking around) and the sidereal rotation change the view, as in real life.</p>
 */
public final class CelestialSky {
    /** Observer latitude in degrees north of the equator. */
    public static final double OBSERVER_LATITUDE_DEGREES = 45.0;
    /** Observer latitude in radians. */
    public static final double OBSERVER_LATITUDE_RADIANS = Math.toRadians(OBSERVER_LATITUDE_DEGREES);
    /** The sun is placed on the celestial equator (declination 0) to match the 24000-tick day. */
    public static final double SUN_DECLINATION_RADIANS = 0.0;
    /** Fixed right ascension of the sun (18h = 270 degrees); sets which stars are up at night. */
    public static final double SUN_RIGHT_ASCENSION_RADIANS = Math.toRadians(270.0);
    /** Real sidereal days per solar day: 1.0027379 (a sidereal day is 23h56m04s). */
    public static final double SIDEREAL_ROTATIONS_PER_SOLAR_DAY = 1.0027379;
    /** Minecraft ticks per day. */
    public static final double TICKS_PER_DAY = 24000.0;
    private static final double TWO_PI = Math.PI * 2.0;

    /**
     * Local solar time fraction in ticks [0, 24000): 0 = 06:00 sunrise, 6000 = noon,
     * 12000 = 18:00 sunset, 18000 = midnight. Negative dayTime is wrapped safely.
     */
    public static double solarTicks(long dayTime, float partialTick) {
        double ticks = (double) Math.floorMod(dayTime, 24000L) + (double) partialTick;
        ticks %= TICKS_PER_DAY;
        if (ticks < 0.0) {
            ticks += TICKS_PER_DAY;
        }
        return ticks;
    }

    /**
     * Solar hour angle in radians: -pi/2 at sunrise (dayTime 0), 0 at noon (6000), +pi/2 at
     * sunset (12000), pi at midnight (18000).
     */
    public static double solarHourAngleRadians(long dayTime, float partialTick) {
        double fraction = solarTicks(dayTime, partialTick) / TICKS_PER_DAY;
        return TWO_PI * (fraction - 0.25);
    }

    /**
     * Local sidereal angle (right ascension on the local meridian) in radians [0, 2pi). Uses
     * full dayTime (not modulo) so successive Minecraft days accumulate the true sidereal
     * drift of 360.9856 degrees per solar day, wrapping smoothly at the celestial seam.
     */
    public static double siderealAngleRadians(long dayTime, float partialTick) {
        double days = (double) dayTime / TICKS_PER_DAY + (double) partialTick / TICKS_PER_DAY;
        double angle = SUN_RIGHT_ASCENSION_RADIANS
                + TWO_PI * (days * SIDEREAL_ROTATIONS_PER_SOLAR_DAY - 0.25);
        return normalizeAngle(angle);
    }

    /** Normalizes an angle to [0, 2pi). */
    public static double normalizeAngle(double radians) {
        double angle = radians % TWO_PI;
        if (angle < 0.0) {
            angle += TWO_PI;
        }
        return angle;
    }

    /** Unit vector in the equatorial frame from right ascension and declination (radians). */
    public static double[] raDecToEquatorial(double rightAscensionRadians,
                                             double declinationRadians) {
        double cosDec = Math.cos(declinationRadians);
        return new double[]{
                cosDec * Math.cos(rightAscensionRadians),
                cosDec * Math.sin(rightAscensionRadians),
                Math.sin(declinationRadians)
        };
    }

    /**
     * Rotates an equatorial-frame vector into Minecraft world directions (+X east, +Y up,
     * +Z south) for a given local sidereal angle (right ascension on the meridian). The
     * celestial pole (equatorial +Z) maps to (0, sin(lat), -cos(lat)): altitude = latitude
     * due north (-Z). A star on the meridian has hour angle 0 and sits due south (+Z) at
     * altitude 90 - |lat - dec|.
     */
    public static double[] equatorialToWorld(double xEq, double yEq, double zEq,
                                             double localSiderealRadians) {
        double cosLat = Math.cos(OBSERVER_LATITUDE_RADIANS);
        double sinLat = Math.sin(OBSERVER_LATITUDE_RADIANS);
        double cosLst = Math.cos(localSiderealRadians);
        double sinLst = Math.sin(localSiderealRadians);
        double east = -xEq * sinLst + yEq * cosLst;
        double north = -sinLat * cosLst * xEq - sinLat * sinLst * yEq + cosLat * zEq;
        double up = cosLat * cosLst * xEq + cosLat * sinLst * yEq + sinLat * zEq;
        return new double[]{east, up, -north};
    }

    /** World direction of a celestial object with the given RA/Dec at a local sidereal angle. */
    public static double[] raDecToWorld(double rightAscensionRadians, double declinationRadians,
                                        double localSiderealRadians) {
        double[] equatorial = raDecToEquatorial(rightAscensionRadians, declinationRadians);
        return equatorialToWorld(equatorial[0], equatorial[1], equatorial[2], localSiderealRadians);
    }

    /** World direction of a star with the given RA/Dec at the current world time. */
    public static double[] starDirection(double rightAscensionRadians, double declinationRadians,
                                         long dayTime, float partialTick) {
        return raDecToWorld(rightAscensionRadians, declinationRadians,
                siderealAngleRadians(dayTime, partialTick));
    }

    /**
     * Equatorial-frame unit vector for a texel of NASA's equirectangular star map at texture
     * coordinates {@code u} (left 0 .. right 1) and {@code v} (top 0 .. bottom 1). NASA's
     * celestial map is centered at RA 0h and RA increases to the left, so
     * RA = (0.5 - u) * 2pi and Dec = (0.5 - v) * pi (north pole +pi/2 at the top).
     */
    public static double[] starEquatorialFromUv(double u, double v) {
        double rightAscension = (0.5 - u) * TWO_PI;
        double declination = (0.5 - v) * Math.PI;
        return raDecToEquatorial(rightAscension, declination);
    }

    /**
     * World direction for a texel of NASA's equirectangular star map at texture coordinates
     * {@code u} (left 0 .. right 1) and {@code v} (top 0 .. bottom 1).
     */
    public static double[] starDirectionFromUv(double u, double v,
                                               long dayTime, float partialTick) {
        double[] equatorial = starEquatorialFromUv(u, v);
        return equatorialToWorld(equatorial[0], equatorial[1], equatorial[2],
                siderealAngleRadians(dayTime, partialTick));
    }

    /**
     * World direction of the sun at the current world time. Solar hour angle advances one turn
     * per 24000 ticks: dayTime 0 rises in the east (+X), 6000 culminates due south (+Z) at
     * altitude 45 degrees, 12000 sets in the west (-X), 18000 is below the northern nadir.
     */
    public static double[] sunDirection(long dayTime, float partialTick) {
        double hourAngle = solarHourAngleRadians(dayTime, partialTick);
        double solarSidereal = SUN_RIGHT_ASCENSION_RADIANS + hourAngle;
        return raDecToWorld(SUN_RIGHT_ASCENSION_RADIANS, SUN_DECLINATION_RADIANS, solarSidereal);
    }

    /** World direction of the moon (opposite the sun: full moon at local midnight). */
    public static double[] moonDirection(long dayTime, float partialTick) {
        double[] sun = sunDirection(dayTime, partialTick);
        return new double[]{-sun[0], -sun[1], -sun[2]};
    }

    /** Sine of the sun's altitude: 1 at zenith, 0 at the horizon, -1 at nadir. */
    public static double sunAltitudeSin(long dayTime, float partialTick) {
        return sunDirection(dayTime, partialTick)[1];
    }

    /**
     * Daylight factor 0..1 from the sun altitude: 0 when the sun is more than ~7 degrees below
     * the horizon, 1 when it is above ~10 degrees, smooth civil twilight in between.
     */
    public static float daylight(long dayTime, float partialTick) {
        return smoothstep(-0.12, 0.18, sunAltitudeSin(dayTime, partialTick));
    }

    /**
     * Star visibility factor 0..1 from the sun altitude: 0 while the sun is above ~1 degree,
     * 1 once it is below ~10 degrees (astronomical darkness enough for the faint Milky Way).
     */
    public static float starVisibility(long dayTime, float partialTick) {
        return 1.0f - smoothstep(-0.18, 0.02, sunAltitudeSin(dayTime, partialTick));
    }

    private static float smoothstep(double edge0, double edge1, double x) {
        double t = (x - edge0) / (edge1 - edge0);
        if (t <= 0.0) {
            return 0.0f;
        }
        if (t >= 1.0) {
            return 1.0f;
        }
        return (float) (t * t * (3.0 - 2.0 * t));
    }

    private CelestialSky() {
    }
}
