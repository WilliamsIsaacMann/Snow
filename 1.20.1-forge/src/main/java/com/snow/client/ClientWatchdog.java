package com.snow.client;

import com.mojang.logging.LogUtils;
import com.snow.Constants;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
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
    private static volatile long lastTick = System.currentTimeMillis();
    private static boolean started;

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

    private static synchronized void start() {
        if (started) {
            return;
        }
        started = true;
        Thread watchdog = new Thread(() -> {
            long lastDump = 0L;
            while (true) {
                try {
                    Thread.sleep(5_000L);
                } catch (InterruptedException interrupted) {
                    return;
                }
                long now = System.currentTimeMillis();
                long stalled = now - lastTick;
                if (stalled > STALL_MILLIS && now - lastDump > DUMP_INTERVAL_MILLIS) {
                    lastDump = now;
                    LOGGER.error("[snow] client thread stalled for {} ms - dumping threads",
                            stalled);
                    Thread.getAllStackTraces().forEach((thread, stack) -> {
                        StringBuilder builder = new StringBuilder()
                                .append('"').append(thread.getName()).append("\" ")
                                .append(thread.getState());
                        for (StackTraceElement element : stack) {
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
