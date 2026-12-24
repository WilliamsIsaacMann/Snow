package com.snow.worldgen;

import com.mojang.logging.LogUtils;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import org.slf4j.Logger;

/**
 * Snow weather for Snow-generated worlds: it is always snowing. The weather alternates
 * between LIGHT and HEAVY snowfall; heavy snowfall adds extra snowflake particles around
 * every player and makes {@link SnowAccumulator} pile up snow twice as fast.
 *
 * <p>Only rain (never thunder/lightning) is used so the cold biome renders it as snow.
 * The snowy state is re-asserted periodically if anything else clears it.</p>
 */
public final class SnowWeather {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int WEATHER_LOCK_TICKS = 1_000_000;
    private static final int REASSERT_INTERVAL_TICKS = 40;

    public enum Kind { LIGHT, HEAVY }

    private static Kind current = Kind.LIGHT;
    private static long nextSwitchAtTick;
    private static long lastReassertTick = Long.MIN_VALUE;
    private static int particlePulse;

    public static Kind current() {
        return current;
    }

    public static boolean isHeavy() {
        return current == Kind.HEAVY;
    }

    public static void reset() {
        current = Kind.LIGHT;
        nextSwitchAtTick = 0L;
        lastReassertTick = Long.MIN_VALUE;
        particlePulse = 0;
    }

    /** Called on server start and whenever a player joins: force snowfall and pick a phase. */
    public static void begin(ServerLevel overworld, String reason) {
        try {
            SnowWorldConfig config = SnowWorldConfig.get();
            overworld.setWeatherParameters(0, WEATHER_LOCK_TICKS, true, false);
            current = overworld.random.nextBoolean() ? Kind.LIGHT : Kind.HEAVY;
            long duration = duration(config, current, overworld.random);
            nextSwitchAtTick = overworld.getGameTime() + duration;
            lastReassertTick = overworld.getGameTime();
            LOGGER.info("[snow] snowfall forced on (rain=true, thunder=false) phase={} for {} ticks reason={}",
                    current, duration, reason);
        } catch (Throwable failure) {
            LOGGER.error("[snow] failed to start snowfall", failure);
        }
    }

    /** Called every overworld tick while a Snow world is active. */
    public static void tick(ServerLevel overworld) {
        try {
            long now = overworld.getGameTime();
            if (!overworld.isRaining() || overworld.isThundering()) {
                if (lastReassertTick == Long.MIN_VALUE || now - lastReassertTick >= REASSERT_INTERVAL_TICKS) {
                    lastReassertTick = now;
                    overworld.setWeatherParameters(0, WEATHER_LOCK_TICKS, true, false);
                    LOGGER.info("[snow] snowfall re-asserted (vanilla weather was raining={} thunder={})",
                            overworld.isRaining(), overworld.isThundering());
                }
            }
            if (now >= nextSwitchAtTick) {
                current = current == Kind.LIGHT ? Kind.HEAVY : Kind.LIGHT;
                long duration = duration(SnowWorldConfig.get(), current, overworld.random);
                nextSwitchAtTick = now + duration;
                LOGGER.info("[snow] snowfall phase -> {} for {} ticks", current, duration);
            }
            if (current == Kind.HEAVY) {
                particlePulse++;
                if (particlePulse % 2 == 0) {
                    emitHeavySnow(overworld);
                }
            }
        } catch (Throwable failure) {
            LOGGER.error("[snow] weather tick failed", failure);
        }
    }

    private static long duration(SnowWorldConfig config, Kind kind, RandomSource random) {
        int min = kind == Kind.HEAVY ? config.heavySnowMinTicks : config.lightSnowMinTicks;
        int max = kind == Kind.HEAVY ? config.heavySnowMaxTicks : config.lightSnowMaxTicks;
        if (max <= min) {
            return min;
        }
        return min + random.nextInt(max - min + 1);
    }

    private static void emitHeavySnow(ServerLevel level) {
        SnowWorldConfig config = SnowWorldConfig.get();
        int perPlayer = config.heavySnowParticlesPerTick;
        if (perPlayer <= 0) {
            return;
        }
        double radius = config.heavySnowParticleRadius;
        for (ServerPlayer player : level.players()) {
            for (int i = 0; i < perPlayer; i++) {
                double x = player.getX() + (level.random.nextDouble() * 2.0 - 1.0) * radius;
                double z = player.getZ() + (level.random.nextDouble() * 2.0 - 1.0) * radius;
                double y = player.getY() + 4.0 + level.random.nextDouble() * 12.0;
                level.sendParticles(ParticleTypes.SNOWFLAKE, x, y, z, 1, 0.04, 0.02, 0.04, 0.01);
            }
        }
    }

    private SnowWeather() {
    }
}
