package com.snow.client;

import com.snow.Constants;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * Client-only lifecycle hooks. Registered on the MOD bus and only loaded on the
 * client because of the {@link Dist#CLIENT} annotation.
 */
@Mod.EventBusSubscriber(modid = Constants.MODID, value = Dist.CLIENT,
        bus = Mod.EventBusSubscriber.Bus.MOD)
public final class ClientReloads {

    @SubscribeEvent
    public static void onRegisterReloadListeners(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener(
                (barrier, resourceManager, prepareProfiler, reloadProfiler, backgroundExecutor,
                 gameExecutor) -> barrier.wait(backgroundExecutor, gameExecutor)
                        .thenRun(FootageMenu::invalidate));
    }

    private ClientReloads() {
    }
}
