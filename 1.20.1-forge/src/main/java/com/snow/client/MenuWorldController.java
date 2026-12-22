package com.snow.client;

import com.snow.Constants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Loads a real Minecraft world behind the title screen.
 *
 * <p>The world copy lives in {@code saves/snow-menu-world}. Once the title screen
 * appears, the normal singleplayer open flow is started; when the game reaches the
 * in-game state the title screen is put back on top, so the real level renderer,
 * weather, time of day and terrain show behind the menu - forever, with no loop.
 * If the world is missing or fails to load, the controller reports FAILED and the
 * regular Snow scene stays in charge. Nothing here can crash the game: every
 * Minecraft call is guarded.</p>
 */
@Mod.EventBusSubscriber(modid = Constants.MODID, value = Dist.CLIENT,
        bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class MenuWorldController {
    public static final String WORLD_FOLDER = "snow-menu-world";
    private static final long LOAD_TIMEOUT_MILLIS = 180_000L;

    private enum State { OFF, LOADING, ACTIVE, FAILED }

    private static State state = State.OFF;
    private static long loadingStartedAt;

    @SubscribeEvent
    public static void onScreenInit(ScreenEvent.Init.Post event) {
        if (!(event.getScreen() instanceof TitleScreen) || state != State.OFF) {
            return;
        }
        start();
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        if (state == State.LOADING) {
            Minecraft minecraft = Minecraft.getInstance();
            if (minecraft.level != null && minecraft.screen == null && minecraft.player != null) {
                minecraft.setScreen(new TitleScreen());
                state = State.ACTIVE;
            } else if (System.currentTimeMillis() - loadingStartedAt > LOAD_TIMEOUT_MILLIS) {
                state = State.FAILED;
            }
        }
    }

    /** True while the real world is the title-screen background. */
    public static boolean menuWorldActive() {
        return state == State.ACTIVE;
    }

    private static void start() {
        Minecraft minecraft = Minecraft.getInstance();
        Path worldPath = minecraft.gameDirectory.toPath().resolve("saves").resolve(WORLD_FOLDER);
        if (!Files.isDirectory(worldPath)) {
            state = State.FAILED;
            return;
        }
        state = State.LOADING;
        loadingStartedAt = System.currentTimeMillis();
        try {
            LevelStorageSource.LevelStorageAccess access =
                    minecraft.getLevelSource().createAccess(WORLD_FOLDER);
            minecraft.createWorldOpenFlows().openWorld(access);
        } catch (IOException | RuntimeException failure) {
            state = State.FAILED;
        }
    }

    private MenuWorldController() {
    }
}
