package com.snow.mixin;

import com.mojang.logging.LogUtils;
import net.minecraft.server.level.ServerLevel;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.concurrent.ConcurrentHashMap;

/**
 * Diagnostic trace: records who forces a server level's day time or weather.
 * Vanilla only advances time by +1 per tick, so any other change is logged with
 * the caller stack (throttled per caller + value signature: first hit, then
 * every 100th). Temporary evidence for the "world flashes between day and
 * night" report - remove once the flicker is confirmed gone.
 */
@Mixin(ServerLevel.class)
public abstract class WorldTimeTraceMixin {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final ConcurrentHashMap<String, Integer> COUNTS = new ConcurrentHashMap<>();

    @Inject(method = "setDayTime", at = @At("HEAD"))
    private void snow$traceDayTime(long time, CallbackInfo callback) {
        try {
            Throwable trace = new Throwable("day time change");
            String caller = callerOf(trace);
            // Do NOT include `time` in the throttle key: vanilla advances it by +1
            // every tick, so including it made every single tick a "first hit".
            int count = COUNTS.merge("time|" + caller, 1, Integer::sum);
            if (count == 1 || count % 1000 == 0) {
                LOGGER.warn("[snow] dayTime trace: setDayTime({}) x{} caller={}",
                        time, count, caller, trace);
            }
        } catch (Throwable ignored) {
            // tracing must never disturb the game
        }
    }

    @Inject(method = "setWeatherParameters", at = @At("HEAD"))
    private void snow$traceWeather(int clearTime, int weatherTime, boolean raining,
                                   boolean thundering, CallbackInfo callback) {
        try {
            Throwable trace = new Throwable("weather change");
            String caller = callerOf(trace);
            int count = COUNTS.merge("weather|" + clearTime + "|" + weatherTime + "|"
                    + raining + "|" + thundering + "|" + caller, 1, Integer::sum);
            if (count == 1 || count % 100 == 0) {
                LOGGER.warn("[snow] weather trace: setWeatherParameters(clear={}, weather={},"
                        + " rain={}, thunder={}) x{} caller={}",
                        clearTime, weatherTime, raining, thundering, count, caller, trace);
            }
        } catch (Throwable ignored) {
            // tracing must never disturb the game
        }
    }

    /** First stack frame outside this mixin, as class.method(line). */
    private static String callerOf(Throwable trace) {
        for (StackTraceElement element : trace.getStackTrace()) {
            String name = element.getClassName();
            if (name.startsWith("com.snow.mixin.WorldTimeTraceMixin")
                    || name.startsWith("java.lang.Throwable")) {
                continue;
            }
            return name + "." + element.getMethodName() + "(" + element.getLineNumber() + ")";
        }
        return "unknown";
    }
}
