package com.snow.worldgen;

import com.mojang.logging.LogUtils;
import com.snow.Constants;
import com.snow.command.SnowWeatherCommand;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.living.MobSpawnEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.slf4j.Logger;

import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Entry point and event hub for the custom Snow world generation section
 * ({@link SnowWorldGen}, {@link SnowWeather}, {@link SnowAccumulator}).
 *
 * <p>A world is a "Snow world" only when it was created with our custom world preset
 * ({@code snow:snowy_wilderness}) - that is detected when the world picks its spawn
 * ({@link LevelEvent.CreateSpawnPosition}) via the generator settings key, and the decision is
 * stored per world in {@link SnowWorldData}. The menu world and all existing saves are never
 * marked and therefore never touched. Everything here is additionally gated on the
 * {@link #isActive()} flag which is set on {@link ServerStartedEvent}.</p>
 *
 * <p>Mob spawning is blocked from the root in four layers: the custom noise settings have
 * {@code disable_mob_generation: true}, the custom biomes have empty spawners and
 * {@code creature_spawn_probability: 0}, the world rule {@code doMobSpawning} is false, and
 * Forge's spawn events ({@code SpawnPlacementCheck}, {@code FinalizeSpawn},
 * {@code EntityJoinLevelEvent}) reject every mob - natural, spawner, spawn egg, dispenser or
 * command.</p>
 */
@Mod.EventBusSubscriber(modid = Constants.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class SnowWorldRules {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final AtomicInteger SPAWN_BLOCKS = new AtomicInteger();

    /** True while the loaded server's overworld is a Snow-generated world. */
    private static volatile boolean active;
    private static int tickCounter;

    public static boolean isActive() {
        return active;
    }

    @SubscribeEvent
    public static void onCreateSpawn(LevelEvent.CreateSpawnPosition event) {
        try {
            if (!(event.getLevel() instanceof ServerLevel level)) {
                return;
            }
            if (level.dimension() != Level.OVERWORLD) {
                return;
            }
            ChunkGenerator generator = level.getChunkSource().getGenerator();
            boolean ours = generator instanceof NoiseBasedChunkGenerator noise
                    && noise.generatorSettings().is(SnowWorldGen.NOISE_SETTINGS);
            if (!ours) {
                return;
            }
            SnowWorldData data = SnowWorldData.of(level);
            data.setSnowy(true);
            LOGGER.info("[snow] new world created with generator {} - marked as a Snow world",
                    SnowWorldGen.NOISE_SETTINGS.location());
        } catch (Throwable failure) {
            LOGGER.error("[snow] failed to mark the new world as a Snow world", failure);
        }
    }

    @SubscribeEvent
    public static void onServerStarted(ServerStartedEvent event) {
        MinecraftServer server = event.getServer();
        ServerLevel overworld = server.overworld();
        try {
            Path worldRoot = server.getWorldPath(LevelResource.ROOT);
            Path parent = worldRoot == null ? null : worldRoot.getParent();
            // Singleplayer: <gameDir>/saves/<world> -> gameDir. Dedicated: <serverDir>/<world> -> serverDir.
            Path gameDirectory = parent != null && "saves".equals(String.valueOf(parent.getFileName()))
                    && parent.getParent() != null ? parent.getParent()
                    : (parent != null ? parent : Path.of("."));
            SnowWorldConfig.load(gameDirectory);
        } catch (Throwable failure) {
            LOGGER.error("[snow] failed to resolve the game directory for config", failure);
        }
        boolean snowy = false;
        try {
            snowy = SnowWorldData.of(overworld).isSnowy();
        } catch (Throwable failure) {
            LOGGER.error("[snow] failed to read the Snow world marker", failure);
        }
        active = snowy;
        SnowWeather.reset();
        SnowAccumulator.reset();
        tickCounter = 0;
        if (snowy) {
            SnowWeather.begin(overworld, "server started");
            overworld.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false, server);
            SnowWorldConfig config = SnowWorldConfig.get();
            LOGGER.info("[snow] Snow world rules ACTIVE: always snowing (snow -> medium snow -> heavy snow -> "
                            + "blizzard, smooth transitions over {} ticks), static snow cover, weather-driven "
                            + "accumulation (snow none, medium every {} ticks, heavy every {} ticks, blizzard every "
                            + "{} ticks), mob spawning blocked from the root",
                    config.weatherTransitionTicks,
                    config.mediumSnowAccumulationIntervalTicks,
                    config.heavySnowAccumulationIntervalTicks,
                    config.blizzardAccumulationIntervalTicks);
        } else {
            LOGGER.info("[snow] Snow world rules OFF for this world (not a Snow-generated world)");
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        if (active) {
            LOGGER.info("[snow] Snow world rules shutting down");
        }
        active = false;
        SnowWeather.reset();
        SnowAccumulator.reset();
    }

    @SubscribeEvent
    public static void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (!active || !(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        try {
            MinecraftServer server = player.getServer();
            if (server == null) {
                return;
            }
            ServerLevel overworld = server.overworld();
            SnowWeather.playerJoined(overworld, player);
            SnowAccumulator.dressImmediately(overworld, player);
            LOGGER.info("[snow] player {} joined a Snow world", player.getGameProfile().getName());
        } catch (Throwable failure) {
            LOGGER.error("[snow] player join setup failed", failure);
        }
    }

    @SubscribeEvent
    public static void onLevelTick(TickEvent.LevelTickEvent event) {
        if (!active || event.phase != TickEvent.Phase.END || !(event.level instanceof ServerLevel level)) {
            return;
        }
        if (level.dimension() != Level.OVERWORLD || level.getServer().overworld() != level) {
            return;
        }
        try {
            SnowWeather.tick(level);
            tickCounter++;
            if (tickCounter % 20 == 0) {
                SnowAccumulator.dressAroundPlayers(level);
            }
        } catch (Throwable failure) {
            LOGGER.error("[snow] Snow world tick failed", failure);
        }
    }

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        try {
            SnowWeatherCommand.register(event.getDispatcher());
            LOGGER.info("[snow] registered /snowweather command");
        } catch (Throwable failure) {
            LOGGER.error("[snow] failed to register /snowweather command", failure);
        }
    }

    // ------------------------------------------------------------------ mob spawning: blocked at the root
    @SubscribeEvent
    public static void onSpawnPlacement(MobSpawnEvent.SpawnPlacementCheck event) {
        if (!active) {
            return;
        }
        try {
            event.setResult(Event.Result.DENY);
        } catch (Throwable failure) {
            LOGGER.error("[snow] spawn placement check failed", failure);
        }
    }

    @SubscribeEvent
    public static void onFinalizeSpawn(MobSpawnEvent.FinalizeSpawn event) {
        if (!active) {
            return;
        }
        try {
            event.setSpawnCancelled(true);
            logSpawnBlocked("finalizeSpawn", String.valueOf(event.getEntity().getType()),
                    String.valueOf(event.getSpawnType()));
        } catch (Throwable failure) {
            LOGGER.error("[snow] finalize spawn cancel failed", failure);
        }
    }

    @SubscribeEvent
    public static void onEntityJoinLevel(EntityJoinLevelEvent event) {
        if (!active) {
            return;
        }
        try {
            if (!(event.getLevel() instanceof ServerLevel level) || !(event.getEntity() instanceof Mob mob)) {
                return;
            }
            event.setCanceled(true);
            logSpawnBlocked("entityJoin", String.valueOf(mob.getType()), level.dimension().location().toString());
        } catch (Throwable failure) {
            LOGGER.error("[snow] entity join cancel failed", failure);
        }
    }

    private static void logSpawnBlocked(String stage, String entity, String context) {
        int count = SPAWN_BLOCKS.incrementAndGet();
        if (count <= 10 || count % 500 == 0) {
            LOGGER.info("[snow] mob spawn blocked ({}) entity={} context={} totalBlocked={}",
                    stage, entity, context, count);
        }
    }

    private SnowWorldRules() {
    }
}
