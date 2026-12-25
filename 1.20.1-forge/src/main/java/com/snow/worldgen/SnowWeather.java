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
 *   <li>{@link Kind#HEAVY_SNOW} - modified, denser snow render (dense weather sheet generated
 *       from the vanilla texture plus extra vanilla snowflake particles) at the same speed as
 *       medium snow, accumulation every 20 ticks.</li>
 *   <li>{@link Kind#BLIZZARD} - same dense render/texture as heavy snow but faster falling
 *       speed, accumulation every 10 ticks.</li>
 * </ul>
 *
 * <p>Only rain (never thunder/lightning) is used so the cold biome renders it as snow. The snowy
 * state is re-asserted periodically if anything else clears it. The current weather type is
 * synced to clients by {@link SnowWeatherNet} so the client-side vanilla snow renderer can apply
 * the speed and dense-texture variations without needing to know about the server rules.</p>
 */
public final class SnowWeather {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int WEATHER_LOCK_TICKS = 1_000_000;
    private static final int REASSERT_INTERVAL_TICKS = 40;

    /** The four Snow weather types, in cycle order. */
    public enum Kind {
        SNOW("snow", 1.0f, false, false, false),
        MEDIUM_SNOW("medium snow", 1.6f, false, false, true),
        HEAVY_SNOW("heavy snow", 1.6f, true, true, true),
        BLIZZARD("blizzard", 2.6f, true, true, true);

        private final String displayName;
        private final float speedMultiplier;
        private final boolean denseTexture;
        private final boolean extraParticles;
        private final boolean accumulates;

        Kind(String displayName, float speedMultiplier, boolean denseTexture,
             boolean extraParticles, boolean accumulates) {
            this.displayName = displayName;
            this.speedMultiplier = speedMultiplier;
            this.denseTexture = denseTexture;
            this.extraParticles = extraParticles;
            this.accumulates = accumulates;
        }

        public String displayName() {
            return this.displayName;
        }

        /** Faster snow falling/animation speed multiplier applied client-side to vanilla snow. */
        public float speedMultiplier() {
            return this.speedMultiplier;
        }

        /** Heavy snow and blizzard use the modified dense snow sheet instead of vanilla's. */
        public boolean usesDenseTexture() {
            return this.denseTexture;
        }

        /** Heavy snow and blizzard emit extra vanilla snowflake particles around players. */
        public boolean emitsExtraParticles() {
            return this.extraParticles;
        }

        /** Plain snow never accumulates; medium snow, heavy snow and blizzard do. */
        public boolean accumulates() {
            return this.accumulates;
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
    private static int accumulationClock;
    private static int particlePulse;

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
        accumulationClock = 0;
        particlePulse = 0;
    }

    /**
     * Called on server start and whenever a player joins: force snowfall and sync the current
     * phase. The first call starts the cycle at plain {@link Kind#SNOW}; later calls keep the
     * running phase instead of rerolling it (so a joining player sees the same weather).
     */
    public static void begin(ServerLevel overworld, String reason) {
        try {
            long now = overworld.getGameTime();
            overworld.setWeatherParameters(0, WEATHER_LOCK_TICKS, true, false);
            lastReassertTick = now;
            if (!started) {
                started = true;
                current = Kind.SNOW;
                phaseAgeTicks = 0;
                accumulationClock = 0;
                particlePulse = 0;
                LOGGER.info("[snow] snowfall forced on (rain=true, thunder=false) starting weather=snow reason={}",
                        reason);
                setKind(overworld, Kind.SNOW, reason);
            } else {
                SnowWorldConfig config = SnowWorldConfig.get();
                long remaining = Math.max(0L, nextSwitchAtTick - now);
                LOGGER.info("[snow] snowfall re-forced for existing weather={} ({}), phaseAge={} ticks, "
                                + "next switch in ~{} ticks, accumulation every {} ticks reason={}",
                        current.displayName(), current.name(), phaseAgeTicks, remaining,
                        accumulationIntervalTicks(config, current), reason);
                SnowWeatherNet.broadcast(overworld, current);
            }
        } catch (Throwable failure) {
            LOGGER.error("[snow] failed to start snowfall", failure);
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
            accumulationClock++;
            int interval = accumulationIntervalTicks(config, current);
            if (interval > 0 && accumulationClock >= interval) {
                accumulationClock = 0;
                SnowAccumulator.accumulateAroundPlayers(overworld);
            }
            if (current.emitsExtraParticles()) {
                particlePulse++;
                if (particlePulse % 2 == 0) {
                    emitStormSnow(overworld, config);
                }
            }
        } catch (Throwable failure) {
            LOGGER.error("[snow] weather tick failed", failure);
        }
    }

    /** Command: force a weather type immediately and restart its phase timer. */
    public static void force(ServerLevel overworld, Kind kind) {
        if (!started) {
            begin(overworld, "command");
        }
        setKind(overworld, kind, "command");
    }

    /** Command: move to the next weather type now. */
    public static void advance(ServerLevel overworld, String reason) {
        setKind(overworld, current.next(), reason);
    }

    private static void setKind(ServerLevel overworld, Kind kind, String reason) {
        SnowWorldConfig config = SnowWorldConfig.get();
        current = kind;
        phaseAgeTicks = 0;
        accumulationClock = 0;
        particlePulse = 0;
        long duration = duration(config, kind, overworld.random);
        nextSwitchAtTick = overworld.getGameTime() + duration;
        LOGGER.info("[snow] weather -> {} ({}), duration={} ticks, speed={}x, denseTexture={}, "
                        + "extraParticles={}, accumulation={} ticks reason={}",
                kind.displayName(), kind.name(), duration, kind.speedMultiplier(),
                kind.usesDenseTexture(), kind.emitsExtraParticles(),
                accumulationIntervalTicks(config, kind), reason);
        SnowWeatherNet.broadcast(overworld, kind);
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

    /** Ticks between accumulation passes for this weather type; 0 means no accumulation. */
    public static int accumulationIntervalTicks(SnowWorldConfig config, Kind kind) {
        return switch (kind) {
            case SNOW -> 0;
            case MEDIUM_SNOW -> config.mediumSnowAccumulationIntervalTicks;
            case HEAVY_SNOW -> config.heavySnowAccumulationIntervalTicks;
            case BLIZZARD -> config.blizzardAccumulationIntervalTicks;
        };
    }

    private static void emitStormSnow(ServerLevel level, SnowWorldConfig config) {
        int count = config.stormSnowParticlesPerPulse;
        if (count <= 0) {
            return;
        }
        double spreadXZ = Math.max(1.0, config.stormSnowParticleRadius * 0.5);
        double spreadY = 7.0;
        for (ServerPlayer player : level.players()) {
            level.sendParticles(ParticleTypes.SNOWFLAKE,
                    player.getX(), player.getY() + 8.0, player.getZ(),
                    count, spreadXZ, spreadY, spreadXZ, 0.02);
        }
    }

    private SnowWeather() {
    }
}
