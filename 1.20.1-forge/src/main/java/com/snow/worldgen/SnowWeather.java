package com.snow.worldgen;

import com.mojang.logging.LogUtils;
import com.snow.network.SnowWeatherNet;
import net.minecraft.core.particles.ParticleTypes;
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
 *   <li>{@link Kind#SNOW} - original vanilla snow render, original speed, <b>no</b> snow
 *       accumulation.</li>
 *   <li>{@link Kind#MEDIUM_SNOW} - original vanilla snow texture at a faster falling/animation
 *       speed, light snow accumulation every 60 ticks.</li>
 *   <li>{@link Kind#HEAVY_SNOW} - modified, denser snow render (3x dense weather sheet plus
 *       extra vanilla snowflake particles) at the same speed as medium snow, accumulation every
 *       20 ticks.</li>
 *   <li>{@link Kind#BLIZZARD} - denser still (6x weather sheet) with all snow columns flowing in
 *       the same direction, a faster falling speed and more extra snowflakes, accumulation every
 *       10 ticks.</li>
 * </ul>
 *
 * <p>Every change between weather types is a smooth transition over
 * {@code weatherTransitionTicks} (default 200 ticks = 10 seconds): the client interpolates
 * speed, density/texture and flow coherence, and the server interpolates the accumulation and
 * extra-particle rates, so weather transforms naturally instead of snapping to the new speed
 * and texture.</p>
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
        SNOW("snow", 1.0f, 1.0f, 0.0f),
        MEDIUM_SNOW("medium snow", 1.6f, 1.0f, 0.0f),
        HEAVY_SNOW("heavy snow", 1.6f, 3.0f, 0.0f),
        BLIZZARD("blizzard", 2.6f, 6.0f, 1.0f);

        private final String displayName;
        private final float speedMultiplier;
        private final float density;
        private final float flowCoherence;

        Kind(String displayName, float speedMultiplier, float density, float flowCoherence) {
            this.displayName = displayName;
            this.speedMultiplier = speedMultiplier;
            this.density = density;
            this.flowCoherence = flowCoherence;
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

    // Smooth transition state. The server interpolates accumulation and particle rates over the
    // same transition duration the client interpolates its visual parameters over.
    private static long transitionStartTick;
    private static long transitionEndTick;
    private static boolean transitionLogged = true;
    private static double accumulationRateFrom;
    private static double accumulationRateTo;
    private static double particleRateFrom;
    private static double particleRateTo;
    private static double accumulationCredit;
    private static double particleCredit;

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
        particleRateFrom = 0.0;
        particleRateTo = 0.0;
        accumulationCredit = 0.0;
        particleCredit = 0.0;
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
                particleRateFrom = 0.0;
                particleRateTo = particleRate(Kind.SNOW, config);
                accumulationCredit = 0.0;
                particleCredit = 0.0;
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
                                + "accumulationEvery={} ticks, extraParticles={}/tick)",
                        current.displayName(), current.speedMultiplier(), current.density(),
                        current.flowCoherence(), accumulationIntervalTicks(config, current),
                        particleRate(current, config));
            }

            // Smoothly interpolated accumulation rate (passes per tick). Plain snow's target rate
            // is 0, so it never accumulates; transitions ramp the rate instead of snapping.
            double accRate = lerp(accumulationRateFrom, accumulationRateTo, progress);
            accumulationCredit += accRate;
            int passes = 0;
            while (accumulationCredit >= 1.0 && passes < 8) {
                accumulationCredit -= 1.0;
                passes++;
                SnowAccumulator.accumulateAroundPlayers(overworld);
            }
            if (accumulationCredit >= 1.0) {
                accumulationCredit = 1.0; // safety cap
            }

            // Smoothly interpolated extra snowflake particle rate (particles per tick per player).
            double pRate = lerp(particleRateFrom, particleRateTo, progress);
            particleCredit += pRate;
            int particleCount = (int) Math.floor(particleCredit);
            if (particleCount > 64) {
                particleCount = 64;
            }
            particleCredit -= particleCount;
            if (particleCredit > 1.0) {
                particleCredit = 1.0;
            }
            if (particleCount > 0) {
                emitStormSnow(overworld, config, particleCount);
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
        double oldParticleRate = lerp(particleRateFrom, particleRateTo, progress);

        current = kind;
        accumulationRateFrom = oldAccumulationRate;
        accumulationRateTo = accumulationRate(kind, config);
        particleRateFrom = oldParticleRate;
        particleRateTo = particleRate(kind, config);

        int transitionTicks = Math.max(0, config.weatherTransitionTicks);
        transitionStartTick = now;
        transitionEndTick = now + transitionTicks;
        transitionLogged = transitionTicks <= 0;
        phaseAgeTicks = 0;

        long duration = duration(config, kind, overworld.random);
        nextSwitchAtTick = now + duration;
        LOGGER.info("[snow] weather -> {} ({}), duration={} ticks, transition={} ticks, speed={}x, "
                        + "density={}, flowCoherence={}, accumulationEvery={} ticks, "
                        + "extraParticles={}/tick reason={}",
                kind.displayName(), kind.name(), duration, transitionTicks, kind.speedMultiplier(),
                kind.density(), kind.flowCoherence(), accumulationIntervalTicks(config, kind),
                particleRate(kind, config), reason);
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
        // Smoothstep: slow start, fast middle, slow settle.
        return progress * progress * (3.0 - 2.0 * progress);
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

    /** Steady-state accumulation passes per tick (1 / interval); 0 for plain snow. */
    public static double accumulationRate(Kind kind, SnowWorldConfig config) {
        int interval = accumulationIntervalTicks(config, kind);
        return interval > 0 ? 1.0 / (double) interval : 0.0;
    }

    /**
     * Steady-state extra snowflake particles per tick per player (config values are per 2-tick
     * pulse). Blizzard is deliberately denser than heavy snow.
     */
    public static double particleRate(Kind kind, SnowWorldConfig config) {
        return switch (kind) {
            case SNOW, MEDIUM_SNOW -> 0.0;
            case HEAVY_SNOW -> config.stormSnowParticlesPerPulse / 2.0;
            case BLIZZARD -> config.blizzardSnowParticlesPerPulse / 2.0;
        };
    }

    private static double lerp(double from, double to, double progress) {
        return from + (to - from) * progress;
    }

    private static void emitStormSnow(ServerLevel level, SnowWorldConfig config, int countPerPlayer) {
        if (countPerPlayer <= 0) {
            return;
        }
        double spreadXZ = Math.max(1.0, config.stormSnowParticleRadius * 0.5);
        double spreadY = 7.0;
        for (ServerPlayer player : level.players()) {
            level.sendParticles(ParticleTypes.SNOWFLAKE,
                    player.getX(), player.getY() + 8.0, player.getZ(),
                    countPerPlayer, spreadXZ, spreadY, spreadXZ, 0.02);
        }
    }

    private SnowWeather() {
    }
}
