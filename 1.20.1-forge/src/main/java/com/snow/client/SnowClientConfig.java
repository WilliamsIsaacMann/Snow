package com.snow.client;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import com.snow.core.CloudRenderMode;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Shared client configuration in {@code config/snow-client.json}. It owns the menu-world keys
 * ({@code resetMenuWorld}, {@code menuWorldSource}) and the new cloud render mode
 * ({@code cloudMode}: "3D" default with depth, or "2D"), preserving any unknown keys a user or
 * future version may have written.
 */
public final class SnowClientConfig {
    private static final Logger LOGGER = LogUtils.getLogger();
    public static final String FILE_NAME = "snow-client.json";

    public static final boolean DEFAULT_RESET_MENU_WORLD = true;
    /** The game directory is <instances>/<this instance>/minecraft, so the source save is two levels up. */
    public static final String DEFAULT_MENU_WORLD_SOURCE = "../../1.12.2(4)/minecraft/saves/New World-";

    private static boolean loaded;
    private static Path configPath;
    private static JsonObject document = new JsonObject();
    private static boolean resetMenuWorld = DEFAULT_RESET_MENU_WORLD;
    private static String menuWorldSource = DEFAULT_MENU_WORLD_SOURCE;
    private static CloudRenderMode cloudMode = CloudRenderMode.DEFAULT;

    private SnowClientConfig() {
    }

    /** Loads (or creates with defaults) the client config once per game session. */
    public static synchronized void ensureLoaded(Minecraft minecraft) {
        if (loaded || minecraft == null) {
            return;
        }
        configPath = minecraft.gameDirectory.toPath().resolve("config").resolve(FILE_NAME);
        document = new JsonObject();
        boolean existed = Files.isRegularFile(configPath);
        if (existed) {
            try {
                JsonElement parsed = JsonParser.parseString(Files.readString(configPath));
                if (parsed != null && parsed.isJsonObject()) {
                    document = parsed.getAsJsonObject();
                } else {
                    LOGGER.warn("[snow] {} is not a JSON object - keeping safe defaults",
                            configPath);
                }
            } catch (Throwable failure) {
                LOGGER.warn("[snow] could not parse {} - keeping safe defaults", configPath,
                        failure);
            }
        }
        readFields();
        loaded = true;
        if (!existed) {
            writeDocument();
            LOGGER.info("[snow] created client config {} (cloudMode={})", configPath,
                    cloudMode.name());
        } else if (!document.has("cloudMode")) {
            // Migrate older configs by adding the new default without touching existing keys.
            persist();
            LOGGER.info("[snow] client config upgraded with cloudMode={}", cloudMode.name());
        } else {
            LOGGER.info("[snow] client config loaded from {} (cloudMode={})", configPath,
                    cloudMode.name());
        }
    }

    private static void readFields() {
        resetMenuWorld = DEFAULT_RESET_MENU_WORLD;
        menuWorldSource = DEFAULT_MENU_WORLD_SOURCE;
        cloudMode = CloudRenderMode.DEFAULT;
        try {
            if (document.has("resetMenuWorld")) {
                resetMenuWorld = document.get("resetMenuWorld").getAsBoolean();
            }
            if (document.has("menuWorldSource")) {
                menuWorldSource = document.get("menuWorldSource").getAsString();
            }
            if (document.has("cloudMode")) {
                cloudMode = CloudRenderMode.parse(document.get("cloudMode").getAsString());
            }
        } catch (Throwable failure) {
            LOGGER.warn("[snow] invalid value in {} - falling back to defaults for that key",
                    configPath, failure);
        }
    }

    public static synchronized boolean resetMenuWorld() {
        ensureLoaded(Minecraft.getInstance());
        return resetMenuWorld;
    }

    public static synchronized String menuWorldSource() {
        ensureLoaded(Minecraft.getInstance());
        return menuWorldSource;
    }

    public static synchronized CloudRenderMode cloudMode() {
        ensureLoaded(Minecraft.getInstance());
        return cloudMode;
    }

    /** Updates and persists the cloud render mode from the Video Settings toggle. */
    public static synchronized void setCloudMode(CloudRenderMode mode) {
        ensureLoaded(Minecraft.getInstance());
        CloudRenderMode next = mode == null ? CloudRenderMode.DEFAULT : mode;
        if (next == cloudMode && document.has("cloudMode")) {
            return;
        }
        cloudMode = next;
        persist();
        LOGGER.info("[snow] cloud render mode set to {} ({}) and saved to {}", next.name(),
                next.label(), configPath);
    }

    private static void persist() {
        if (configPath == null) {
            return;
        }
        document.addProperty("resetMenuWorld", resetMenuWorld);
        document.addProperty("menuWorldSource", menuWorldSource);
        document.addProperty("cloudMode", cloudMode.label());
        writeDocument();
    }

    private static void writeDocument() {
        if (configPath == null) {
            return;
        }
        try {
            if (configPath.getParent() != null) {
                Files.createDirectories(configPath.getParent());
            }
            Files.writeString(configPath,
                    new GsonBuilder().setPrettyPrinting().create().toJson(document));
        } catch (Throwable failure) {
            LOGGER.error("[snow] failed to write client config {}", configPath, failure);
        }
    }
}
