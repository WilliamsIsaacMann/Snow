package com.snow.client;

import com.snow.Constants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * Day counter in the top right corner: "Day N", where the first day in a
 * world is day 1. Hidden whenever the HUD is hidden (which includes the menu
 * world behind the title screen).
 */
@Mod.EventBusSubscriber(modid = Constants.MODID, value = Dist.CLIENT,
        bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class DayCounterHud {
    @SubscribeEvent
    public static void onRenderGui(RenderGuiEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || minecraft.player == null || minecraft.options.hideGui) {
            return;
        }
        long day = minecraft.level.getDayTime() / 24000L + 1L;
        String text = "Day " + day;
        GuiGraphics graphics = event.getGuiGraphics();
        int x = graphics.guiWidth() - minecraft.font.width(text) - 6;
        graphics.drawString(minecraft.font, text, x, 6, 0xFFFFFF, true);
    }

    private DayCounterHud() {
    }
}
