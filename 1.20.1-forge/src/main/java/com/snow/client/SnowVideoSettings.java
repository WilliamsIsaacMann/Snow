package com.snow.client;

import com.mojang.logging.LogUtils;
import com.snow.Constants;
import com.snow.core.CloudRenderMode;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.VideoSettingsScreen;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.slf4j.Logger;

/**
 * Adds the <b>Snow clouds: 3D / 2D</b> toggle button to vanilla Video Settings.
 *
 * <p>Default is 3D (volumetric cloud slabs with real depth). Clicking cycles 3D &lt;-&gt; 2D
 * immediately; the choice is persisted in {@code config/snow-client.json} ({@code cloudMode})
 * and used by {@link SnowCloudRenderer} on the next frame. The button sits next to the Done
 * button so it never overlaps the scrolling options list and remains visible on every video
 * settings page width.</p>
 */
@Mod.EventBusSubscriber(modid = Constants.MODID, value = Dist.CLIENT,
        bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class SnowVideoSettings {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int BUTTON_HEIGHT = 20;
    private static final int PREFERRED_WIDTH = 136;
    private static final int GAP = 8;

    private SnowVideoSettings() {
    }

    @SubscribeEvent
    public static void onScreenInit(ScreenEvent.Init.Post event) {
        try {
            if (!(event.getScreen() instanceof VideoSettingsScreen screen)) {
                return;
            }
            Minecraft minecraft = Minecraft.getInstance();
            SnowClientConfig.ensureLoaded(minecraft);
            CloudRenderMode initial = SnowClientConfig.cloudMode();
            // Vanilla Done button is 200 wide centered at the bottom (y = height - 27).
            int x = screen.width / 2 + 100 + GAP;
            int width = Math.min(PREFERRED_WIDTH, screen.width - x - 4);
            if (width < 96) {
                // Very narrow custom GUI: fall back to the right edge above Done.
                width = 96;
                x = Math.max(4, screen.width - width - 4);
            }
            int y = screen.height - 27;
            Button button = new SnowButton(x, y, width, BUTTON_HEIGHT,
                    label(initial), pressed -> {
                        CloudRenderMode next = SnowClientConfig.cloudMode().next();
                        SnowClientConfig.setCloudMode(next);
                        pressed.setMessage(label(next));
                    });
            event.addListener(button);
            LOGGER.info("[snow] Video Settings cloud toggle added at ({}, {}) size {}x{} "
                    + "initialMode={} defaultMode=3D", x, y, width, BUTTON_HEIGHT,
                    initial.name());
        } catch (Throwable failure) {
            LOGGER.error("[snow] failed to add the cloud mode toggle to Video Settings",
                    failure);
        }
    }

    private static Component label(CloudRenderMode mode) {
        return Component.literal("Snow clouds: " + mode.label());
    }
}
