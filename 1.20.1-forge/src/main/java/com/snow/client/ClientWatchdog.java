package com.snow.client;

import com.mojang.logging.LogUtils;
import com.snow.Constants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ProgressScreen;
import net.minecraft.client.gui.screens.ReceivingLevelScreen;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;

/**
 * Watchdog for the client thread: the client tick stamps a timestamp; if the
 * render thread stops ticking for 30 s (a deadlock, an endless world load, a
 * blocked server halt) a thread dump of the whole JVM is written to
 * logs/latest.log - so a "black forever" screen always leaves evidence of
 * exactly where it is stuck.
 */
@Mod.EventBusSubscriber(modid = Constants.MODID, value = Dist.CLIENT,
        bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class ClientWatchdog {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final long STALL_MILLIS = 30_000L;
    private static final long DUMP_INTERVAL_MILLIS = 60_000L;
    private static final long SCREEN_MILLIS = 10_000L;
    private static final int MAX_FRAMES = 32;
    private static volatile long lastTick = System.currentTimeMillis();
    private static boolean started;
    private static volatile boolean vsyncDisabled;

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        lastTick = System.currentTimeMillis();
        if (!started) {
            start();
        }
    }

    private static String screenName() {
        try {
            Object screen = Minecraft.getInstance().screen;
            if (screen instanceof ProgressScreen || screen instanceof ReceivingLevelScreen) {
                return screen.getClass().getSimpleName();
            }
        } catch (Throwable ignored) {
            // reading the screen off-thread is best effort only
        }
        return null;
    }

    private static synchronized void start() {
        if (started) {
            return;
        }
        started = true;
        Thread watchdog = new Thread(() -> {
            long lastDump = 0L;
            String stuckScreen = null;
            long stuckSince = 0L;
            while (true) {
                try {
                    Thread.sleep(5_000L);
                } catch (InterruptedException interrupted) {
                    return;
                }
                long now = System.currentTimeMillis();
                long stalled = now - lastTick;
                // A loading screen that never goes away also counts as a hang, even
                // when the render thread keeps animating (e.g. a stuck worldgen future).
                String screen = screenName();
                boolean loading = screen != null;
                if (loading && !screen.equals(stuckScreen)) {
                    stuckScreen = screen;
                    stuckSince = now;
                }
                long stuckFor = loading ? now - stuckSince : 0L;
                boolean loadingHang = stuckFor > SCREEN_MILLIS;
                if (loadingHang && !vsyncDisabled) {
                    // GLFW swap buffers can block on macOS while vsync waits on a covered
                    // window (glfw issue #913) - drop the swap interval during loads.
                    vsyncDisabled = true;
                    GLFW.glfwSwapInterval(0);
                    LOGGER.warn("[snow] loading screen stuck - vsync disabled for the load");
                }
                boolean hanging = stalled > STALL_MILLIS || loadingHang;
                // While a loading screen is stuck, repeat the dump every interval so a
                // force-quit at any moment still leaves at least one dump in the log.
                long interval = loadingHang ? DUMP_INTERVAL_MILLIS : DUMP_INTERVAL_MILLIS;
                if (hanging && now - lastDump > interval) {
                    lastDump = now;
                    LOGGER.error("[snow] client stuck (no tick {} ms, screen {} for {} ms)"
                            + " - dumping threads", stalled, screen, stuckFor);
                    Thread.getAllStackTraces().forEach((thread, stack) -> {
                        StringBuilder builder = new StringBuilder()
                                .append('"').append(thread.getName()).append("\" ")
                                .append(thread.getState());
                        int frames = 0;
                        for (StackTraceElement element : stack) {
                            if (frames++ >= MAX_FRAMES) {
                                builder.append("\n    ... ").append(stack.length - MAX_FRAMES)
                                        .append(" more frames");
                                break;
                            }
                            builder.append("\n    at ").append(element);
                        }
                        LOGGER.error(builder.toString());
                    });
                }
            }
        }, "snow-watchdog");
        watchdog.setDaemon(true);
        watchdog.start();
    }

    private ClientWatchdog() {
    }
}
