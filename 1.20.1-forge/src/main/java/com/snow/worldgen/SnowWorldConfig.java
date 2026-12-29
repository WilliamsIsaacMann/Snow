package com.snow.worldgen;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.mojang.logging.LogUtils;
import org.slf4j.Logger;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Tunables for the Snow custom world generation section, loaded once per server start from
 * {@code config/snow-world.json}. Defaults match the requested look: static worldgen snow cover
 * (one snow block + one snow layer on exposed blocks/leaves), weather-driven accumulation during
 * medium snow (every 40 ticks), heavy snow (every 20 ticks) and blizzard (every 10 ticks) with
 * 1024 random columns attempted per interval spread across ALL loaded/rendered chunks around the
 * players (no near-player-only radius; the attempts are spread evenly over the whole loaded view
 * square at a gentle per-column rate), and no accumulation during plain snow or normal vanilla
 * rain/snow. Every snow layer from layer 1 up can grow (the
 * old 3-layer minimum is gone), so piles can stack past 1 and 3 layers into full snow blocks and
 * upward. Only worlds marked as Snow-generated use these values.
 */
public final class SnowWorldConfig {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static volatile SnowWorldConfig current = new SnowWorldConfig();

    /** Version of the config schema; older files are migrated to the new defaults. */
    public static final int CURRENT_VERSION = 10;
    public int configVersion = CURRENT_VERSION;

    /** Snow layers placed above each generated snow block (default 1 = a single thin layer). */
    public int initialSnowLayers = 1;
    /** Maximum snow pile height in blocks (one snow block = 8 layers). */
    public int maxSnowBlocks = 20;
    /**
     * Minimum total snow layers (snow blocks x 8 + top layer) a column must already have to
     * grow. Default 1 lets every existing snow layer grow - layer 1 -> 2 -> ... -> 8 -> a new
     * snow block + layer 1, so piles are never stuck at 1, 2 or 3 layers.
     */
    public int minLayersToGrow = 1;
    /**
     * Random single-column growth attempts per weather accumulation interval (the attempts are
     * paced smoothly across the ticks of the interval, not burst in one tick). Each attempt picks
     * a random column across ALL loaded/rendered chunks around a random player (server view
     * distance square, same area as the previously rendered chunk pool), so accumulation is
     * spread across all loaded chunks instead of clustering in a small bubble. Each successful
     * attempt adds one layer; failed columns (capped/tree/open terrain) are skipped and the
     * remaining attempts continue. Default 1024 with the intervals below gives 512 / 1024 column
     * updates per second across the whole loaded area for medium / heavy - about 25 / 51 updates
     * per tick - while blizzard uses its own faster {@link #blizzardAccumulationAttemptsPerInterval}.
     */
    public int accumulationAttemptsPerInterval = 1024;
    /**
     * Blizzard-only fast accumulation tier: random single-column growth attempts per blizzard
     * interval. Default 4096 attempts every 10 ticks = 409.6 attempts/tick (8192 column updates
     * per second across all loaded chunks), 4x the old shared 1024-attempt blizzard rate and
     * far above medium/heavy snow (512/1024 updates/s). This makes blizzard the fast accumulation
     * tier above normal snow while still spreading attempts globally (never a near-player bubble)
     * and adding one layer per successful attempt. Runtime is capped at 1024 attempts/tick.
     */
    public int blizzardAccumulationAttemptsPerInterval = 4096;
    /** Medium snow: one accumulation interval = 40 ticks (2 seconds). */
    public int mediumSnowAccumulationIntervalTicks = 40;
    /** Heavy snow: one accumulation interval = 20 ticks (1 second). */
    public int heavySnowAccumulationIntervalTicks = 20;
    /** Blizzard: one accumulation interval = 10 ticks (0.5 seconds). */
    public int blizzardAccumulationIntervalTicks = 10;
    /** Chunks around each player dressed with the initial snow cover. */
    public int dressRadiusChunks = 4;
    public int snowMinTicks = 6000;
    public int snowMaxTicks = 12000;
    public int mediumSnowMinTicks = 3000;
    public int mediumSnowMaxTicks = 6000;
    public int heavySnowMinTicks = 3000;
    public int heavySnowMaxTicks = 6000;
    public int blizzardMinTicks = 1500;
    public int blizzardMaxTicks = 3000;
    /** Clear-weather phase duration after {@code /snowweather clear} (returns to snow). */
    public int clearMinTicks = 6000;
    public int clearMaxTicks = 12000;
    /**
     * Smooth weather transition duration in ticks. When the cycle (or a command) switches from
     * one weather type to another, speed, density/texture, flow direction and accumulation rate
     * all ramp over this many ticks instead of changing instantly. 0 disables the transition.
     */
    public int weatherTransitionTicks = 200;
    /** Ice-white block tint channels (multiplied onto block colours, 0..1). */
    public double iceTintRed = 0.86;
    public double iceTintGreen = 0.93;
    public double iceTintBlue = 1.0;

    public static SnowWorldConfig get() {
        return current;
    }

    public static void load(Path gameDirectory) {
        try {
            Path file = gameDirectory.resolve("config").resolve("snow-world.json");
            SnowWorldConfig loaded = new SnowWorldConfig();
            boolean writeFile = false;
            boolean migrated = false;
            if (Files.isRegularFile(file)) {
                String text = Files.readString(file);
                SnowWorldConfig parsed = GSON.fromJson(text, SnowWorldConfig.class);
                if (parsed != null) {
                    loaded = parsed;
                }
                if (loaded.configVersion < CURRENT_VERSION) {
                    if (loaded.configVersion < 2) {
                        // v1: radius-based 96-column sweep around each player.
                        loaded.accumulationAttemptsPerInterval = 1;
                    }
                    if (loaded.configVersion < 4) {
                        // v3 -> v4: accumulation is driven by the four weather types instead of
                        // a single toggle/interval. Reset the weather timings to the new defaults
                        // while keeping the block/tint tuning the user may have edited.
                        loaded.mediumSnowAccumulationIntervalTicks = 60;
                        loaded.heavySnowAccumulationIntervalTicks = 20;
                        loaded.blizzardAccumulationIntervalTicks = 10;
                        loaded.snowMinTicks = 6000;
                        loaded.snowMaxTicks = 12000;
                        loaded.mediumSnowMinTicks = 3000;
                        loaded.mediumSnowMaxTicks = 6000;
                        loaded.heavySnowMinTicks = 3000;
                        loaded.heavySnowMaxTicks = 6000;
                        loaded.blizzardMinTicks = 1500;
                        loaded.blizzardMaxTicks = 3000;
                    }
                    if (loaded.configVersion < 5) {
                        // v4 -> v5: smooth transitions.
                        loaded.weatherTransitionTicks = 200;
                    }
                    // v5 -> v6: the extra snowflake particle settings were removed. All weather is
                    // rendered purely by the snow-sheet renderer; Gson drops the obsolete fields
                    // when the migrated file is rewritten below.
                    if (loaded.configVersion < 7) {
                        // v6 -> v7: every snow layer from layer 1 can grow (no 3-layer stall).
                        loaded.minLayersToGrow = 1;
                    }
                    if (loaded.configVersion < 8) {
                        // v7 -> v8: accumulation spread across ALL loaded/rendered chunks again
                        // (the near-player radius was removed) and paced gently per column:
                        // 1024 attempts per interval spread across its 40/20/10 ticks.
                        loaded.minLayersToGrow = 1;
                        loaded.accumulationAttemptsPerInterval = 1024;
                        loaded.mediumSnowAccumulationIntervalTicks = 40;
                        loaded.heavySnowAccumulationIntervalTicks = 20;
                        loaded.blizzardAccumulationIntervalTicks = 10;
                    }
                    if (loaded.configVersion < 9) {
                        // v8 -> v9: blizzard gets its own fast accumulation tier above normal
                        // snow: 4096 attempts every 10 ticks (8192 single-layer updates/s across
                        // all loaded chunks). Medium/heavy keep the gentle 1024-attempt cadence.
                        loaded.minLayersToGrow = 1;
                        loaded.accumulationAttemptsPerInterval = 1024;
                        loaded.mediumSnowAccumulationIntervalTicks = 40;
                        loaded.heavySnowAccumulationIntervalTicks = 20;
                        loaded.blizzardAccumulationIntervalTicks = 10;
                        loaded.blizzardAccumulationAttemptsPerInterval = 4096;
                    }
                    if (loaded.configVersion < 10) {
                        // v9 -> v10: command-only clear weather phase duration (5-10 minutes,
                        // then the cycle resumes at plain snow).
                        loaded.clearMinTicks = 6000;
                        loaded.clearMaxTicks = 12000;
                    }
                    loaded.configVersion = CURRENT_VERSION;
                    migrated = true;
                    writeFile = true;
                }
            } else {
                writeFile = true;
                LOGGER.info("[snow] writing default world config {}", file);
            }
            loaded.sanitize();
            current = loaded;
            if (writeFile) {
                Files.createDirectories(file.getParent());
                Files.writeString(file, GSON.toJson(loaded));
            }
            if (migrated) {
                LOGGER.info("[snow] migrated old world config to version {} (global accumulation: "
                        + "snow none, medium {} ticks x{}, heavy {} ticks x{}, fast blizzard {} ticks x{}; "
                        + "spread=ALL_LOADED_CHUNKS minLayers={}; smooth transition {} ticks)",
                        CURRENT_VERSION,
                        loaded.mediumSnowAccumulationIntervalTicks, loaded.accumulationAttemptsPerInterval,
                        loaded.heavySnowAccumulationIntervalTicks, loaded.accumulationAttemptsPerInterval,
                        loaded.blizzardAccumulationIntervalTicks, loaded.blizzardAccumulationAttemptsPerInterval,
                        loaded.minLayersToGrow, loaded.weatherTransitionTicks);
            }
            LOGGER.info("[snow] world config loaded: initialLayers={} maxSnowBlocks={} minLayers={} "
                            + "attemptsPerInterval={} blizzardAttemptsPerInterval={} "
                            + "accumulationSpread=ALL_LOADED_CHUNKS "
                            + "accumulationTicks(medium={} heavy={} blizzard={}) durations(snow={}-{} "
                            + "medium={}-{} heavy={}-{} blizzard={}-{} clear={}-{}) transitionTicks={} "
                            + "weatherParticles=NONE",
                    loaded.initialSnowLayers, loaded.maxSnowBlocks, loaded.minLayersToGrow,
                    loaded.accumulationAttemptsPerInterval, loaded.blizzardAccumulationAttemptsPerInterval,
                    loaded.mediumSnowAccumulationIntervalTicks, loaded.heavySnowAccumulationIntervalTicks,
                    loaded.blizzardAccumulationIntervalTicks,
                    loaded.snowMinTicks, loaded.snowMaxTicks,
                    loaded.mediumSnowMinTicks, loaded.mediumSnowMaxTicks,
                    loaded.heavySnowMinTicks, loaded.heavySnowMaxTicks,
                    loaded.blizzardMinTicks, loaded.blizzardMaxTicks,
                    loaded.clearMinTicks, loaded.clearMaxTicks,
                    loaded.weatherTransitionTicks);
        } catch (Throwable failure) {
            LOGGER.error("[snow] failed to load config/snow-world.json - keeping defaults", failure);
            current = new SnowWorldConfig();
            current.sanitize();
        }
    }

    private void sanitize() {
        this.configVersion = CURRENT_VERSION;
        this.initialSnowLayers = clamp(this.initialSnowLayers, 1, 8);
        this.maxSnowBlocks = clamp(this.maxSnowBlocks, 1, 64);
        this.minLayersToGrow = clamp(this.minLayersToGrow, 1, 8);
        this.accumulationAttemptsPerInterval = clamp(this.accumulationAttemptsPerInterval, 0, 1024);
        this.blizzardAccumulationAttemptsPerInterval =
                clamp(this.blizzardAccumulationAttemptsPerInterval, 0, 10240);
        this.mediumSnowAccumulationIntervalTicks = clamp(this.mediumSnowAccumulationIntervalTicks, 1, 12000);
        this.heavySnowAccumulationIntervalTicks = clamp(this.heavySnowAccumulationIntervalTicks, 1, 12000);
        this.blizzardAccumulationIntervalTicks = clamp(this.blizzardAccumulationIntervalTicks, 1, 12000);
        this.dressRadiusChunks = clamp(this.dressRadiusChunks, 1, 8);
        this.snowMinTicks = clamp(this.snowMinTicks, 100, 1_000_000);
        this.snowMaxTicks = clamp(this.snowMaxTicks, this.snowMinTicks, 1_000_000);
        this.mediumSnowMinTicks = clamp(this.mediumSnowMinTicks, 100, 1_000_000);
        this.mediumSnowMaxTicks = clamp(this.mediumSnowMaxTicks, this.mediumSnowMinTicks, 1_000_000);
        this.heavySnowMinTicks = clamp(this.heavySnowMinTicks, 100, 1_000_000);
        this.heavySnowMaxTicks = clamp(this.heavySnowMaxTicks, this.heavySnowMinTicks, 1_000_000);
        this.blizzardMinTicks = clamp(this.blizzardMinTicks, 100, 1_000_000);
        this.blizzardMaxTicks = clamp(this.blizzardMaxTicks, this.blizzardMinTicks, 1_000_000);
        this.clearMinTicks = clamp(this.clearMinTicks, 100, 1_000_000);
        this.clearMaxTicks = clamp(this.clearMaxTicks, this.clearMinTicks, 1_000_000);
        this.weatherTransitionTicks = clamp(this.weatherTransitionTicks, 0, 12000);
        this.iceTintRed = clamp01(this.iceTintRed);
        this.iceTintGreen = clamp01(this.iceTintGreen);
        this.iceTintBlue = clamp01(this.iceTintBlue);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static double clamp01(double value) {
        if (Double.isNaN(value)) {
            return 1.0;
        }
        return Math.max(0.0, Math.min(1.0, value));
    }

    public SnowWorldConfig() {
    }
}
