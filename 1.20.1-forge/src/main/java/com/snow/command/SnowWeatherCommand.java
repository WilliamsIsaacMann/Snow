package com.snow.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.snow.worldgen.SnowWeather;
import com.snow.worldgen.SnowWorldConfig;
import com.snow.worldgen.SnowWorldRules;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;

/**
 * Test/utility command for the Snow weather types:
 * <ul>
 *   <li>{@code /snowweather} - shows the current weather type and its accumulation cadence.</li>
 *   <li>{@code /snowweather <snow|medium|heavy|blizzard|clear>} - forces that weather now
 *       (aliases {@code medium_snow}, {@code heavy_snow}, {@code clear_day}; the automatic
 *       cycle resumes afterwards - a clear phase returns to plain snow when it elapses).</li>
 *   <li>{@code /snowweather next} - advances to the next weather type immediately.</li>
 * </ul>
 * Available without an operator level so it can be used in a singleplayer test world with
 * cheats enabled.
 */
public final class SnowWeatherCommand {
    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("snowweather")
                .executes(context -> status(context.getSource()))
                .then(Commands.argument("type", StringArgumentType.word())
                        .suggests((context, builder) -> builder
                                .suggest("snow")
                                .suggest("medium")
                                .suggest("heavy")
                                .suggest("blizzard")
                                .suggest("clear")
                                .suggest("next")
                                .buildFuture())
                        .executes(context -> setWeather(context.getSource(),
                                StringArgumentType.getString(context, "type")))));
    }

    private static int status(CommandSourceStack source) {
        if (!SnowWorldRules.isActive()) {
            source.sendFailure(Component.literal("[Snow] No active Snow world."));
            return 0;
        }
        SnowWeather.Kind current = SnowWeather.current();
        int interval = SnowWeather.accumulationIntervalTicks(SnowWorldConfig.get(), current);
        int remaining = SnowWeather.remainingTransitionTicks(source.getServer().overworld());
        source.sendSuccess(() -> Component.literal("[Snow] weather is " + current.displayName()
                + " (" + current.name() + "), speed=" + current.speedMultiplier() + "x, density="
                + current.density() + "x, flowCoherence=" + current.flowCoherence()
                + ", fogHarshness=" + current.fogHarshness()
                + ", snowfall=" + current.snowfall()
                + ", fairWeatherClouds=" + current.fairWeather()
                + ", accumulation=" + (interval > 0 ? "every " + interval + " ticks" : "never")
                + (remaining > 0 ? ", transitioning (" + remaining + " ticks remaining)" : "")), false);
        return 1;
    }

    private static int setWeather(CommandSourceStack source, String input) {
        if (!SnowWorldRules.isActive()) {
            source.sendFailure(Component.literal("[Snow] No active Snow world."));
            return 0;
        }
        ServerLevel overworld = source.getServer().overworld();
        if ("next".equalsIgnoreCase(input)) {
            SnowWeather.advance(overworld, "command");
            SnowWeather.Kind next = SnowWeather.current();
            source.sendSuccess(() -> Component.literal("[Snow] weather transitioning to " + next.displayName()
                    + " over " + SnowWeather.remainingTransitionTicks(overworld) + " ticks"), true);
            return 1;
        }
        SnowWeather.Kind kind = SnowWeather.Kind.parse(input);
        if (kind == null) {
            source.sendFailure(Component.literal("[Snow] Unknown weather '" + input
                    + "'. Use snow, medium, heavy, blizzard, clear or next."));
            return 0;
        }
        SnowWeather.force(overworld, kind);
        int interval = SnowWeather.accumulationIntervalTicks(SnowWorldConfig.get(), kind);
        source.sendSuccess(() -> Component.literal("[Snow] weather transitioning to " + kind.displayName()
                + " over " + SnowWeather.remainingTransitionTicks(overworld) + " ticks (accumulation "
                + (interval > 0 ? "every " + interval + " ticks" : "never") + ")"), true);
        return 1;
    }

    private SnowWeatherCommand() {
    }
}
