package com.snow.menu;

import com.mojang.logging.LogUtils;
import com.snow.Constants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ProgressScreen;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.ErrorScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.slf4j.Logger;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Loads a real Minecraft world behind the title screen.
 *
 * <p>The world copy lives in {@code saves/snow-menu-world}. Once the title screen
 * appears, the normal singleplayer open flow is started in the background while
 * the title screen stays visible; the vanilla progress screens are suppressed.
 * When the world is in, the title screen simply keeps showing over the real
 * rendered world - the level renderer, weather, time of day and terrain are all
 * real, forever, with no loop. If the world is missing or fails to load, the
 * controller reports FAILED and the regular Snow scene stays in charge.
 * Nothing here can crash the game: every Minecraft call is guarded.</p>
 */
@Mod.EventBusSubscriber(modid = Constants.MODID, value = Dist.CLIENT,
        bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class MenuWorldController {
    private static final Logger LOGGER = LogUtils.getLogger();
    public static final String WORLD_FOLDER = "snow-menu-world";
    private static final long LOAD_TIMEOUT_MILLIS = 180_000L;

    private enum State { OFF, LOADING, ACTIVE, FAILED }

    private static State state = State.OFF;
    private static long loadingStartedAt;
    private static ClientLevel menuLevel;

    @SubscribeEvent
    public static void onScreenInit(ScreenEvent.Init.Post event) {
        if (!(event.getScreen() instanceof net.minecraft.client.gui.screens.TitleScreen)
                || state != State.OFF) {
            return;
        }
        start(event.getScreen());
    }

    /** Keeps the vanilla world-loading progress screens from replacing the title. */
    @SubscribeEvent
    public static void onScreenOpening(ScreenEvent.Opening event) {
        Screen target = event.getNewScreen();
        if (target == null) {
            return;
        }
        if (state == State.ACTIVE && target instanceof ProgressScreen) {
            // Joining an existing world (no WorldOpenFlows hook for that path yet).
            prepareForWorldLoad("ProgressScreen");
            return;
        }
        if (state != State.LOADING) {
            return;
        }
        if (target instanceof ErrorScreen || target instanceof ConfirmScreen) {
            return;
        }
        event.setCanceled(true);
        LOGGER.info("[snow] suppressed screen while loading: {}", target.getClass().getName());
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (state == State.LOADING) {
            if (minecraft.level != null && minecraft.player != null) {
                menuLevel = minecraft.level;
                minecraft.options.hideGui = true;
                state = State.ACTIVE;
                LOGGER.info("[snow] menu world active after {} ms",
                        System.currentTimeMillis() - loadingStartedAt);
            } else if (System.currentTimeMillis() - loadingStartedAt > LOAD_TIMEOUT_MILLIS) {
                state = State.FAILED;
                LOGGER.warn("[snow] menu world load timed out");
            }
        } else if (state == State.ACTIVE && minecraft.level != menuLevel) {
            // The user left the menu world (joined another world or quit): restore the HUD.
            minecraft.options.hideGui = false;
            state = State.FAILED;
            LOGGER.info("[snow] menu world left - level changed");
        }
    }

    /** True while the real world is the title-screen background. */
    public static boolean menuWorldActive() {
        return state == State.ACTIVE;
    }

    /** True once loading is over either way (the fade may start). */
    public static boolean menuWorldSettled() {
        return state == State.ACTIVE || state == State.FAILED;
    }

    private static void start(Screen parent) {
        Minecraft minecraft = Minecraft.getInstance();
        // Re-create the menu world every time the title screen loads: the world
        // accumulates snow while it runs, so a per-session reset is not enough.
        resetMenuWorld(minecraft);
        Path worldPath = minecraft.gameDirectory.toPath().resolve("saves").resolve(WORLD_FOLDER);
        if (!Files.isDirectory(worldPath)) {
            state = State.FAILED;
            return;
        }
        state = State.LOADING;
        loadingStartedAt = System.currentTimeMillis();
        try {
            minecraft.createWorldOpenFlows().loadLevel(parent, WORLD_FOLDER);
        } catch (RuntimeException failure) {
            state = State.FAILED;
        }
    }

    /**
     * Called right before a world creation/join flow starts: closes the menu world
     * synchronously in the normal client loop so the load runs in the vanilla state.
     */
    public static void prepareForWorldLoad(String source) {
        if (state != State.ACTIVE) {
            LOGGER.info("[snow] world load ({}) - menu world already closed ({})",
                    source, state);
            return;
        }
        LOGGER.info("[snow] world load ({}) - closing the menu world", source);
        Minecraft minecraft = Minecraft.getInstance();
        // Set the state FIRST: clearLevel opens screens, which fire the screen event
        // again - without this it recursed thousands of levels deep.
        state = State.FAILED;
        minecraft.options.hideGui = false;
        try {
            minecraft.clearLevel();
            LOGGER.info("[snow] menu world closed - the world flow can proceed");
        } catch (Throwable failure) {
            LOGGER.error("[snow] failed to close the menu world", failure);
        }
    }

    /**
     * The menu world is a disposable copy: on every start it is re-created from the
     * source save, so snow (or anything else) can never pile up in it. Configured by
     * config/snow-client.json ({"resetMenuWorld": true, "menuWorldSource": "..."}),
     * the source resolved against the game directory.
     */
    private static void resetMenuWorld(Minecraft minecraft) {
        try {
            java.nio.file.Path config = minecraft.gameDirectory.toPath()
                    .resolve("config").resolve("snow-client.json");
            boolean reset = true;
            String sourceText = "../1.12.2(4)/minecraft/saves/New World-";
            if (java.nio.file.Files.isRegularFile(config)) {
                com.google.gson.JsonObject json = com.google.gson.JsonParser
                        .parseString(java.nio.file.Files.readString(config)).getAsJsonObject();
                if (json.has("resetMenuWorld")) {
                    reset = json.get("resetMenuWorld").getAsBoolean();
                }
                if (json.has("menuWorldSource")) {
                    sourceText = json.get("menuWorldSource").getAsString();
                }
            } else {
                com.google.gson.JsonObject json = new com.google.gson.JsonObject();
                json.addProperty("resetMenuWorld", reset);
                json.addProperty("menuWorldSource", sourceText);
                java.nio.file.Files.createDirectories(config.getParent());
                java.nio.file.Files.writeString(config, json.toString());
            }
            if (!reset) {
                LOGGER.info("[snow] menu world reset disabled by config");
                return;
            }
            java.nio.file.Path source = minecraft.gameDirectory.toPath().resolve(sourceText)
                    .normalize();
            java.nio.file.Path target = minecraft.gameDirectory.toPath()
                    .resolve("saves").resolve(WORLD_FOLDER);
            if (!java.nio.file.Files.isDirectory(source)) {
                LOGGER.warn("[snow] menu world source missing: {}", source);
                return;
            }
            deleteRecursively(target);
            copyRecursively(source, target);
            LOGGER.info("[snow] menu world reset from {}", source);
        } catch (Throwable failure) {
            LOGGER.error("[snow] menu world reset failed", failure);
        }
    }

    private static void deleteRecursively(java.nio.file.Path path) throws java.io.IOException {
        if (!java.nio.file.Files.exists(path)) {
            return;
        }
        try (java.util.stream.Stream<java.nio.file.Path> walk = java.nio.file.Files.walk(path)) {
            for (java.nio.file.Path entry : walk.sorted(java.util.Comparator.reverseOrder())
                    .collect(java.util.stream.Collectors.toList())) {
                java.nio.file.Files.deleteIfExists(entry);
            }
        }
    }

    private static void copyRecursively(java.nio.file.Path source, java.nio.file.Path target)
            throws java.io.IOException {
        try (java.util.stream.Stream<java.nio.file.Path> walk = java.nio.file.Files.walk(source)) {
            for (java.nio.file.Path entry : walk.collect(java.util.stream.Collectors.toList())) {
                java.nio.file.Path destination = target.resolve(source.relativize(entry));
                if (java.nio.file.Files.isDirectory(entry)) {
                    java.nio.file.Files.createDirectories(destination);
                } else {
                    java.nio.file.Files.copy(entry, destination);
                }
            }
        }
    }

    private MenuWorldController() {
    }
}
