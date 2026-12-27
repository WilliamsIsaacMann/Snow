package com.snow.worldgen;

import com.mojang.logging.LogUtils;
import com.snow.network.SnowWeatherNet;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import org.slf4j.Logger;

import java.util.Locale;

/**
 * Snow weather for Snow-generated worlds: it is always snowing, cycling through four weather
 * types:
 *
 * <ul>
 *   <li>{@link Kind#SNOW} - original vanilla snow rendering at original speed, <b>no</b> snow
 *       accumulation, baseline light haze.</li>
 *   <li>{@link Kind#MEDIUM_SNOW} - original vanilla snow texture at a slightly faster
 *       falling/animation speed, light snow accumulation every 40 ticks and a light fog.</li>
 *   <li>{@link Kind#HEAVY_SNOW} - modified, denser snow render (3x dense weather sheet),
 *       accumulation every 20 ticks and a clearly denser fog.</li>
 *   <li>{@link Kind#BLIZZARD} - denser still (6x weather sheet) with all snow columns and the
 *       layered snow volume flowing in the same direction, its own fast accumulation tier
 *       (every 10 ticks with {@code blizzardAccumulationAttemptsPerInterval}, default 4096
 *       attempts) and a very dense pure-white whiteout fog. Fog harshness rises from 0 (snow)
 *       through 1/3 (medium) and 2/3 (heavy) to 1 (blizzard); fixed real-world sight distances
 *       at the 1 block = 1 m scale are 220 m (medium, haze from 64 m), 88 m (heavy, haze from
 *       16 m) and 24 m (blizzard, haze from 2 m), with fog color always pure white (RGB 1,1,1)
 *       in every weather tier and at any world time. 24 m is well inside the NWS blizzard
 *       criterion of visibility below 1/4 mile (402 m). The client also draws a custom
 *       camera-centered 3D white fog shell volume around the player (ground, horizon and sky),
 *       translucent: linear with harshness and capped at 55% opacity in blizzard so the sky is
 *       a soft white veil rather than an instant opaque wall.
 *       Snow particles render strong pure white with a full-bright lightmap and stay fully
 *       opaque until 25% into the fog span, fading to transparent by 80% (blizzard 2..7.5
 *       opaque, gone 19.6 blocks) via {@code WeatherFog.snowflakeVisibility}.</li>
 * </ul>
 *
 * <p>No weather particles are spawned on the server: every weather type is rendered purely by
 * the snow-sheet renderer (vanilla columns plus a client-side overhead snow canopy that fills
 * the sky when looking up). Every change between weather types ramps linearly over
 * {@code weatherTransitionTicks} (default 200 ticks = 10 seconds, constant rate per tick like
 * vanilla rain/snow strength): the client interpolates speed, density (opaque base + extra-flake
 * overlay fade) and flow coherence, and the server interpolates the accumulation rate, so weather
 * transforms naturally without snapping or a mid-transition speed spike.</p>
 *
 * <p>Only rain (never thunder/lightning) is used so the cold biome renders it as snow. The snowy
 * state is re-asserted periodically if anything else clears it. Weather state and transition
 * duration are synced to clients by {@link SnowWeatherNet}.</p>
 */
public final class SnowWeather {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int WEATHER_LOCK_TICKS = 1_000_000;
    private static final int REASSERT_INTERVAL_TICKS = 40;

    /** The four Snow weather types, in cycle order. */
    public enum Kind {
        SNOW("snow", 1.0f, 1.0f, 0.0f, 0.0f),
        MEDIUM_SNOW("medium snow", 1.05f, 1.0f, 0.0f, 1.0f / 3.0f),
        HEAVY_SNOW("heavy snow", 1.1f, 3.0f, 0.0f, 2.0f / 3.0f),
        BLIZZARD("blizzard", 1.2f, 6.0f, 1.0f, 1.0f);

        private final String displayName;
        private final float speedMultiplier;
        private final float density;
        private final float flowCoherence;
        private final float fogHarshness;

        Kind(String displayName, float speedMultiplier, float density, float flowCoherence,
             float fogHarshness) {
            this.displayName = displayName;
            this.speedMultiplier = speedMultiplier;
            this.density = density;
            this.flowCoherence = flowCoherence;
            this.fogHarshness = fogHarshness;
        }

        public String displayName() {
            return this.displayName;
        }

        /** Faster snow falling/animation speed multiplier applied client-side to vanilla snow. */
        public float speedMultiplier() {
            return this.speedMultiplier;
        }

        /**
         * Relative flake density of the snow weather sheet: 1 = vanilla, 3 = heavy dense sheet,
         * 6 = blizzard dense sheet. Interpolated smoothly during transitions.
         */
        public float density() {
            return this.density;
        }

        /**
         * 0 = vanilla per-column random snow flow; 1 = every snow column animates in the same
         * flow direction (blizzard). Interpolated smoothly during transitions.
         */
        public float flowCoherence() {
            return this.flowCoherence;
        }

        /**
         * Fog harshness 0..1 interpolated smoothly in weather transitions: 0 = light snow
         * haze, 1/3 = medium snow, 2/3 = heavy snow, 1 = blizzard whiteout. The client turns
         * this into fixed near/far fog distances and the matching snowflake fog fade
         * ({@code com.snow.core.WeatherFog}).
         */
        public float fogHarshness() {
            return this.fogHarshness;
        }

        /** Plain snow never accumulates steadily; the other types do. */
        public boolean accumulates() {
            return this != SNOW;
        }

        public Kind next() {
            Kind[] values = values();
            return values[(ordinal() + 1) % values.length];
        }

        public static Kind parse(String input) {
            if (input == null) {
                return null;
            }
            String normalized = input.toLowerCase(Locale.ROOT).replace(' ', '_');
            return switch (normalized) {
                case "snow" -> SNOW;
                case "medium", "medium_snow", "mediumsnow" -> MEDIUM_SNOW;
                case "heavy", "heavy_snow", "heavysnow" -> HEAVY_SNOW;
                case "blizzard" -> BLIZZARD;
                default -> null;
            };
        }
    }

    private static Kind current = Kind.SNOW;
    private static boolean started;
    private static long nextSwitchAtTick;
    private static long lastReassertTick = Long.MIN_VALUE;
    private static int phaseAgeTicks;

    // Smooth transition state. The server interpolates the accumulation rate over the same
    // transition duration the client interpolates its visual parameters over.
    private static long transitionStartTick;
    private static long transitionEndTick;
    private static boolean transitionLogged = true;
    private static double accumulationRateFrom;
    private static double accumulationRateTo;
    private static double accumulationCredit;
    private static final int MAX_ATTEMPTS_PER_TICK = 1024;

    public static Kind current() {
        return current;
    }

    public static boolean isStarted() {
        return started;
    }

    public static void reset() {
        current = Kind.SNOW;
        started = false;
        nextSwitchAtTick = 0L;
        lastReassertTick = Long.MIN_VALUE;
        phaseAgeTicks = 0;
        transitionStartTick = 0L;
        transitionEndTick = 0L;
        transitionLogged = true;
        accumulationRateFrom = 0.0;
        accumulationRateTo = 0.0;
        accumulationCredit = 0.0;
    }

    /**
     * Called on server start: force snowfall and begin the weather cycle at plain
     * {@link Kind#SNOW} with no transition. A player joining later receives a sync packet with
     * the remaining transition time from {@link #playerJoined(ServerLevel, ServerPlayer)}.
     */
    public static void begin(ServerLevel overworld, String reason) {
        try {
            SnowWorldConfig config = SnowWorldConfig.get();
            long now = overworld.getGameTime();
            overworld.setWeatherParameters(0, WEATHER_LOCK_TICKS, true, false);
            lastReassertTick = now;
            if (!started) {
                started = true;
                current = Kind.SNOW;
                phaseAgeTicks = 0;
                accumulationRateFrom = 0.0;
                accumulationRateTo = accumulationRate(Kind.SNOW, config);
                accumulationCredit = 0.0;
                transitionStartTick = now;
                transitionEndTick = now;
                transitionLogged = true;
                long duration = duration(config, current, overworld.random);
                nextSwitchAtTick = now + duration;
                LOGGER.info("[snow] snowfall forced on (rain=true, thunder=false) starting weather=snow "
                        + "duration={} ticks reason={}", duration, reason);
                SnowWeatherNet.broadcast(overworld, current, 0);
            } else {
                int remaining = remainingTransitionTicks(now);
                LOGGER.info("[snow] snowfall re-forced for existing weather={} phaseAge={} ticks "
                        + "transitionRemaining={} ticks reason={}",
                        current.displayName(), phaseAgeTicks, remaining, reason);
                SnowWeatherNet.broadcast(overworld, current, remaining);
            }
        } catch (Throwable failure) {
            LOGGER.error("[snow] failed to start snowfall", failure);
        }
    }

    /** Called when a player joins: force weather and sync the current state to that player. */
    public static void playerJoined(ServerLevel overworld, ServerPlayer player) {
        try {
            if (!started) {
                begin(overworld, "player joined before weather started");
            }
            long now = overworld.getGameTime();
            overworld.setWeatherParameters(0, WEATHER_LOCK_TICKS, true, false);
            lastReassertTick = now;
            int remaining = remainingTransitionTicks(now);
            SnowWeatherNet.send(player, current, remaining);
            LOGGER.info("[snow] synced weather={} phaseAge={} ticks transitionRemaining={} ticks to {}",
                    current.displayName(), phaseAgeTicks, remaining,
                    player.getGameProfile().getName());
        } catch (Throwable failure) {
            LOGGER.error("[snow] player join weather sync failed", failure);
        }
    }

    /** Called every overworld tick while a Snow world is active. */
    public static void tick(ServerLevel overworld) {
        try {
            if (!started) {
                begin(overworld, "weather tick fallback");
            }
            long now = overworld.getGameTime();
            if (!overworld.isRaining() || overworld.isThundering()) {
                if (lastReassertTick == Long.MIN_VALUE || now - lastReassertTick >= REASSERT_INTERVAL_TICKS) {
                    boolean wasRaining = overworld.isRaining();
                    boolean wasThundering = overworld.isThundering();
                    lastReassertTick = now;
                    overworld.setWeatherParameters(0, WEATHER_LOCK_TICKS, true, false);
                    LOGGER.info("[snow] snowfall re-asserted (vanilla weather was raining={} thunder={})",
                            wasRaining, wasThundering);
                }
            }
            if (now >= nextSwitchAtTick) {
                advance(overworld, "phase duration elapsed");
            }
            SnowWorldConfig config = SnowWorldConfig.get();
            phaseAgeTicks++;
            double progress = transitionProgress(now);
            if (!transitionLogged && now >= transitionEndTick) {
                transitionLogged = true;
                LOGGER.info("[snow] weather transition complete: {} (speed={}x, density={}, flowCoherence={}, "
                                + "fogHarshness={}, accumulationEvery={} ticks, accumulationAttempts={}, "
                                + "weatherParticles=NONE)",
                        current.displayName(), current.speedMultiplier(), current.density(),
                        current.flowCoherence(), current.fogHarshness(),
                        accumulationIntervalTicks(config, current),
                        accumulationAttemptsPerInterval(config, current));
            }

            // Smoothly interpolated accumulation rate (single-column attempts per tick). Plain
            // snow's target rate is 0, so it never accumulates; transitions ramp the attempt
            // count instead of snapping. Fractional credit is carried so attempts are paced
            // evenly across ticks rather than bursting at interval boundaries.
            double attemptsPerTick = lerp(accumulationRateFrom, accumulationRateTo, progress);
            accumulationCredit += attemptsPerTick;
            int attempts = (int) accumulationCredit;
            accumulationCredit -= attempts;
            if (attempts > MAX_ATTEMPTS_PER_TICK) {
                attempts = MAX_ATTEMPTS_PER_TICK;
                accumulationCredit = 0.0; // safety cap
            }
            if (attempts > 0) {
                SnowAccumulator.accumulateAttempts(overworld, attempts);
            }
        } catch (Throwable failure) {
            LOGGER.error("[snow] weather tick failed", failure);
        }
    }

    /** Command: transition to a weather type immediately (smoothly) and restart its timer. */
    public static void force(ServerLevel overworld, Kind kind) {
        if (!started) {
            begin(overworld, "command");
        }
        setKind(overworld, kind, "command");
    }

    /** Command/timer: transition to the next weather type now. */
    public static void advance(ServerLevel overworld, String reason) {
        setKind(overworld, current.next(), reason);
    }

    private static void setKind(ServerLevel overworld, Kind kind, String reason) {
        SnowWorldConfig config = SnowWorldConfig.get();
        long now = overworld.getGameTime();
        double progress = transitionProgress(now);
        double oldAccumulationRate = lerp(accumulationRateFrom, accumulationRateTo, progress);

        current = kind;
        accumulationRateFrom = oldAccumulationRate;
        accumulationRateTo = accumulationRate(kind, config);

        int transitionTicks = Math.max(0, config.weatherTransitionTicks);
        transitionStartTick = now;
        transitionEndTick = now + transitionTicks;
        transitionLogged = transitionTicks <= 0;
        phaseAgeTicks = 0;

        long duration = duration(config, kind, overworld.random);
        nextSwitchAtTick = now + duration;
        LOGGER.info("[snow] weather -> {} ({}), duration={} ticks, transition={} ticks, speed={}x, "
                        + "density={}, flowCoherence={}, fogHarshness={}, accumulationEvery={} ticks, "
                        + "accumulationAttempts={}, weatherParticles=NONE reason={}",
                kind.displayName(), kind.name(), duration, transitionTicks, kind.speedMultiplier(),
                kind.density(), kind.flowCoherence(), kind.fogHarshness(),
                accumulationIntervalTicks(config, kind), accumulationAttemptsPerInterval(config, kind), reason);
        SnowWeatherNet.broadcast(overworld, kind, transitionTicks);
    }

    /** Remaining ticks of the current smooth transition (0 when settled or transitions disabled). */
    public static int remainingTransitionTicks(ServerLevel level) {
        return level == null ? 0 : remainingTransitionTicks(level.getGameTime());
    }

    public static int remainingTransitionTicks(long now) {
        return (int) Math.max(0L, transitionEndTick - now);
    }

    private static double transitionProgress(long now) {
        if (transitionEndTick <= transitionStartTick) {
            return 1.0;
        }
        double progress = (double) (now - transitionStartTick)
                / (double) (transitionEndTick - transitionStartTick);
        if (progress <= 0.0) {
            return 0.0;
        }
        if (progress >= 1.0) {
            return 1.0;
        }
        // Linear constant-rate ramp like vanilla rain/snow strength: no fast middle phase
        // (the old smoothstep peaked at 1.5x the average rate halfway through a transition).
        return progress;
    }

    private static long duration(SnowWorldConfig config, Kind kind, RandomSource random) {
        int min;
        int max;
        switch (kind) {
            case SNOW -> {
                min = config.snowMinTicks;
                max = config.snowMaxTicks;
            }
            case MEDIUM_SNOW -> {
                min = config.mediumSnowMinTicks;
                max = config.mediumSnowMaxTicks;
            }
            case HEAVY_SNOW -> {
                min = config.heavySnowMinTicks;
                max = config.heavySnowMaxTicks;
            }
            default -> {
                min = config.blizzardMinTicks;
                max = config.blizzardMaxTicks;
            }
        }
        if (max <= min) {
            return min;
        }
        return min + random.nextInt(max - min + 1);
    }

    /** Ticks between steady-state accumulation passes for this weather type; 0 means none. */
    public static int accumulationIntervalTicks(SnowWorldConfig config, Kind kind) {
        return switch (kind) {
            case SNOW -> 0;
            case MEDIUM_SNOW -> config.mediumSnowAccumulationIntervalTicks;
            case HEAVY_SNOW -> config.heavySnowAccumulationIntervalTicks;
            case BLIZZARD -> config.blizzardAccumulationIntervalTicks;
        };
    }

    /**
     * Column attempts per accumulation interval for a weather kind; 0 for plain snow.
     * Medium and heavy share {@code accumulationAttemptsPerInterval}; blizzard has its own
     * dedicated fast-tier count ({@code blizzardAccumulationAttemptsPerInterval}).
     */
    public static int accumulationAttemptsPerInterval(SnowWorldConfig config, Kind kind) {
        return switch (kind) {
            case SNOW -> 0;
            case MEDIUM_SNOW, HEAVY_SNOW -> config.accumulationAttemptsPerInterval;
            case BLIZZARD -> config.blizzardAccumulationAttemptsPerInterval;
        };
    }

    /** Steady-state column attempts per tick (attempts / interval); 0 for plain snow. */
    public static double accumulationRate(Kind kind, SnowWorldConfig config) {
        int interval = accumulationIntervalTicks(config, kind);
        int attempts = accumulationAttemptsPerInterval(config, kind);
        return interval > 0 && attempts > 0 ? attempts / (double) interval : 0.0;
    }

    private static double lerp(double from, double to, double progress) {
        return from + (to - from) * progress;
    }

    private SnowWeather() {
    }
}
