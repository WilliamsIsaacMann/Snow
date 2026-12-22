package com.snow.client;

import com.snow.Constants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.ErrorScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Loads a real Minecraft world behind the title screen.
 *
 * <p>The world copy lives in {@code saves/snow-menu-world}. Once the title screen
 * appears, the normal singleplayer open flow is started behind
 * {@link MenuLoadingScreen}; the vanilla progress screens are suppressed so the
 * user only sees the black loading screen with its title animation. When the
 * world is in, the loading screen fades out over the rendered world and the title
 * screen comes back on top - the real level renderer, weather, time of day and
 * terrain show behind the menu forever, with no loop. If the world is missing or
 * fails to load, the controller reports FAILED and the regular Snow scene stays
 * in charge. Nothing here can crash the game: every Minecraft call is guarded.</p>
 */
@Mod.EventBusSubscriber(modid = Constants.MODID, value = Dist.CLIENT,
        bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class MenuWorldController {
    public static final String WORLD_FOLDER = "snow-menu-world";
    private static final long LOAD_TIMEOUT_MILLIS = 180_000L;

    private enum State { OFF, LOADING, FADING, ACTIVE, FAILED }

    private static State state = State.OFF;
    private static long loadingStartedAt;
    private static long fadeStartedAt;
    private static ClientLevel menuLevel;
    private static MenuLoadingScreen loadingScreen;

    @SubscribeEvent
    public static void onScreenInit(ScreenEvent.Init.Post event) {
        if (!(event.getScreen() instanceof TitleScreen) || state != State.OFF) {
            return;
        }
        start(event.getScreen());
    }

    /** Keeps the vanilla world-loading progress screens from replacing ours. */
    @SubscribeEvent
    public static void onScreenOpening(ScreenEvent.Opening event) {
        if ((state != State.LOADING && state != State.FADING) || loadingScreen == null) {
            return;
        }
        Screen target = event.getNewScreen();
        if (target == null || target == loadingScreen
                || target instanceof ErrorScreen || target instanceof ConfirmScreen) {
            return;
        }
        event.setCanceled(true);
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (state == State.LOADING) {
            // The screen is NOT expected to be null here: the vanilla loading
            // screens are suppressed, so nothing ever sets it back to null.
            if (minecraft.level != null && minecraft.player != null) {
                menuLevel = minecraft.level;
                minecraft.options.hideGui = true;
                if (loadingScreen != null) {
                    loadingScreen.worldReady();
                    if (minecraft.screen != loadingScreen) {
                        minecraft.setScreen(loadingScreen);
                    }
                }
                fadeStartedAt = System.currentTimeMillis();
                state = State.FADING;
            } else if (System.currentTimeMillis() - loadingStartedAt > LOAD_TIMEOUT_MILLIS) {
                state = State.FAILED;
                minecraft.setScreen(new TitleScreen());
            }
        } else if (state == State.FADING) {
            // Safety net: if something removed the fade screen, finish the transition.
            if (minecraft.screen == null
                    || System.currentTimeMillis() - fadeStartedAt > 10_000L) {
                minecraft.setScreen(new TitleScreen());
                state = State.ACTIVE;
            }
        } else if (state == State.ACTIVE && minecraft.level != menuLevel) {
            // The user left the menu world (joined another world or quit): restore the HUD.
            minecraft.options.hideGui = false;
            state = State.FAILED;
        }
    }

    /** Called by the loading screen once its fade-out has finished. */
    static void onFadeComplete() {
        if (state != State.FADING) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        state = State.ACTIVE;  // set first: the Opening hook must not cancel the title screen
        minecraft.setScreen(new TitleScreen());
    }

    /** True while the real world is the title-screen background. */
    public static boolean menuWorldActive() {
        return state == State.ACTIVE || state == State.FADING;
    }

    private static void start(Screen parent) {
        Minecraft minecraft = Minecraft.getInstance();
        Path worldPath = minecraft.gameDirectory.toPath().resolve("saves").resolve(WORLD_FOLDER);
        if (!Files.isDirectory(worldPath)) {
            state = State.FAILED;
            return;
        }
        state = State.LOADING;
        loadingStartedAt = System.currentTimeMillis();
        try {
            loadingScreen = new MenuLoadingScreen();
            minecraft.setScreen(loadingScreen);
            minecraft.createWorldOpenFlows().loadLevel(parent, WORLD_FOLDER);
        } catch (RuntimeException failure) {
            state = State.FAILED;
        }
    }

    private MenuWorldController() {
    }
}
