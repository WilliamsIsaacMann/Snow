package com.snow.client;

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
    private static int menuCheck;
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
        if (state == State.ACTIVE && ++menuCheck % 100 == 0) {
            cleanMenuWorld(minecraft);
        }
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
     * The menu world keeps its snow WEATHER but no accumulated snow: the weather is
     * forced on and layers near the player are stripped, periodically.
     */
    private static void cleanMenuWorld(Minecraft minecraft) {
        net.minecraft.client.server.IntegratedServer server = minecraft.getSingleplayerServer();
        if (server == null) {
            return;
        }
        server.execute(() -> {
            try {
                net.minecraft.server.level.ServerLevel level = server.overworld();
                if (!level.isRaining()) {
                    level.setWeatherParameters(0, 1_000_000, true, false);
                    LOGGER.info("[snow] menu world: snowfall forced");
                }
                if (level.players().isEmpty()) {
                    return;
                }
                net.minecraft.core.BlockPos center = level.players().get(0).blockPosition();
                int removed = 0;
                for (int dx = -24; dx <= 24; dx++) {
                    for (int dz = -24; dz <= 24; dz++) {
                        for (int y = center.getY() - 16; y <= center.getY() + 32; y++) {
                            net.minecraft.core.BlockPos pos = new net.minecraft.core.BlockPos(
                                    center.getX() + dx, y, center.getZ() + dz);
                            if (level.getBlockState(pos)
                                    .is(net.minecraft.world.level.block.Blocks.SNOW)) {
                                level.setBlock(pos, net.minecraft.world.level.block.Blocks.AIR
                                        .defaultBlockState(), 2);
                                removed++;
                            }
                        }
                    }
                }
                if (removed > 0) {
                    LOGGER.info("[snow] menu world: removed {} snow layers", removed);
                }
            } catch (Throwable failure) {
                LOGGER.error("[snow] menu world cleanup failed", failure);
            }
        });
    }

    private MenuWorldController() {
    }
}
