package com.snow.worldgen;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.mojang.logging.LogUtils;
import org.slf4j.Logger;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Tunables for the Snow custom world generation section, loaded once per server start from
 * {@code config/snow-world.json}. Defaults match the requested look:
 * 4 snow layers above grass, growing to at most 20 blocks, light/heavy snowfall phases.
 * Only worlds marked as Snow-generated use these values.
 */
public final class SnowWorldConfig {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static volatile SnowWorldConfig current = new SnowWorldConfig();

    /** Initial snow layers placed above every grass block (1..8). */
    public int initialSnowLayers = 4;
    /** Maximum snow pile height in blocks (one snow block = 8 layers). */
    public int maxSnowBlocks = 20;
    /** Columns with fewer layers than this are never grown. */
    public int minLayersToGrow = 3;
    /** How often (ticks) snow accumulation runs. */
    public int accumulationIntervalTicks = 10;
    /** Random columns sampled around each player per accumulation pass (light snow; heavy doubles it). */
    public int accumulationColumnsPerPlayer = 96;
    /** Horizontal radius around a player in which snow accumulates. */
    public int accumulationRadius = 24;
    /** Chunks around each player dressed with the initial snow cover. */
    public int dressRadiusChunks = 4;
    public int lightSnowMinTicks = 6000;
    public int lightSnowMaxTicks = 12000;
    public int heavySnowMinTicks = 3000;
    public int heavySnowMaxTicks = 6000;
    /** Extra snowflake particles per player per pulse during heavy snow. */
    public int heavySnowParticlesPerTick = 8;
    public int heavySnowParticleRadius = 20;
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
            if (Files.isRegularFile(file)) {
                String text = Files.readString(file);
                SnowWorldConfig parsed = GSON.fromJson(text, SnowWorldConfig.class);
                if (parsed != null) {
                    loaded = parsed;
                }
            } else {
                Files.createDirectories(file.getParent());
                Files.writeString(file, GSON.toJson(loaded));
                LOGGER.info("[snow] wrote default world config {}", file);
            }
            loaded.sanitize();
            current = loaded;
            LOGGER.info("[snow] world config loaded: initialLayers={} maxSnowBlocks={} accumulationInterval={} "
                            + "columns={} radius={} lightTicks={}-{} heavyTicks={}-{}",
                    loaded.initialSnowLayers, loaded.maxSnowBlocks, loaded.accumulationIntervalTicks,
                    loaded.accumulationColumnsPerPlayer, loaded.accumulationRadius,
                    loaded.lightSnowMinTicks, loaded.lightSnowMaxTicks,
                    loaded.heavySnowMinTicks, loaded.heavySnowMaxTicks);
        } catch (Throwable failure) {
            LOGGER.error("[snow] failed to load config/snow-world.json - keeping defaults", failure);
            current = new SnowWorldConfig();
            current.sanitize();
        }
    }

    private void sanitize() {
        this.initialSnowLayers = clamp(this.initialSnowLayers, 1, 8);
        this.maxSnowBlocks = clamp(this.maxSnowBlocks, 1, 64);
        this.minLayersToGrow = clamp(this.minLayersToGrow, 1, 8);
        this.accumulationIntervalTicks = clamp(this.accumulationIntervalTicks, 1, 200);
        this.accumulationColumnsPerPlayer = clamp(this.accumulationColumnsPerPlayer, 0, 500);
        this.accumulationRadius = clamp(this.accumulationRadius, 1, 64);
        this.dressRadiusChunks = clamp(this.dressRadiusChunks, 1, 8);
        this.lightSnowMinTicks = clamp(this.lightSnowMinTicks, 100, 1_000_000);
        this.lightSnowMaxTicks = clamp(this.lightSnowMaxTicks, this.lightSnowMinTicks, 1_000_000);
        this.heavySnowMinTicks = clamp(this.heavySnowMinTicks, 100, 1_000_000);
        this.heavySnowMaxTicks = clamp(this.heavySnowMaxTicks, this.heavySnowMinTicks, 1_000_000);
        this.heavySnowParticlesPerTick = clamp(this.heavySnowParticlesPerTick, 0, 32);
        this.heavySnowParticleRadius = clamp(this.heavySnowParticleRadius, 1, 48);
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

    private SnowWorldConfig() {
    }
}
