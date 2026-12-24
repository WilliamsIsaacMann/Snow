package com.snow.menu;

import com.mojang.logging.LogUtils;
import com.snow.Constants;
import net.minecraft.client.Minecraft;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.slf4j.Logger;

@Mod.EventBusSubscriber(modid = Constants.MODID, value = Dist.CLIENT,
        bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class MenuWorldRules {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static boolean loggedActive;

    @SubscribeEvent
    public static void onLevelTick(TickEvent.LevelTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.level instanceof ServerLevel level)) {
            return;
        }
        if (level.dimension() != Level.OVERWORLD) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        // Only this client's own integrated server (never a remote/LAN server that
        // happens to have a save with the same directory name).
        if (minecraft.getSingleplayerServer() != level.getServer()) {
            return;
        }
        try {
            if (!level.getServer().getWorldPath(LevelResource.ROOT).getFileName().toString()
                    .equals(MenuWorldController.WORLD_FOLDER)) {
                return;
            }
            if (!loggedActive) {
                loggedActive = true;
                LOGGER.info("[snow] menu world rules active - snow weather only");
            }
            if (!level.isRaining() || level.isThundering()) {
                // Snow weather only: rain in the menu world's snowy biome -> snow
                // falls. Never thunder, never touches time, biomes, blocks or mobs.
                level.setWeatherParameters(0, 1_000_000, true, false);
            }
        } catch (Throwable failure) {
            LOGGER.error("[snow] menu world weather rule failed", failure);
        }
    }

    private MenuWorldRules() {
    }
}
