package com.snow.menu;

import com.mojang.logging.LogUtils;
import com.snow.Constants;
import net.minecraft.client.Minecraft;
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
    /** Set when the player left the menu world for a real world (quit to title allowed). */
    private static boolean retryAllowed;

    @SubscribeEvent
    public static void onScreenInit(ScreenEvent.Init.Post event) {
        if (!(event.getScreen() instanceof net.minecraft.client.gui.screens.TitleScreen)) {
            return;
        }
        if (state == State.FAILED) {
            // Returning to the title screen after being in a real world brings the
            // menu world back. A failed start or timeout does NOT loop.
            if (!retryAllowed || Minecraft.getInstance().level != null) {
                return;
            }
        } else if (state != State.OFF) {
            return;
        }
        start(event.getScreen());
    }

    /** Keeps the vanilla world-loading progress screens from replacing the title. */
    @SubscribeEvent
    public static void onScreenOpening(ScreenEvent.Opening event) {
        Screen target = event.getNewScreen();
        if (target == null || state != State.LOADING) {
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
            // Left the menu world through a path that does not go through
            // doWorldLoad (for example joining a multiplayer server): disable it
            // the same way as beforeWorldLoad - close the old connection so the
            // integrated server halts, restore the HUD, let the title rebuild it.
            ClientLevel leaving = menuLevel;
            menuLevel = null;
            minecraft.options.hideGui = false;
            state = State.FAILED;
            retryAllowed = true;
            if (leaving != null) {
                try {
                    leaving.disconnect();
                } catch (Throwable failure) {
                    LOGGER.error("[snow] failed to disconnect the menu world", failure);
                }
            }
            LOGGER.info("[snow] menu world left - old connection disconnected, HUD restored");
        }
    }

    /**
     * Called at HEAD of {@code Minecraft.doWorldLoad} - the single entry point for
     * creating a new world or loading an existing singleplayer world, right before
     * vanilla's {@code clearLevel()} tears the old level down.
     *
     * <p>The title screen keeps a real menu world running behind it. Vanilla's
     * world-load path never disconnects that old connection: {@code clearLevel(Screen)}
     * only closes the packet listener and then waits forever for the integrated
     * server to shut down (observed as "client stuck" on the loading screen).
     * PauseScreen's "Save and Quit to Title" calls {@code minecraft.level.disconnect()}
     * first - closing the channel makes the server's packet listener call
     * {@code halt(false)}. We do exactly that here, and ONLY when the active level is
     * our menu world, so normal worlds are never touched.</p>
     */
    public static void beforeWorldLoad(Minecraft minecraft, String levelId, boolean freshWorld) {
        try {
            if (state != State.ACTIVE || minecraft.level == null || minecraft.level != menuLevel) {
                return;
            }
            LOGGER.info("[snow] disabling the menu world before loading '{}' (freshWorld={})",
                    levelId, freshWorld);
            // Leave ACTIVE first: load screens of the real world must not be
            // suppressed and no tick may restart the menu world while we switch.
            state = State.FAILED;
            retryAllowed = true;
            minecraft.options.hideGui = false;
            ClientLevel leaving = menuLevel;
            menuLevel = null;
            // Same call vanilla PauseScreen "Save and Quit to Title" makes: closes
            // the client connection so the integrated server logs the player out
            // and halts. Vanilla clearLevel() then sees isShutdown() come true.
            leaving.disconnect();
            LOGGER.info("[snow] menu world disabled - connection closed, loading '{}'", levelId);
        } catch (Throwable failure) {
            LOGGER.error("[snow] failed to disable the menu world before loading '{}'",
                    levelId, failure);
        }
    }

    /** True while the real world is the title-screen background. */
    public static boolean menuWorldActive() {
        return state == State.ACTIVE;
    }

    /**
     * True while the title-screen menu world is still being loaded (its integrated server and
     * client level exist, but the state has not yet flipped to ACTIVE). Only the menu world
     * can load in this state - {@link #beforeWorldLoad} switches to FAILED before any real
     * world starts loading - so the realistic sky/cloud renderers must treat this as menu
     * world time too and keep the menu world fully vanilla.
     */
    public static boolean menuWorldLoading() {
        return state == State.LOADING;
    }

    /** True while the menu world owns the client level (loading or active behind the title). */
    public static boolean menuWorldBackground() {
        return state == State.LOADING || state == State.ACTIVE;
    }

    /** True once loading is over either way (the fade may start). */
    public static boolean menuWorldSettled() {
        return state == State.ACTIVE || state == State.FAILED;
    }

    private static void start(Screen parent) {
        Minecraft minecraft = Minecraft.getInstance();
        retryAllowed = false;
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
            // The game directory is <instances>/<this instance>/minecraft, so the
            // sibling instance save is two levels up (was wrongly written as one "..").
            String sourceText = "../../1.12.2(4)/minecraft/saves/New World-";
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
            java.nio.file.Path source = resolveSource(minecraft, sourceText);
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

    /**
     * Resolves the menu world source against the game directory. Old configs wrote
     * a single "../" (which pointed inside this instance's folder, not the sibling
     * instance); when that path is missing, retry it against the instances folder.
     */
    private static java.nio.file.Path resolveSource(Minecraft minecraft, String sourceText) {
        java.nio.file.Path gameDirectory = minecraft.gameDirectory.toPath();
        java.nio.file.Path source = gameDirectory.resolve(sourceText).normalize();
        if (java.nio.file.Files.isDirectory(source) || !sourceText.startsWith("../")) {
            return source;
        }
        java.nio.file.Path instanceFolder = gameDirectory.getParent();
        java.nio.file.Path instancesFolder = instanceFolder == null ? null : instanceFolder.getParent();
        if (instancesFolder == null) {
            return source;
        }
        java.nio.file.Path legacy = instancesFolder.resolve(sourceText.substring(3)).normalize();
        if (java.nio.file.Files.isDirectory(legacy)) {
            LOGGER.info("[snow] menu world source resolved from legacy config path: {}", legacy);
            return legacy;
        }
        return source;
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
